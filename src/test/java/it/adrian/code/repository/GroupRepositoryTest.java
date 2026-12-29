package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GroupRepositoryTest {
    @Mock MongoCollection<Document> collection;
    private GroupRepository groups;
    private final Document group = new Document("_id", "g").append("is_channel", false)
            .append("members", List.of("alice", "bob")).append("writers", List.of("alice"));

    @BeforeEach
    void setUp() {
        MongoDatabase db = mock(MongoDatabase.class);
        when(db.getCollection(CollectionNames.GROUPS)).thenReturn(collection);
        groups = new GroupRepository(db);
    }

    @Test
    void onlyNewMembersGetWritePermissionInAnOrdinaryGroup() {
        when(collection.updateOne(any(Bson.class), any(Bson.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));
        assertTrue(groups.addMember(group, "charlie"));
        verify(collection).updateOne(Filters.and(Filters.eq("_id", "g"), Filters.exists("garden",false),
                        Filters.exists("club", false), Filters.ne("members", "charlie")),
                Updates.combine(Updates.addToSet("members", "charlie"), Updates.addToSet("writers", "charlie")));
    }

    @Test
    void channelMembersStartAsReaders() {
        when(collection.updateOne(any(Bson.class), any(Bson.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));
        groups.addMember(group.append("is_channel", true), "charlie");
        verify(collection).updateOne(any(Bson.class), eq(Updates.addToSet("members", "charlie")));
    }

    @Test
    void explicitMuteSurvivesRevocationOfTheLastWriter() {
        assertTrue(groups.canWrite(group, "alice"));
        assertFalse(groups.canWrite(group, "bob"));
        group.put("writers", List.of());
        assertFalse(groups.canWrite(group, "alice"));
        assertFalse(groups.canWrite(group, "bob"));
        group.remove("writers");
        assertTrue(groups.canWrite(group, "bob"));
        assertFalse(groups.canWrite(group.append("is_channel", true), "bob"));
    }
}
