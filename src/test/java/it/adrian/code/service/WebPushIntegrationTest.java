package it.adrian.code.service;

import com.mongodb.client.MongoClients;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class WebPushIntegrationTest {
    @Test
    void renewsOneDeviceAcrossReplicasAndUnsubscribesOnlyItsOwner() throws Exception {
        try (var client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000")) {
            var database = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
            var fixture = new PushTestFixture();
            var device = fixture.device;
            var first = fixture.service(database);
            var second = fixture.service(database);
            try {
                assertEquals(first.publicKey(), second.publicKey());
                first.subscribe("bob", device, "it");
                second.subscribe("bob", device, "en");
                var subscriptions = database.getCollection("browser_push");
                assertEquals(1L, subscriptions.countDocuments());
                var saved = subscriptions.find().first();
                assertNotNull(saved);
                assertEquals("bob", saved.getString("owner"));
                assertEquals("en", saved.getString("lang"));
                first.unsubscribe("alice", device.getEndpoint());
                assertEquals(1L, subscriptions.countDocuments());
                second.unsubscribe("bob", device.getEndpoint());
                assertEquals(0L, subscriptions.countDocuments());
            } finally {
                first.close();
                second.close();
                database.drop();
            }
        }
    }
}
