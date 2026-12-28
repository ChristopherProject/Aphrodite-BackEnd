package it.adrian.code.repository;

import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoCursor;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.result.UpdateResult;
import it.adrian.code.service.MessageCryptoService;
import org.bson.BsonDocument;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MessageRepositoryTest {
    @Mock MongoCollection<Document> collection;
    @Mock(answer = Answers.RETURNS_SELF) FindIterable<Document> results;
    @Mock MongoCursor<Document> cursor;
    @Mock GroupRepository groups;
    @Mock ObjectProvider<MessageCryptoService> crypto;
    private MessageRepository messages;

    @BeforeEach
    void setUp() {
        MongoDatabase db = mock(MongoDatabase.class);
        when(db.getCollection(CollectionNames.MESSAGES)).thenReturn(collection);
        messages = new MessageRepository(db, crypto, groups);
    }

    @Test
    void directHistorySelectsOnlyThePairAndExcludesAmbiguousLegacyMessages() {
        when(collection.find(any(Bson.class))).thenReturn(results);
        when(results.iterator()).thenReturn(cursor);
        Document legacy = new Document("from", "a").append("to", "b");
        Document direct = new Document(legacy).append("group_id", null).append("message", "direct");
        when(cursor.hasNext()).thenReturn(true, true, false);
        when(cursor.next()).thenReturn(legacy, direct);
        when(groups.findById("b")).thenReturn(Optional.of(new Document()));

        var history = messages.conversation("a", "b");
        assertEquals(1, history.size());
        assertEquals("direct", history.get(0).getString("message"));
        assertFalse(history.get(0).containsKey("group_id"));
        Bson pair = Filters.or(Filters.and(Filters.eq("from", "a"), Filters.eq("to", "b")),
                Filters.and(Filters.eq("from", "b"), Filters.eq("to", "a")));
        verify(collection).find(Filters.and(pair, Filters.eq("group_id", null), MessageRepository.live()));
    }

    @Test
    void pageFiltersLegacyGroupRowsAndBreaksTimestampTiesBeforeApplyingTheLimit() {
        when(collection.find(any(Bson.class))).thenReturn(results);
        when(results.iterator()).thenReturn(cursor);
        when(groups.findById("a")).thenReturn(Optional.empty());
        when(groups.findById("b")).thenReturn(Optional.of(new Document()));
        when(cursor.hasNext()).thenReturn(true, false);
        when(cursor.next()).thenReturn(new Document("_id", "18").append("group_id", null));
        String timestamp = "2026-12-23 09:00:00";

        assertEquals(List.of(new Document("_id", "18")), messages.directPage("a", "b", timestamp, "19", 51));

        Bson pair = Filters.or(Filters.and(Filters.eq("from", "a"), Filters.eq("to", "b")),
                Filters.and(Filters.eq("from", "b"), Filters.eq("to", "a")));
        Bson direct = Filters.and(pair, Filters.eq("group_id", null));
        Bson unambiguous = Filters.and(direct, Filters.or(Filters.exists("group_id"), Filters.nin("to", List.of("b"))));
        Bson older = Filters.or(Filters.lt("timestamp", timestamp),
                Filters.and(Filters.eq("timestamp", timestamp), Filters.lt("_id", "19")));
        verify(collection).find(Filters.and(Filters.and(unambiguous, older), MessageRepository.live()));
        var sort = ArgumentCaptor.forClass(Bson.class);
        verify(results).sort(sort.capture());
        assertEquals(BsonDocument.parse("{timestamp: -1, _id: -1}").toJson(), sort.getValue().toBsonDocument().toJson());
        verify(results).limit(51);
    }

    @Test
    void individualRefreshChecksBothPeersAndRejectsLegacyGroupMessages() {
        when(collection.find(any(Bson.class))).thenReturn(results);
        when(results.iterator()).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(true, false);
        when(cursor.next()).thenReturn(new Document("_id", "m").append("from", "b").append("to", "a"));
        when(groups.findById("a")).thenReturn(Optional.of(new Document()));

        assertTrue(messages.findDirectMessage("a", "b", "m").isEmpty());
        Bson pair = Filters.or(Filters.and(Filters.eq("from", "a"), Filters.eq("to", "b")),
                Filters.and(Filters.eq("from", "b"), Filters.eq("to", "a")));
        verify(collection).find(Filters.and(Filters.and(Filters.eq("_id", "m"), pair),
                Filters.eq("group_id", null), MessageRepository.live()));
    }

    @Test
    void editingDoesNotMoveTheHistoryCursor() {
        when(collection.updateOne(any(Bson.class), any(Bson.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));
        assertTrue(messages.updateContent("m", "edited"));
        var update = ArgumentCaptor.forClass(Bson.class);
        verify(collection).updateOne(any(Bson.class), update.capture());
        BsonDocument fields = update.getValue().toBsonDocument().getDocument("$set");
        assertFalse(fields.containsKey("timestamp"));
        assertTrue(fields.containsKey("edited_at"));
    }

    @Test
    void groupAndDirectMessagesRemainDistinctForTheSameRecipientId() {
        when(collection.find(any(Bson.class))).thenReturn(results);
        messages.insertGroupMessage("a", "b", "group", "now");
        messages.insertMessage("a", "b", "direct", "now");
        var rows = ArgumentCaptor.forClass(Document.class);
        verify(collection, times(2)).insertOne(rows.capture());
        assertEquals("b", rows.getAllValues().get(0).getString("group_id"));
        assertTrue(rows.getValue().containsKey("group_id"));
        assertNull(rows.getValue().get("group_id"));

        when(results.iterator()).thenReturn(cursor);
        messages.groupConversation("b", false);
        verify(collection).find(Filters.eq("group_id", "b"));
    }

    @Test
    void appendPushesOneReplyAndDoesNotReplaceTheExistingArray() {
        when(collection.updateOne(any(Bson.class), any(Bson.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));
        String replyId = messages.appendReply("m", "a", "hello", "now").orElseThrow();
        var update = ArgumentCaptor.forClass(Bson.class);
        verify(collection).updateOne(any(Bson.class), update.capture());
        BsonDocument reply = update.getValue().toBsonDocument().getDocument("$push").getDocument("replies");
        assertEquals(replyId, reply.getString("reply_id").getValue());
        assertEquals("hello", reply.getString("content").getValue());
    }

    @Test
    void removedMessagesCannotReportSuccessfulEditsOrReplies() {
        when(collection.updateOne(any(Bson.class), any(Bson.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null));
        when(collection.find(any(Bson.class))).thenReturn(results);
        assertFalse(messages.updateContent("m", "edited"));
        assertTrue(messages.appendReply("m", "a", "hello", "now").isEmpty());
    }
}
