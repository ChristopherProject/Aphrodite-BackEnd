package it.adrian.code.integration;

import com.mongodb.client.MongoClients;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.SocialService;
import it.adrian.code.service.UserService;
import it.adrian.code.signaling.RealtimeNotifier;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class PresenceIntegrationTest {
    @Test
    void relationshipsUseProjectedMembershipAndConcurrentContactUpdatesSurvive() throws Exception {
        try (var client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000")) {
            var db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
            var workers = java.util.concurrent.Executors.newFixedThreadPool(6);
            try {
                db.getCollection(CollectionNames.USERS).insertMany(List.of(
                        new Document("_id", "me"),
                        new Document("_id", "peer").append("privacy", new Document("messages", "everyone"))));
                var users = new UserRepository(db);
                assertEquals(new UserRepository.MessageRelationship(false, false, "everyone"),
                        users.messageRelationship("me", "peer").orElseThrow());
                org.junit.jupiter.api.Assertions.assertTrue(users.messageRelationship("me", "missing").isEmpty());
                var additions = java.util.stream.IntStream.range(0, 40)
                        .mapToObj(i -> workers.submit(() -> users.addFriend("me", "contact" + (i % 20)))).toList();
                int changed = 0;
                for (var future : additions) if (future.get(10, java.util.concurrent.TimeUnit.SECONDS)) changed++;
                assertEquals(20, changed);
                assertEquals(20, users.getFriends("me").size());
                users.addFriend("me", "peer");
                users.addFriend("peer", "me");
                assertEquals(new UserRepository.MessageRelationship(false, true, "everyone"),
                        users.messageRelationship("me", "peer").orElseThrow());
                users.addBlocked("me", "peer");
                users.addBlocked("me", "peer");
                assertEquals(List.of("peer"), users.getBlocked("me"));
                assertEquals(new UserRepository.MessageRelationship(true, false, "everyone"),
                        users.messageRelationship("me", "peer").orElseThrow());
                assertEquals(new UserRepository.MessageRelationship(true, false, null),
                        users.messageRelationship("peer", "me").orElseThrow());
            } finally {
                workers.shutdownNow();
                db.drop();
            }
        }
    }

    @Test
    void contactsRetainListOrderAndStatusesUseReciprocityAndPolicyProjections() {
        try (var client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000")) {
            var db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
            try {
                db.getCollection(CollectionNames.USERS).insertMany(List.of(
                        new Document("_id", "me").append("friends", List.of("b", "gone", "c", "a")),
                        new Document("_id", "a").append("friends", List.of("me")).append("last_seen", 42L),
                        new Document("_id", "b").append("last_seen", 42L),
                        new Document("_id", "c").append("privacy", new Document("last_seen", "everyone"))));
                var repo = new UserRepository(db);
                var users = new UserService(repo, null, new AphroditeProperties(), null);
                var contacts = new SocialService(repo, users, mock(RealtimeNotifier.class)).friendsOf("me");
                assertEquals(List.of("b", "c", "a"), contacts.stream().map(p -> p.get("user_id")).toList());
                assertEquals(Map.of("a", Map.of("is_online", false, "last_seen", 42L),
                                    "b", Map.of("is_online", false, "last_seen", "private"),
                                    "c", Map.of("is_online", false, "last_seen", "never")),
                        users.contactStatuses("me"));
            } finally {
                db.drop();
            }
        }
    }
}
