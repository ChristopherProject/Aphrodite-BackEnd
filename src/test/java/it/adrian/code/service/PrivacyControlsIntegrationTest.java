package it.adrian.code.service;

import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.util.PrivacyRules;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class PrivacyControlsIntegrationTest {
    private final com.mongodb.client.MongoClient mongo = MongoClients.create(
            "mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
    private final MongoDatabase db = mongo.getDatabase("aphrodite_test_" + UUID.randomUUID());
    private final UserRepository users = new UserRepository(db);
    private final AphroditeProperties properties = new AphroditeProperties();
    private final UserService profiles = new UserService(users, null, properties, null);
    private final PrivacyService rules = new PrivacyService(users, mock(SocialService.class));

    @BeforeEach
    void open() {
        // This fixture does not load application.yml. Match its five-minute presence
        // window so a second boundary during the MongoDB reads cannot change status.
        properties.setOnlineThresholdSeconds(300);
        db.getCollection(CollectionNames.USERS).insertMany(List.of(
                new Document("_id", "a").append("username", "Alice").append("number", "not-public")
                        .append("profile_pic", "/a.png").append("friends", List.of("b")).append("last_seen", TimeUtil.nowSeconds() - 10),
                new Document("_id", "b").append("username", "Bob").append("friends", List.of("a")),
                new Document("_id", "c").append("username", "Carol")));
    }

    @AfterEach
    void close() {
        try { db.drop(); } finally { mongo.close(); }
    }

    @Test
    void audiencesAndIndependentPresenceSurviveLegacyUpdates() {
        var settings = rules.options("a", true, false).preferences();
        assertEquals(9, settings.audience().size());
        for (String field : PrivacyRules.FIELDS) {
            settings.audience().put(field, "nobody");
            settings.exceptions().put(field, new PrivacyService.Exceptions(List.of("b"), List.of()));
        }
        settings.exceptions().put("last_seen", new PrivacyService.Exceptions(List.of(), List.of("b")));
        rules.replace("a", new PrivacyService.Preferences(settings.audience(), settings.exceptions(), true), true);
        rules.update("a", Map.of("calls", "friends", "messages", "nobody", "last_seen", "everyone"));
        assertTrue(rules.options("a", true, false).preferences().relayOnly());
        assertTrue(rules.canMessage("b", "a", false));
        assertFalse(rules.canMessage("c", "a", false));
        var profile = profiles.search("b", "Alice").orElseThrow();
        assertFalse(profile.containsKey("phone_number"));
        assertEquals("/a.png", profile.get("profile_pic"));
        assertTrue(profiles.search("c", "Alice").isEmpty());
        assertNull(profiles.profileFor("c", "a").orElseThrow().get("profile_pic"));
        assertEquals(Map.of("is_online", true, "last_seen", "private"), profiles.contactStatuses("b").get("a"));
        assertEquals(profiles.contactStatuses("b").get("a"), profiles.getStatus("a", "b").orElseThrow());
        users.touchLastSeen("Alice", TimeUtil.nowSeconds() - 301);
        assertEquals(Map.of("is_online", false, "last_seen", "private"), profiles.contactStatuses("b").get("a"));
        assertEquals(profiles.contactStatuses("b").get("a"), profiles.getStatus("a", "b").orElseThrow());
        users.removeFriend("a", "b");
        assertFalse(rules.canMessage("b", "a", false));
        assertFalse(rules.canSee("a", "b", "avatar"));
        assertTrue(profiles.search("b", "Alice").isEmpty());
        users.addFriend("a", "b");
        users.addBlocked("a", "b");
        assertFalse(rules.canSee("a", "b", "avatar"));
        assertFalse(rules.canMessage("b", "a", false));
    }

    @Test
    void rejectsNonContactsConflictingRulesAndUnavailableTurn() {
        var settings = rules.options("a", false, false).preferences();
        assertThrows(ApiException.class, () -> rules.replace("a", new PrivacyService.Preferences(
                settings.audience(), settings.exceptions(), true), false));
        settings.exceptions().put("online", new PrivacyService.Exceptions(List.of("c"), List.of()));
        assertThrows(ApiException.class, () -> rules.replace("a", settings, false));
        settings.exceptions().put("online", new PrivacyService.Exceptions(List.of("b"), List.of("b")));
        assertThrows(ApiException.class, () -> rules.replace("a", settings, false));
        assertTrue(users.getPrivacy("a").isEmpty());
    }

    @Test
    void privateReadsStayPrivateAfterReenablingAndInvitationExclusionsApplyToChannels() {
        users.patchPrivacy("a", new Document("read_receipts", "nobody").append("deny_invites", List.of("b")));
        var states = new DirectStateRepository(db, new MessageCryptoService(null));
        db.getCollection(CollectionNames.MESSAGES).insertOne(new Document("_id", "msg").append("from", "b")
                .append("to", "a").append("timestamp", "2026-01-01 01:23:00").append("message", "Hi").append("group_id", null));
        states.acknowledge("a", Map.of("b", "msg"), true, true);
        assertNotNull(states.inbox("a", "b").get("b").get("myRead"));
        assertNull(states.inbox("b", "a").get("a").get("read"));
        users.patchPrivacy("a", new Document("read_receipts", "everyone"));
        assertNull(states.inbox("b", "a").get("a").get("read"));
        var rooms = new GroupService(new GroupRepository(db), null, users, null, mock(RealtimeNotifier.class));
        String room = rooms.create("b", "Channel", "", true);
        assertThrows(ApiException.class, () -> rooms.addMember("b", room, "a"));
    }
}
