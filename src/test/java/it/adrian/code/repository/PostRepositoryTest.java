package it.adrian.code.repository;

import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.result.UpdateResult;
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

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PostRepositoryTest {

    @Mock MongoCollection<Document> collection;
    @Mock(answer = Answers.RETURNS_SELF) FindIterable<Document> results;
    private PostRepository posts;

    @BeforeEach
    void setUp() {
        MongoDatabase database = mock(MongoDatabase.class);
        when(database.getCollection("posts")).thenReturn(collection);
        posts = new PostRepository(database);
    }

    @Test
    void authorFilterCoversBothOlderPostsAndSameSecondTies() {
        when(collection.find(any(Bson.class))).thenReturn(results);
        posts.page("alice", 42L, "2000002", 3);

        var filter = ArgumentCaptor.forClass(Bson.class);
        verify(collection).find(filter.capture());
        assertEquals(BsonDocument.parse("""
                { "$and": [ { "author_id": "alice" }, { "$or": [
                    { "created_at": { "$lt": { "$numberLong": "42" } } },
                    { "$and": [ { "created_at": { "$numberLong": "42" } }, { "_id": { "$lt": "2000002" } } ] }
                ] } ] }
                """), filter.getValue().toBsonDocument());
        var sort = ArgumentCaptor.forClass(Bson.class);
        verify(results).sort(sort.capture());
        assertEquals(BsonDocument.parse("{created_at: -1, _id: -1}").toJson(), sort.getValue().toBsonDocument().toJson());
        verify(results).limit(3);
        var projection = ArgumentCaptor.forClass(Bson.class);
        verify(results).projection(projection.capture());
        var fields = projection.getValue().toBsonDocument();
        assertFalse(fields.containsKey("comments"));
        assertEquals(BsonDocument.parse("{ $size: { $ifNull: ['$comments', []] } }"), fields.get("comment_count"));
    }

    @Test
    void readsOnlyTheLatestSliceBeforeTheExclusivePosition() {
        when(collection.find(any(Bson.class))).thenReturn(results);
        Document comment = new Document("comment_id", "2");
        when(results.first()).thenReturn(new Document("total", 3).append("items", List.of(comment)));

        var slice = posts.comments("p", 2, 1).orElseThrow();
        assertEquals(List.of(comment), slice.items());
        assertEquals(3, slice.total());
        var projection = ArgumentCaptor.forClass(Bson.class);
        verify(results).projection(projection.capture());
        assertEquals(BsonDocument.parse("""
                { total: { $size: { $ifNull: ['$comments', []] } },
                  items: { $reverseArray: { $slice: [
                    { $slice: [ { $ifNull: ['$comments', []] }, 2 ] }, -1
                  ] } } }
                """), projection.getValue().toBsonDocument());
    }

    @Test
    void authorLookupQueriesOnlyPublicAttributionFields() {
        MongoDatabase database = mock(MongoDatabase.class);
        when(database.getCollection(CollectionNames.USERS)).thenReturn(collection);
        UserRepository users = new UserRepository(database);
        assertTrue(users.findAuthorProfiles(Set.of()).isEmpty());
        verifyNoInteractions(collection);
        when(collection.find(any(Bson.class))).thenReturn(results);
        users.findAuthorProfiles(Set.of("alice"));

        var filter = ArgumentCaptor.forClass(Bson.class);
        verify(collection).find(filter.capture());
        assertEquals(BsonDocument.parse("{ _id: { $in: ['alice'] } }"), filter.getValue().toBsonDocument());
        var projection = ArgumentCaptor.forClass(Bson.class);
        verify(results).projection(projection.capture());
        assertEquals(BsonDocument.parse("{ _id: 1, username: 1, profile_pic: 1 }"),
                projection.getValue().toBsonDocument());
    }

    @Test
    void legacyCursorExcludesTheEntireBoundarySecond() {
        when(collection.find(any(Bson.class))).thenReturn(results);
        posts.page(null, 42L, null, 2);

        var filter = ArgumentCaptor.forClass(Bson.class);
        verify(collection).find(filter.capture());
        assertEquals(BsonDocument.parse("{created_at: {$lt: {$numberLong: '42'}}}"), filter.getValue().toBsonDocument());
    }

    @Test
    void duplicateLikesAndCommentsOnRemovedPostsDoNotReportSuccess() {
        when(collection.updateOne(any(Bson.class), any(Bson.class)))
                .thenReturn(UpdateResult.acknowledged(1, 0L, null), UpdateResult.acknowledged(0, 0L, null));
        assertFalse(posts.like("p", "alice"));
        assertTrue(posts.addComment("p", "alice", "hello").isEmpty());
    }
}
