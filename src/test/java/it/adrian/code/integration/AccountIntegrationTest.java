package it.adrian.code.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClients;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.*;
import it.adrian.code.signaling.SseSignalingHub;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.services.s3.S3Client;

import java.io.ByteArrayOutputStream;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static com.mongodb.client.model.Filters.eq;
import static it.adrian.code.repository.CollectionNames.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class AccountIntegrationTest {
    @Test
    void sessionRevocationExportAndDeletionAcrossReplicas() throws Exception {
        try (var client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000")) {
            var db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
            try {
                var props = new AphroditeProperties();
                props.getJwt().setSecret(UUID.randomUUID().toString());
                props.getJwt().setExpirationSeconds(900);
                var users = new UserRepository(db);
                var tokens = new RefreshTokenRepository(db);
                var replica = new RefreshTokenRepository(db);
                var crypto = new CryptoService(props);
                var jwt = new JwtService(crypto, users, replica, props);
                var sessions = new RefreshTokenService(tokens, users, jwt, mock(ChainKeyRatchetService.class), props);
                var account = new Document("_id", "42").append("username", "Alice").append("hash_password", "hash");
                db.getCollection(USERS).insertMany(List.of(account, new Document("_id", "7")
                        .append("username", "Bob").append("friends", List.of("42"))));
                var current = sessions.issueNew("Alice", "42", "hash", "user");
                var other = sessions.issueNew("Alice", "42", "hash", "user");
                String family = tokens.familyIdFor(other.refreshToken(), "42").orElseThrow();
                assertEquals(2, sessions.sessions("42", family).size());
                assertFalse(sessions.revokeSession("7", family));
                var renewed = sessions.rotate(other.refreshToken());
                assertTrue(jwt.validate(renewed.authToken()).isPresent());
                var events = new SseSignalingHub(new ObjectMapper(), props);
                events.connect("42", false, () -> replica.active("42", family));
                assertTrue(sessions.revokeSession("42", family));
                assertTrue(jwt.validate(renewed.authToken()).isEmpty());
                assertFalse(events.pushToUser("42", new ObjectMapper().createObjectNode().put("type", "test")));
                assertFalse(events.isOnline("42"));
                assertTrue(jwt.validate(current.authToken()).isPresent());
                assertThrows(ApiException.class, () -> sessions.rotate(renewed.refreshToken()));
                var messages = db.getCollection(MESSAGES);
                messages.insertMany(List.of(
                        new Document("_id", "sent").append("from", "42").append("to", "7").append("message", "hello"),
                        new Document("_id", "past").append("from", "42").append("to", "7")
                                .append("message", "expired").append("expires_at", new Date(0)),
                        new Document("_id", "private").append("from", "7").append("to", "42")
                                .append("group_id", "42").append("message", "unrelated")));
                db.getCollection(GROUPS).insertOne(new Document("_id", "42").append("owner_id", "42")
                        .append("members", List.of("42", "7")).append("writers", List.of("42")));
                db.getCollection("browser_push").insertOne(new Document("owner", "42").append("auth", "secret"));
                var json = new ObjectMapper();
                var stream = new ByteArrayOutputStream();
                new AccountArchive(db, new MessageCryptoService(crypto), json, props).write(account, stream);
                var export = json.readTree(stream.toByteArray());
                assertEquals(1, export.path("messages").size());
                assertEquals("hello", export.path("messages").get(0).path("message").asText());
                assertFalse(export.toString().contains("hash_password"));
                assertFalse(export.toString().contains("secret"));
                var erasure = new AccountErasure(db, sessions, mock(S3Client.class), props);
                assertThrows(ApiException.class, () -> erasure.erase(account, "Bob"));
                assertTrue(users.existsById("42"));
                erasure.erase(account, "Alice");
                assertTrue(jwt.validate(current.authToken()).isEmpty());
                assertFalse(users.existsById("42"));
                assertTrue(users.getFriends("7").isEmpty());
                assertEquals(1, messages.countDocuments());
                assertEquals("private", messages.find().first().getString("_id"));
                assertEquals("7", db.getCollection(GROUPS).find(eq("_id", "42")).first().getString("owner_id"));
                assertEquals(0, db.getCollection("browser_push").countDocuments());
                assertEquals(0, db.getCollection(REFRESH_TOKENS).countDocuments());
            } finally { db.drop(); }
        }
    }
}
