package it.adrian.code.integration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.GroupService;
import it.adrian.code.service.MessageCryptoService;
import it.adrian.code.service.RestrictionService;
import it.adrian.code.service.SocialService;
import it.adrian.code.service.UserService;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.controller.web.WebSearchController;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class SocialIntegrationTest {
    private MongoClient client;
    private MongoDatabase db;
    private MessageRepository messages;
    private GroupService groups;
    private SocialService social;
    private WebSearchController search;
    private final RealtimeNotifier notifier = mock(RealtimeNotifier.class);

    @BeforeEach
    void connect() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        db.getCollection(CollectionNames.USERS).insertMany(List.of(
                new Document("_id", "a").append("username", "Alice"),
                new Document("_id", "b").append("username", "Bob").append("number", "123456789"),
                new Document("_id", "c").append("username", "Charlie")));
        var users = new UserRepository(db);
        var profiles = new UserService(users, null, null, null);
        social = new SocialService(users, profiles, notifier);
        search = new WebSearchController(profiles, social);
        var rooms = new GroupRepository(db);
        var beans = new DefaultListableBeanFactory();
        messages = new MessageRepository(db, beans.getBeanProvider(MessageCryptoService.class), rooms);
        groups = new GroupService(rooms, messages, users, new RestrictionService(users), notifier);
    }

    @AfterEach
    void cleanUp() {
        try {
            if (db != null) db.drop();
        } finally {
            if (client != null) client.close();
        }
    }

    @Test
    void discoveryAndRequestsRespectBothParticipantsChoices() {
        var alice = new AuthenticatedUser("a", "Alice", "user");
        assertTrue(search.search(alice, "Alice").isEmpty());
        var profile = search.search(alice, " Bob ").get(0);
        assertEquals("b", profile.get("user_id"));
        assertFalse(profile.containsKey("phone_number"));
        assertTrue(social.addFriend("a", "b"));
        assertFalse(social.addFriend("a", "b"));
        verify(notifier).notifyRequests("b", "a");
        assertEquals(1, social.contactRequestCount("b"));
        assertFalse(social.areFriends("a", "b"));
        assertEquals("a", social.contactRequests("b").get(0).user_id());
        assertTrue(social.addFriend("b", "a"));
        verify(notifier).notifyRequests("b", null);
        assertEquals(0, social.contactRequestCount("b"));
        assertTrue(social.areFriends("a", "b"));
        assertTrue(social.contactRequests("b").isEmpty());
        assertTrue(social.contactRequests("a").isEmpty());
        assertTrue(social.addFriend("c", "b"));
        social.dismissContact("b", "c");
        assertEquals(0, social.contactRequestCount("b"));
        assertTrue(social.contactRequests("b").isEmpty());
        assertFalse(social.areFriends("b", "c"));
        social.block("b", "a");
        assertTrue(search.search(alice, "Bob").isEmpty());
        assertFalse(social.addFriend("a", "b"));
        assertTrue(social.contactRequests("b").isEmpty());
        String room = groups.create("a", "Friends", "", false);
        assertThrows(ApiException.class, () -> groups.addMember("a", room, "b"));
    }

    @Test
    void aMemberCanLeaveButNotAnOwnerOrOutsiderAndCannotPostAfterwards() {
        for (boolean channel : List.of(false, true)) {
            String room = groups.create("a", "Travel", "", channel);
            groups.addMember("a", room, "b");
            groups.setWriter("a", room, "b", true);
            assertThrows(ApiException.class, () -> groups.leave("a", room));
            assertThrows(ApiException.class, () -> groups.leave("c", room));
            var entry = groups.directory("b", channel).get(0);
            assertEquals(room, entry.getString("group_id"));
            assertEquals(2, entry.getInteger("member_count"));
            assertFalse(entry.containsKey("members"));
            assertFalse(entry.containsKey("writers"));
            assertTrue(groups.send("b", room, "bye").isPresent());
            verify(notifier).notifyRoom(room, false, null);
            groups.leave("b", room);
            verify(notifier).notifyRoom(room, true, "b");
            assertTrue(groups.directory("b", channel).isEmpty());
            assertTrue(groups.send("b", room, "not a member").isEmpty());
            assertThrows(ApiException.class, () -> groups.page("b", room, null, null, false));
            assertEquals(1, groups.members("a", room).size());
        }
    }

    @Test
    void ownerCanLeaveByExplicitlyPromotingAReaderWithoutResettingOtherPermissions() {
        for (boolean channel : List.of(false, true)) {
            String room = groups.create("a", "Travel", "", channel);
            groups.addMember("a", room, "b");
            groups.addMember("a", room, "c");
            groups.setWriter("a", room, "b", false);
            groups.setWriter("a", room, "c", channel);
            var repository = new GroupRepository(db);
            var before = repository.findById(room).orElseThrow();
            groups.leave("a", room, "b");
            verify(notifier).notifyRoom(room, true, "a");
            var after = repository.findById(room).orElseThrow();
            assertEquals("b", after.getString("owner_id"));
            assertEquals(Set.of("b", "c"), Set.copyOf(after.getList("members", String.class)));
            assertEquals(channel ? Set.of("b", "c") : Set.of("b"), Set.copyOf(after.getList("writers", String.class)));
            assertTrue(groups.send("b", room, "new owner").isPresent());
            assertTrue(groups.send("a", room, "former owner").isEmpty());
            assertThrows(ApiException.class, () -> groups.view("a", room));
            // Simulate old-owner writes that passed their service checks before the handover.
            assertFalse(repository.addMember(before, "extra"));
            assertFalse(repository.removeMember(room, "c", "a"));
            assertFalse(repository.setWriter(room, "b", false, "a"));
            assertFalse(repository.transferAndLeave(room, "a", "c"));
            assertEquals(after, repository.findById(room).orElseThrow());
            groups.setWriter("b", room, "c", !channel);
            assertEquals(!channel, groups.page("c", room, null, null, true).canWrite());
        }
    }

    @Test
    void failedHandoverNeverRemovesAnyoneOrBroadcastsAChange() {
        String room = groups.create("a", "Travel", "", false);
        groups.addMember("a", room, "b");
        var original = groups.view("a", room);
        clearInvocations(notifier);
        assertThrows(ApiException.class, () -> groups.leave("a", room));
        for (String invalid : List.of("", " ", "a", "c", "unknown")) {
            assertThrows(ApiException.class, () -> groups.leave("a", room, invalid));
        }
        assertThrows(ApiException.class, () -> groups.leave("b", room, "a"));
        assertThrows(ApiException.class, () -> groups.leave("c", room, "b"));
        assertEquals(original, groups.view("a", room));
        verifyNoInteractions(notifier);
        groups.leave("b", room);
        assertThrows(ApiException.class, () -> groups.leave("a", room, "b"));
        assertEquals("a", groups.view("a", room).get("owner_id"));
        verify(notifier, never()).notifyRoom(room, true, "a");
    }

    @Test
    void channelReadsAndWriterActionsAreCheckedOnEveryRequest() {
        String room = groups.create("a", "News", null, true);
        assertThrows(ApiException.class, () -> groups.view("b", room));
        assertThrows(ApiException.class, () -> groups.members("b", room));
        groups.addMember("a", room, "b");
        assertEquals(2, groups.members("b", room).size());
        assertFalse(groups.page("b", room, null, null, true).canWrite());
        assertTrue(groups.send("b", room, "reader").isEmpty());
        assertThrows(ApiException.class, () -> groups.setWriter("b", room, "b", true));
        assertThrows(ApiException.class, () -> groups.addMember("b", room, "c"));
        assertThrows(ApiException.class, () -> groups.setWriter("a", room, "c", true));
        assertThrows(ApiException.class, () -> groups.setWriter("a", room, "a", false));
        groups.setWriter("a", room, "b", true);
        assertTrue(groups.send("b", room, "writer").isPresent());
        assertEquals("Bob", groups.page("a", room, null, null, false).authors().get("b"));
        groups.removeMember("a", room, "b");
        assertThrows(ApiException.class, () -> groups.page("b", room, null, null, false));
        assertThrows(ApiException.class, () -> groups.page("b", room, null, null, true));
        assertTrue(groups.send("b", room, "removed").isEmpty());
        groups.addMember("a", room, "b");
        assertTrue(groups.send("b", room, "rejoined").isEmpty());
    }

    @Test
    void duplicateInvitationsDoNotUndoMutesEvenInLegacyGroups() {
        db.getCollection(CollectionNames.GROUPS).insertOne(new Document("_id", "legacy")
                .append("owner_id", "a").append("members", List.of("a", "b", "c")));
        assertTrue(groups.send("b", "legacy", "first").isPresent());
        groups.setWriter("a", "legacy", "b", false);
        groups.addMember("a", "legacy", "b");
        assertTrue(groups.send("b", "legacy", "muted").isEmpty());
        assertTrue(groups.send("c", "legacy", "still a writer").isPresent());
        assertThrows(ApiException.class, () -> groups.send("c", "legacy", " "));
    }

    @Test
    void groupPagesHandleSameSecondMessagesAndExcludeAmbiguousLegacyDirectRows() {
        String room = groups.create("a", "Book club", "", false);
        String time = "2026-01-01 10:00:00";
        db.getCollection(CollectionNames.USERS).insertOne(new Document("_id", room));
        db.getCollection(CollectionNames.MESSAGES).insertOne(new Document("_id", "legacy")
                .append("from", "a").append("to", room).append("timestamp", time).append("message", "private"));
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 52; i++) ids.add(messages.insertGroupMessage("a", room, "hello " + i, time));
        var page = groups.page("a", room, null, null, false);
        assertEquals(50, page.items().size());
        assertTrue(page.hasMore());
        var cursor = page.items().get(0);
        var older = groups.page("a", room, cursor.getString("timestamp"), cursor.getString("_id"), false);
        assertEquals(2, older.items().size());
        assertFalse(older.hasMore());
        String anchor = older.items().get(0).getString("_id");
        var focused = groups.page("a", room, null, null, false, anchor);
        assertEquals(List.of(older.items().get(0)), focused.items());
        assertTrue(groups.page("a", room, null, null, false, "legacy").items().isEmpty());
        assertThrows(ApiException.class, () -> groups.page("a", room, null, null, true, anchor));
        for (var row : page.items()) assertTrue(ids.remove(row.getString("_id")));
        for (var row : older.items()) assertTrue(ids.remove(row.getString("_id")));
        assertTrue(ids.isEmpty());
        var check = groups.page("a", room, null, null, true);
        assertTrue(check.authors().isEmpty());
        assertTrue(check.items().stream().noneMatch(row -> row.containsKey("message")));
        assertThrows(ApiException.class, () -> groups.page("a", room, time, null, false));
    }
}
