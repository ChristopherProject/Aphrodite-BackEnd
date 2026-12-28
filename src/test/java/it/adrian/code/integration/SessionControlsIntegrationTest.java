package it.adrian.code.integration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PendingLoginRepository;
import it.adrian.code.repository.QrChallengeRepository;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.*;
import it.adrian.code.web.controller.web.WebSessionSecurityController;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class SessionControlsIntegrationTest {
    private final Document account = new Document("_id", "42").append("username", "Alice")
            .append("hash_password", "hash").append("recovery_email", "alice@example.test");
    private final AphroditeProperties props = new AphroditeProperties();
    private final AuthenticatedUser caller = new AuthenticatedUser("42", "Alice", "user", "current");
    private final PasswordService passwords = mock(PasswordService.class);
    private final ChainKeyRatchetService chains = mock(ChainKeyRatchetService.class);
    private MongoClient client;
    private MongoDatabase db;
    private RefreshTokenRepository store;
    private UserRepository users;
    private WebSessionSecurityController api;
    private RefreshTokenService sessions;

    @BeforeEach
    void init() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        users = new UserRepository(db);
        db.getCollection(USERS).insertOne(account);
        store = new RefreshTokenRepository(db);
        store.issue("42", "current", 3600, "Primary");
        store.signedIn("42", "current", "Primary");
        sessions = new RefreshTokenService(store, users, mock(JwtService.class), chains, props);
        when(passwords.verify("proof", "hash")).thenReturn(true);
        when(passwords.hash(anyString())).thenReturn("hashed-code");
        when(passwords.verify("1234567", "hashed-code")).thenReturn(true);
        var security = new AccountSecurity(users, passwords, new RateLimiter(), props);
        api = new WebSessionSecurityController(store, sessions, security, factors());
    }

    private TwoFactorService factors() {
        return new TwoFactorService(users, new PendingLoginRepository(db), passwords, mock(MailService.class),
                mock(SmsService.class), mock(RefreshTokenService.class), new RateLimiter(), props,
                new TotpService(UUID.randomUUID().toString()));
    }

    @AfterEach
    void close() {
        try {
            if (db != null) db.drop();
        } finally {
            if (client != null) client.close();
        }
    }

    @Test
    void timeoutsAreEnforcedOnRotationAndBackgroundDeliveryEvenBeforeTtlCleanup() {
        var peer = new RefreshTokenRepository(db);
        String key = store.issue("42", "other", 3600, "Browser");
        assertThrows(ApiException.class, () -> api.policy(caller, "wrong", 900, 86400));
        assertThrows(ApiException.class, () -> api.policy(caller, "proof", 604800, 86400));
        api.policy(caller, "proof", 900, 86400);
        api.active(caller);
        var current = sessions.sessions("42", "current").stream().filter(RefreshTokenService.Device::current)
                .findFirst().orElseThrow();
        assertEquals(900, current.idle());
        assertEquals(86400, current.lifetime());
        var rows = db.getCollection(REFRESH_TOKENS);
        rows.updateOne(eq("family_id", "current"), set("idle_until", 0L));
        assertFalse(peer.active("42", "current"));
        assertThrows(ApiException.class, () -> api.active(caller));
        assertTrue(peer.active("42", "other"));
        String renewed = peer.rotate(key, 3600).orElseThrow();
        rows.updateOne(eq("token", renewed), set("absolute_until", 0L));
        assertTrue(store.rotate(renewed, 3600).isEmpty());
        assertTrue(store.sessions("42").isEmpty());
        assertEquals(0, rows.countDocuments(RefreshTokenRepository.live()));
        assertEquals(3L, rows.countDocuments());
    }

    @Test
    void rotatingAnOlderSessionDoesNotResetIdleTime() {
        String old = store.issue("42", "legacy", 3600, "Primary");
        long previous = System.currentTimeMillis() / 1000 - 7200;
        var rows = db.getCollection(REFRESH_TOKENS);
        rows.updateOne(eq("token", old), combine(unset("active_at"), unset("idle_until"), unset("absolute_until"),
                set("issued_at", previous), set("refreshed_at", previous)));
        var now = store.findByToken(store.rotate(old, 3600).orElseThrow()).orElseThrow();
        assertEquals(previous, now.getLong("active_at").longValue());
        assertEquals(previous + RefreshTokenRepository.DEFAULT_IDLE, now.getLong("idle_until").longValue());
    }

    @Test
    void deviceRenameBulkLogoutAndHistoryAreOwnerScoped() {
        store.issue("42", "second", 3600, "Mobile");
        store.issue("7", "third", 3600, "Other");
        store.signedIn("42", "second", "Mobile");
        store.signedIn("7", "third", "Other");
        db.getCollection(REFRESH_TOKENS).updateOne(eq("family_id", "current"), set("notified_through", new Date(0)));
        assertThrows(ApiException.class, () -> api.rename(caller, "third", "Phone"));
        assertThrows(ApiException.class, () -> api.rename(caller, "current", "bad\nname"));
        api.rename(caller, "second", "  My tablet  ");
        assertTrue(sessions.sessions("42", "current").stream().anyMatch(d -> d.alias().equals("My tablet")));
        var recent = api.history(caller);
        assertEquals(2, recent.size());
        var notification = recent.stream().filter(WebSessionSecurityController.SignIn::unread).findFirst().orElseThrow();
        assertEquals("Mobile", notification.device());
        api.seen(caller, notification.at());
        assertFalse(api.history(caller).stream().anyMatch(WebSessionSecurityController.SignIn::unread));
        assertTrue(store.history("42").stream().allMatch(row -> row.keySet().equals(Set.of("_id","at","owner","device"))));
        assertThrows(ApiException.class, () -> api.others(caller, "wrong"));
        assertTrue(store.active("42", "second"));
        db.getCollection("browser_push").insertOne(new Document("owner", "42").append("family_id", "second"));
        assertEquals(1, api.others(caller, "proof").get("count").intValue());
        verify(chains).invalidateByFamilyId("second");
        assertEquals(0, db.getCollection("browser_push").countDocuments());
        assertTrue(store.active("42", "current"));
        assertTrue(store.active("7", "third"));
        assertFalse(store.active("42", "second"));
        api.clear(caller, "proof");
        assertTrue(api.history(caller).isEmpty());
        assertEquals(1, store.history("7").size());
    }

    @Test
    void linkedDeviceApprovalsNeedRecentProofAndExpireWithTheApprovingSession() {
        var challenges = new QrChallengeRepository(db);
        var security = new AccountSecurity(users, passwords, new RateLimiter(), props);
        var login = new QrLoginService(challenges, users, sessions, store, security, props);
        var expired = challenges.create(-1L);
        assertFalse(challenges.approve(expired.getString("_id"), expired.getString("nonce"), "42", "current"));
        var request = challenges.create(60L);
        String id = request.getString("_id");
        String nonce = request.getString("nonce");
        db.getCollection(REFRESH_TOKENS).updateOne(eq("family_id", "current"),
                set("issued_at", System.currentTimeMillis() / 1000 - 400));
        assertThrows(ApiException.class, () -> login.approve(id, nonce, "42", "current", null));
        login.approve(id, nonce, "42", "current", "proof");
        store.revokeFamily("42", "current");
        assertEquals("expired", login.status(id).get("status"));
        assertTrue(challenges.claim(id).isEmpty());
        var next = challenges.create(60L);
        assertTrue(challenges.approve(next.getString("_id"), next.getString("nonce"), "42", "other"));
        assertTrue(challenges.claim(next.getString("_id")).isPresent());
        assertTrue(new QrChallengeRepository(db).claim(next.getString("_id")).isEmpty());
    }

    @Test
    void recoveryNeedsCurrentFactorAndConsumesOnlyOnceAcrossReplicas() {
        users.setTwoFactor("42", true, "email");
        var first = factors();
        var second = factors();
        String id = (String) api.start(caller, "proof").get("challenge_id");
        assertThrows(ApiException.class, () -> first.redeemChallenge(id, "1234567"));
        assertThrows(ApiException.class, () -> second.finishConfiguration("42", "current", id, "1234567"));
        assertThrows(ApiException.class, () -> second.issueCodes("42", "another", id, "1234567"));
        var codes = api.confirm(caller, id, "1234567").get("codes");
        assertEquals(8, Set.copyOf(codes).size());
        var stored = users.getTwoFactor("42").getList("recovery", String.class);
        assertTrue(stored.stream().allMatch(hash -> hash.matches("[a-f0-9]{64}")));
        assertThrows(ApiException.class, () -> api.confirm(caller, id, "1234567"));
        String login = first.startChallenge(account);
        second.redeemChallenge(login, codes.get(0));
        assertEquals(7, first.remaining("42"));
        String retry = first.startChallenge(account);
        assertThrows(ApiException.class, () -> second.redeemChallenge(retry, codes.get(0)));
        String reset = (String) first.startCodes(account, "current").get("challenge_id");
        assertThrows(ApiException.class, () -> first.issueCodes("42", "current", reset, codes.get(1)));
        List<String> replacements = first.issueCodes("42", "current", reset, "1234567");
        assertThrows(ApiException.class, () -> second.redeemChallenge(retry, codes.get(1)));
        assertEquals(8, first.remaining("42"));
        String disable = (String) second.startConfiguration(account, "current", false, null).get("challenge_id");
        assertFalse(first.finishConfiguration("42", "current", disable, replacements.get(0)));
        assertEquals(0, second.remaining("42"));
        assertNull(users.getTwoFactor("42").get("recovery"));
    }
}
