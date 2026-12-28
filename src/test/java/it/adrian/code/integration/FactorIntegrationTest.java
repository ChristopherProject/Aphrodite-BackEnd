package it.adrian.code.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PasskeyRepository;
import it.adrian.code.repository.PendingLoginRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.*;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.set;
import static it.adrian.code.repository.CollectionNames.USERS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class FactorIntegrationTest {
    private static final String SITE = "http://localhost:8080";
    private final Document account = new Document("_id", "42").append("username", "Alice").append("hash_password", "hash");
    private final AuthenticatedUser caller = new AuthenticatedUser("42", "Alice", "user", "primary");
    private final AphroditeProperties props = new AphroditeProperties();
    private final RefreshTokenService sessions = mock(RefreshTokenService.class);
    private final TotpService totp = new TotpService(UUID.randomUUID().toString());
    private MongoClient client;
    private MongoDatabase db;
    private UserRepository users;
    private PasskeyRepository keys;
    private PasskeyService passkeys;

    @BeforeEach
    void connect() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        db.getCollection(USERS).insertOne(account);
        users = new UserRepository(db);
        keys = new PasskeyRepository(db, users);
        var security = mock(AccountSecurity.class);
        when(security.confirm("42", "proof")).thenReturn(account);
        passkeys = new PasskeyService(SITE, "localhost", keys, mock(AuthService.class), security, new RateLimiter());
    }

    @AfterEach
    void close() {
        try {
            if (db != null) db.drop();
        } finally {
            if (client != null) client.close();
        }
    }

    private TwoFactorService replica() {
        return new TwoFactorService(users, new PendingLoginRepository(db), mock(PasswordService.class),
                mock(MailService.class), mock(SmsService.class), sessions, new RateLimiter(), props, totp);
    }

    @Test
    void authenticatorUsesEncryptedStateAndSingleUseCountersAcrossReplicas() throws Exception {
        var first = replica();
        var second = replica();
        var request = first.startConfiguration(account, "primary", true, "totp");
        var id = (String) request.get("challenge_id");
        String secret = (String) ((Map<?, ?>) request.get("setup")).get("secret");
        var generator = new DefaultCodeGenerator();
        long step = Instant.now().getEpochSecond() / 30;
        var current = generator.generate(secret, step);
        assertThrows(ApiException.class, () -> second.finishConfiguration("42", "different", id, current));
        assertTrue(second.finishConfiguration("42", "primary", id, current));
        assertTrue(first.isEnabled("42"));
        var factor = users.getTwoFactor("42");
        assertFalse(factor.toJson().contains(secret));
        assertEquals(step, factor.getLong("last").longValue());
        String login = first.startChallenge(account);
        assertThrows(ApiException.class, () -> second.redeemChallenge(login, current));
        verifyNoInteractions(sessions);
        assertTrue(users.spendTotp("42", factor.getString("seed"), step + 1));
        assertFalse(new UserRepository(db).spendTotp("42", factor.getString("seed"), step + 1));
        assertFalse(new TotpService("").available());
    }

    @Test
    void optionsRequireUserVerificationAndChallengesAreBoundToOneOperationAndSession() throws Exception {
        var json = new ObjectMapper();
        assertThrows(ApiException.class, () -> passkeys.start("https://elsewhere.test", "local"));
        var registration = passkeys.register(SITE, caller, "proof", "Laptop");
        var options = json.readTree(registration.options()).path("publicKey");
        assertEquals("localhost", options.path("rp").path("id").asText());
        assertEquals("required", options.path("authenticatorSelection").path("userVerification").asText());
        assertEquals("required", options.path("authenticatorSelection").path("residentKey").asText());
        var another = new PasskeyRepository(db, users);
        assertEquals(keys.handle("42"), another.handle("42"));
        assertTrue(another.consume(registration.challenge(), "login", null, null).isEmpty());
        assertTrue(another.consume(registration.challenge(), "register", "42", "different").isEmpty());
        assertTrue(another.consume(registration.challenge(), "register", "42", "primary").isPresent());
        assertTrue(keys.consume(registration.challenge(), "register", "42", "primary").isEmpty());
        var assertion = passkeys.start(SITE, "local");
        assertEquals("required", json.readTree(assertion.options()).path("publicKey").path("userVerification").asText());
        db.getCollection("passkey_challenges").updateOne(eq("_id", assertion.challenge()), set("expires", new Date(0)));
        assertTrue(another.consume(assertion.challenge(), "login", null, null).isEmpty());
    }

    @Test
    void passkeysArePrivateToOwnerAndErasureRemovesEnrollmentAndPendingChallenges() {
        passkeys.register(SITE, caller, "proof", "Test");
        db.getCollection("passkeys").insertOne(new Document("_id", "credential").append("owner", "42")
                .append("label", "Test").append("created", 1L));
        assertTrue(keys.list("7").isEmpty());
        assertFalse(keys.remove("7", "credential"));
        assertEquals(1, keys.list("42").size());
        new AccountErasure(db, sessions, mock(S3Client.class), props).erase(account, "Alice");
        assertTrue(keys.list("42").isEmpty());
        assertEquals(0, db.getCollection("passkey_handles").countDocuments());
        assertEquals(0, db.getCollection("passkey_challenges").countDocuments());
    }
}
