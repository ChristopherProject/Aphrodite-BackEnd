package it.adrian.code.integration;

import com.mongodb.client.MongoClients;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.SocialService;
import it.adrian.code.service.UserService;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class PresenceIntegrationTest {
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
                var contacts = new SocialService(repo, users).friendsOf("me");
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
