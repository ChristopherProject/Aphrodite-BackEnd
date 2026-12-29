package it.adrian.code.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.USERS;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="APHRODITE_INTEGRATION", matches="true")
class GardenPresenceIntegrationTest {
    private MongoClient client;
    private MongoDatabase db;
    private MongoCollection<Document> users;
    private GardenPresence garden;
    // Keep the synthetic dates ahead of the TTL monitor's real clock.
    private final long now = Instant.parse("2040-01-15T20:00:00Z").toEpochMilli();
    private final GardenPresence.Offer free = new GardenPresence.Offer(true, "Europe/Rome");

    @BeforeEach void open() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_"+UUID.randomUUID());
        users = db.getCollection(USERS);
        garden = new GardenPresence(db, new RestrictionService(new UserRepository(db)));
        for (String id : List.of("a","b","c"))
            users.insertOne(new Document("_id", id).append("username", "user"+id));
        users.updateOne(eq("_id","a"), set("friends", List.of("b")));
        users.updateOne(eq("_id","b"), set("friends", List.of("a")));
        users.updateOne(eq("_id","c"), set("friends", List.of("a")));
    }

    @AfterEach void close() {
        try { db.drop(); } finally { client.close(); }
    }

    @Test void availabilityIsExplicitRevocableAndExpiresAtLocalMidnightBeforeTtlSweep() {
        long midnight = Instant.parse("2040-01-15T23:00:00Z").toEpochMilli();
        assertTrue(garden.tonight("b", now).contacts().isEmpty());
        assertThrows(ApiException.class, () -> garden.share("a", new GardenPresence.Offer(true, "Invalid"), now));
        garden.share("a", free, now);
        garden.share("a", free, now);
        assertEquals(1, db.getCollection(GardenPresence.COLLECTION).countDocuments());
        assertEquals(midnight, garden.tonight("a", now).expires());
        assertEquals(0, garden.tonight("b", now).expires());
        assertEquals(List.of(new GardenPresence.Contact("a","usera")), garden.tonight("b", midnight-1).contacts());
        assertTrue(garden.tonight("c", now).contacts().isEmpty());
        assertTrue(garden.tonight("b", midnight).contacts().isEmpty());
        assertEquals(0, garden.tonight("a", midnight).expires());
        garden.share("a", new GardenPresence.Offer(false, null), now);
        assertTrue(garden.tonight("b", now).contacts().isEmpty());
        assertEquals(0, db.getCollection(GardenPresence.COLLECTION).countDocuments());
    }

    @Test void visibilityReflectsLiveMutualRelationshipExceptionsAndBothDirectionsOfBlock() {
        garden.share("a", free, now);
        users.updateOne(eq("_id","a"), set("privacy.deny_online", List.of("b")));
        assertTrue(garden.tonight("b", now).contacts().isEmpty());
        users.updateOne(eq("_id","a"), combine(unset("privacy.deny_online"), set("privacy.online", "everyone")));
        assertTrue(garden.tonight("c", now).contacts().isEmpty());
        for (String id : List.of("a","b")) {
            users.updateOne(eq("_id",id), set("enemies", List.of(id.equals("a") ? "b" : "a")));
            assertTrue(garden.tonight("b", now).contacts().isEmpty());
            assertThrows(ApiException.class, () -> garden.card("b","a"));
            users.updateOne(eq("_id",id), unset("enemies"));
        }
        assertEquals(1, garden.tonight("b", now).contacts().size());
        users.updateOne(eq("_id","a"), unset("friends"));
        assertTrue(garden.tonight("b", now).contacts().isEmpty());
        users.updateOne(eq("_id","a"), combine(set("friends",List.of("b")), set("banned",true)));
        assertTrue(garden.tonight("b", now).contacts().isEmpty());
    }

    @Test void answersAreOptionalAndRespectAudienceDiscoveryAndDeletion() {
        var card = new GardenPresence.Card("A puzzle", "Java", "Pixel art", "friends");
        assertEquals(card, garden.save("a", card));
        assertEquals(card, garden.card("a","a"));
        assertEquals("Java", garden.card("b","a").learning());
        assertEquals("", garden.card("c","a").making());
        garden.save("a", new GardenPresence.Card("A game", "", "", "everyone"));
        assertEquals("A game", garden.card("c","a").making());
        users.updateOne(eq("_id","a"), set("privacy.discovery", "nobody"));
        assertEquals("", garden.card("c","a").making());
        assertEquals("", garden.card("b","a").making());
        assertTrue(AccountArchive.profile(users.find(eq("_id","a")).first()).containsKey("garden_card"));
        garden.save("a", new GardenPresence.Card("", "  ", "", "friends"));
        assertFalse(users.find(eq("_id","a")).first().containsKey("garden_card"));
        assertThrows(ApiException.class, () -> garden.save("a",
                new GardenPresence.Card("x".repeat(121), "", "", "friends")));
        assertThrows(ApiException.class, () -> garden.save("a",
                new GardenPresence.Card("x", "", "", "invalid")));
    }
}
