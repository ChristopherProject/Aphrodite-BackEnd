package it.adrian.code.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayOutputStream;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.set;
import static it.adrian.code.repository.CollectionNames.USERS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class SupportIntegrationTest {
    private final AuthenticatedUser staff = new AuthenticatedUser("9", "staff", "admin");
    private final AuthenticatedUser member = new AuthenticatedUser("1", "alex", "user");
    private MongoClient client;
    private MongoDatabase db;
    private SupportService help;
    private MessageCryptoService crypto;
    private AphroditeProperties props;

    @BeforeEach void setup() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        props = new AphroditeProperties();
        props.getJwt().setSecret(UUID.randomUUID().toString());
        crypto = new MessageCryptoService(new CryptoService(props));
        help = new SupportService(db, new AdminService(null, null, null), crypto, new RateLimiter());
    }

    @AfterEach void close() {
        try { db.drop(); } finally { client.close(); }
    }

    @Test void ownerReadsPrivateReplyAndDeletesIt() {
        String id = help.submit("1", "problem", "Garden does not open").id();
        assertTrue(help.mine("2", "").items().isEmpty());
        assertThrows(ApiException.class, () -> help.read("2", id));
        assertThrows(ApiException.class, () -> help.close("2", id));
        assertThrows(ApiException.class, () -> help.delete("2", id));
        assertThrows(ApiException.class, () -> help.queue(member, ""));
        assertThrows(ApiException.class, () -> help.inspect(member, id));
        assertThrows(ApiException.class, () -> help.answer(member, id, "Reply"));
        assertEquals(id, help.queue(staff, "").items().get(0).id());
        assertFalse(help.queue(staff, "").toString().contains("Garden does not open"));
        assertEquals("Garden does not open", help.inspect(staff, id).text());
        help.answer(staff, id, "Try this update");
        assertThrows(ApiException.class, () -> help.answer(staff, id, "Overwrite"));
        assertThrows(ApiException.class, () -> help.inspect(staff, id));
        assertTrue(help.queue(staff, "").items().isEmpty());
        assertEquals("answered", help.read("1", id).ticket().status());
        var row = db.getCollection(SupportService.COLLECTION).find(eq("_id", id)).first();
        assertNotNull(row);
        assertTrue(row.getString("text").startsWith("enc:"));
        assertTrue(row.getString("reply").startsWith("enc:"));
        help.close("1", id);
        assertEquals("closed", help.read("1", id).ticket().status());
        assertEquals("Try this update", help.read("1", id).reply());
        help.delete("1", id);
        assertThrows(ApiException.class, () -> help.read("1", id));
        assertTrue(help.mine("1", "").items().isEmpty());
    }

    @Test void pendingTicketsCanBeWithdrawnAndExpiredRowsAreHiddenBeforeTtlSweep() {
        String id = help.submit("1", "account", "Withdraw me").id();
        help.close("1", id);
        assertThrows(ApiException.class, () -> help.answer(staff, id, "Too late"));
        assertTrue(help.queue(staff, "").items().isEmpty());
        var second = help.submit("1", "privacy", "My preference").id();
        db.getCollection(SupportService.COLLECTION).updateMany(new Document(), set("expires", new Date(0)));
        assertTrue(help.mine("1", "").items().isEmpty());
        assertTrue(help.queue(staff, "").items().isEmpty());
        assertThrows(ApiException.class, () -> help.read("1", second));
        assertThrows(ApiException.class, () -> help.answer(staff, second, "Too late"));
    }

    @Test void concurrentRepliesCannotOverwriteEachOther() throws Exception {
        String id = help.submit("1", "problem", "Meeting failed").id();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> tryAnswer(id,"First"));
            var b = pool.submit(() -> tryAnswer(id,"Second"));
            boolean first = a.get(5, TimeUnit.SECONDS);
            assertNotEquals(first, b.get(5, TimeUnit.SECONDS));
            assertEquals(first ? "First" : "Second", help.read("1", id).reply());
        } finally { pool.shutdownNow(); }
    }

    private boolean tryAnswer(String id, String reply) {
        try { help.answer(staff, id, reply); return true; }
        catch (ApiException conflict) { assertEquals(HttpStatus.CONFLICT, conflict.getStatus()); return false; }
    }

    @Test void validatesBudgetsAndPaginatesTheQueue() {
        assertThrows(ApiException.class, () -> help.submit("1", "unknown", "Description"));
        assertThrows(ApiException.class, () -> help.submit("1", "problem", "  "));
        assertThrows(ApiException.class, () -> help.submit("1", "feedback", "a".repeat(1501)));
        for (int i = 0; i < 5; i++) help.submit("2", "feedback", "Suggestion " + i);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                assertThrows(ApiException.class, () -> help.submit("2", "feedback", "One more")).getStatus());
        for (int i = 0; i < 16; i++) help.submit("other" + i, "feedback", "Example");
        var first = help.queue(staff, "");
        assertEquals(20, first.items().size());
        var last = help.queue(staff, first.next());
        assertEquals(1, last.items().size());
        assertFalse(first.items().contains(last.items().get(0)));
        assertNull(last.next());
    }

    @Test void exportAndErasureStayWithinTheRequestingAccount() throws Exception {
        var account = new Document("_id", "1").append("username", "alex").append("hash_password", "hash")
                .append("beta_agreement",new Document("version","beta-1"));
        db.getCollection(USERS).insertOne(account);
        var id = help.submit("1", "feedback", "A scheduling idea").id();
        help.answer(staff, id, "Thanks for the idea");
        var other = help.submit("2", "problem", "Another person's ticket").id();
        var json = new ObjectMapper();
        var buffer = new ByteArrayOutputStream();
        new AccountArchive(db, crypto, json, props).write(account, buffer);
        var result = json.readTree(buffer.toByteArray());
        assertEquals("beta-1", result.path("profile").path("beta_agreement").path("version").asText());
        var tickets = result.path("support");
        assertEquals(1, tickets.size());
        assertEquals("A scheduling idea", tickets.get(0).path("text").asText());
        assertEquals("Thanks for the idea", tickets.get(0).path("reply").asText());
        assertFalse(tickets.get(0).has("owner"));
        new AccountErasure(db, mock(RefreshTokenService.class), null, props).erase(account, "alex");
        assertTrue(help.mine("1", "").items().isEmpty());
        assertEquals(other, help.queue(staff, "").items().get(0).id());
    }
}
