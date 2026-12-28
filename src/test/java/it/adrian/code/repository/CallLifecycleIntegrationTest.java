package it.adrian.code.repository;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class CallLifecycleIntegrationTest {
    private static final Instant START = Instant.parse("2026-01-01T10:00:00Z");
    private MongoClient client;
    private MongoDatabase db;
    private MongoCollection<Document> calls;

    @BeforeEach
    void connect() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        calls = db.getCollection(CollectionNames.CALLS);
    }

    @AfterEach
    void cleanup() {
        try {
            if (db != null) db.drop();
        } finally {
            if (client != null) client.close();
        }
    }

    private CallRepository at(int seconds) {
        return new CallRepository(db, 60, Clock.fixed(START.plusSeconds(seconds), ZoneOffset.UTC));
    }

    @Test
    void onlyUnansweredIncomingCallsAreMissedAndHistoryIsScopedAndPaginated() {
        var first = at(0);
        String expired = first.tryCreate("alice", "bob", "video").orElseThrow();
        assertTrue(at(59).history("bob", null, null, true, 10).isEmpty());
        var next = at(60);
        var missed = next.history("bob", null, null, true, 10);
        assertEquals(1, missed.size());
        assertEquals(expired, missed.get(0).getString("_id"));
        assertEquals("video", missed.get(0).getString("mode"));
        assertTrue(next.history("alice", null, null, true, 10).isEmpty());
        String accepted = next.tryCreate("alice", "bob").orElseThrow();
        assertTrue(next.answer(accepted, "bob", true).isPresent());
        assertTrue(next.end(accepted, "bob", true).isEmpty(), "losing tab cannot end accepted call");
        assertTrue(next.end(accepted, "alice").isPresent());
        String rejected = next.tryCreate("alice", "bob").orElseThrow();
        assertTrue(next.answer(rejected, "bob", false).isPresent());
        assertTrue(next.history("stranger", null, null, false, 10).isEmpty());
        assertEquals(1, next.history("bob", null, null, true, 10).size());
        var head = next.history("bob", null, null, false, 1).get(0);
        var tail = next.history("bob", head.getString("created_at"), head.getString("_id"), false, 10);
        assertEquals(2, tail.size());
        assertNotEquals(head.getString("_id"), tail.get(0).getString("_id"));
        assertEquals(expired, tail.get(tail.size() - 1).getString("_id"));
    }

    @Test
    void timedOutOfferCannotBeAnsweredAndReleasesBothParticipants() {
        var first = at(0);
        String id = first.tryCreate("a", "b").orElseThrow();
        assertFalse(first.heartbeat(id, "a"));
        assertTrue(at(59).tryCreate("c", "a").isEmpty());
        var next = at(60);
        assertTrue(next.answer(id, "b", true).isEmpty());
        assertTrue(next.tryCreate("c", "a").isPresent());
        assertTrue(next.tryCreate("b", "d").isPresent());
        var expired = next.findById(id).orElseThrow();
        assertEquals(CallRepository.STATUS_ENDED, expired.getString("status"));
        assertFalse(expired.containsKey("active_participants"));
    }

    @Test
    void onePeerCannotKeepTheOtherBusyAfterDisconnect() {
        var first = at(0);
        String id = first.tryCreate("alice", "bob").orElseThrow();
        assertTrue(first.answer(id, "bob", true).isPresent());
        assertFalse(first.heartbeat(id, "stranger"));
        assertTrue(first.heartbeat(id, "alice"));
        assertTrue(first.heartbeat(id, "bob"));
        assertTrue(at(80).heartbeat(id, "alice"));
        assertTrue(at(85).heartbeat(id, "bob"));
        assertTrue(at(160).heartbeat(id, "alice"));
        var timeout = at(175);
        assertFalse(timeout.heartbeat(id, "alice"));
        assertFalse(timeout.heartbeat(id, "bob"));
        assertEquals(CallRepository.STATUS_ENDED, timeout.findById(id).orElseThrow().getString("status"));
        assertTrue(timeout.tryCreate("alice", "bob").isPresent());
    }

    @Test
    void legacyCallsExpireWithoutRewritingHistory() {
        calls.insertOne(new Document("_id", "old").append("from", "a").append("to", "b")
                .append("status", "answered").append("updated_at", "2026-01-01 10:00:00"));
        assertTrue(at(21599).tryCreate("a", "c").isEmpty());
        var next = at(21600);
        assertTrue(next.tryCreate("a", "c").isPresent());
        assertEquals(CallRepository.STATUS_ENDED, next.findById("old").orElseThrow().getString("status"));
        assertEquals(2, calls.countDocuments());
    }

    @Test
    void simultaneousCallsOnDifferentNodesReserveTheSameUserOnlyOnce() throws Exception {
        var left = at(0);
        var right = at(0);
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return left.tryCreate("alice", "bob");
            });
            var b = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return right.tryCreate("bob", "charlie");
            });
            var first = a.get(10, TimeUnit.SECONDS);
            var second = b.get(10, TimeUnit.SECONDS);
            assertNotEquals(first.isPresent(), second.isPresent());
            assertEquals(1, calls.countDocuments());
            String winner = first.or(() -> second).orElseThrow();
            assertTrue(right.end(winner, "bob").isPresent());
            String redial = left.tryCreate("alice", "bob").orElseThrow();
            assertTrue(right.answer(redial, "bob", false).isPresent());
            assertTrue(left.tryCreate("charlie", "alice").isPresent());
        } finally {
            pool.shutdownNow();
        }
    }
}
