package it.adrian.code.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.set;
import static it.adrian.code.repository.CollectionNames.USERS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named="APHRODITE_INTEGRATION", matches="true")
class GardenClubsIntegrationTest {
    private MongoClient client;
    private MongoDatabase db;
    private GardenClubs clubs;
    private GroupRepository groups;
    private String id;
    private final GardenClubs.Plan plan = new GardenClubs.Plan("Room 419", List.of("Draw the doors", "Write clues"));

    @BeforeEach void open() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        groups = new GroupRepository(db);
        clubs = new GardenClubs(db, groups, new RestrictionService(new UserRepository(db)),
                new RateLimiter(), mock(RealtimeNotifier.class));
        for (String user : List.of("a", "b", "c", "d"))
            db.getCollection(USERS).insertOne(new Document("_id", user).append("username", "user" + user));
        id = clubs.create("a", new GardenClubs.Proposal("Pixel lab", "gaming", "A tiny maze"));
    }

    @AfterEach void close() {
        try { db.drop(); } finally { client.close(); }
    }

    private GardenClubs.Project board(String user) {
        return clubs.list(user).get(0).project();
    }

    @Test void discoveryIsSeparateFromPrivateRoomsAndProjectData() {
        String ordinary = groups.create("a", "Ordinary group", "", false);
        assertThrows(ApiException.class, () -> clubs.join("b", ordinary));
        assertThrows(ApiException.class, () -> clubs.admission("a", ordinary, true));
        assertThrows(ApiException.class, () -> clubs.start("a", ordinary, plan));
        assertThrows(ApiException.class, () -> clubs.create("a", new GardenClubs.Proposal("Unknown", "x", "Test")));
        assertFalse(groups.addMember(groups.findById(id).orElseThrow(), "b", "a"));
        var invites = new RoomInvitationService(db, groups, new UserRepository(db), mock(RealtimeNotifier.class));
        assertThrows(ApiException.class, () -> invites.create("a", id, "https://example.test"));
        clubs.start("a", id, plan);
        assertEquals(1, clubs.list("b").size());
        assertNull(board("b"));
        assertTrue(groups.directory("b", false).isEmpty());
        clubs.join("b", id);
        clubs.join("b", id);
        assertEquals("gaming", groups.directory("b", false).get(0).getString("club_topic"));
        assertEquals(2, clubs.list("b").get(0).members());
        assertEquals(2, board("b").tasks().size());
        assertThrows(ApiException.class, () -> clubs.admission("b", id, false));
        clubs.admission("a", id, false);
        assertTrue(clubs.list("c").isEmpty());
        assertThrows(ApiException.class, () -> clubs.join("c", id));
        assertNotNull(board("b"));
        clubs.admission("a", id, true);
        db.getCollection(USERS).updateOne(eq("_id", "b"), set("enemies", List.of("c")));
        assertTrue(clubs.list("c").isEmpty());
        assertThrows(ApiException.class, () -> clubs.join("c", id));
        assertTrue(groups.removeMember(id, "b"));
        clubs.join("b", id);
        assertTrue(groups.removeMember(id, "b", "a"));
        assertTrue(clubs.list("b").isEmpty());
        assertThrows(ApiException.class, () -> clubs.join("b", id));
    }

    @Test void capacityAndPostingRestrictionsApplyToClubAndBoard() {
        for (int n = 0; n < 23; n++) {
            String member = "guest" + n;
            db.getCollection(USERS).insertOne(new Document("_id", member).append("username", member));
            clubs.join(member, id);
        }
        assertEquals(24, groups.memberIds(id).size());
        assertThrows(ApiException.class, () -> clubs.join("b", id));
        assertTrue(groups.removeMember(id, "guest1"));
        clubs.join("b", id);
        assertThrows(ApiException.class, () -> clubs.start("b", id, plan));
        clubs.start("a", id, plan);
        String task = board("b").tasks().get(0).id();
        db.getCollection(USERS).updateOne(eq("_id", "b"), set("restrictions", List.of("message")));
        assertThrows(ApiException.class, () -> clubs.change("b", id, task, "claim"));
        db.getCollection(USERS).updateOne(eq("_id", "a"), set("restrictions", List.of("post")));
        assertThrows(ApiException.class, () -> clubs.add("a", id, board("a").id(), "Final task"));
        assertThrows(ApiException.class, () -> clubs.create("a", new GardenClubs.Proposal("Music", "music", "Test")));
        assertEquals("free", board("b").tasks().get(0).state());
    }

    @Test void concurrentClaimsAreExclusiveAndMembersCannotFinishOtherPeoplesTasks() throws Exception {
        clubs.join("b", id);
        clubs.join("c", id);
        clubs.start("a", id, plan);
        String task = board("a").tasks().get(0).id();
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            var results = pool.invokeAll(List.of("b", "c").stream().<Callable<Boolean>>map(member -> () -> {
                barrier.await(10, TimeUnit.SECONDS);
                try { clubs.change(member, id, task, "claim"); return true; }
                catch (ApiException conflict) { return false; }
            }).toList());
            assertNotEquals(results.get(0).get(), results.get(1).get());
        } finally { pool.shutdownNow(); }
        String winner = board("b").tasks().get(0).state().equals("mine") ? "b" : "c";
        assertEquals("busy", board("a").tasks().get(0).state());
        assertThrows(ApiException.class, () -> clubs.change("a", id, task, "complete"));
        assertThrows(ApiException.class, () -> clubs.change("d", id, task, "release"));
        assertTrue(groups.setWriter(id, winner, false, "a"));
        assertThrows(ApiException.class, () -> clubs.change(winner, id, task, "complete"));
        clubs.change(winner, id, task, "release");
        clubs.change("a", id, task, "claim");
        clubs.change("a", id, task, "complete");
        assertEquals("done", board("b").tasks().get(0).state());
        assertThrows(ApiException.class, () -> clubs.change("a", id, task, "claim"));
        assertThrows(ApiException.class, () -> clubs.change("b", id, task, "reopen"));
        clubs.change("a", id, task, "reopen");
        assertEquals("free", board("a").tasks().get(0).state());
    }

    @Test void assignmentCleanupAndOwnerHandoverStayWithTheGroup() {
        clubs.join("b", id);
        clubs.join("c", id);
        clubs.start("a", id, plan);
        var project = board("a");
        String first = project.tasks().get(0).id(), second = project.tasks().get(1).id();
        clubs.change("a", id, first, "claim");
        clubs.change("c", id, second, "claim");
        var snapshot = groups.findById(id).orElseThrow();
        GardenClubs.exportMine(snapshot, "a");
        var own = snapshot.get("club", Document.class).getList("assignments", Document.class);
        assertEquals(List.of(new Document("task", first).append("member", "a")), own);
        assertTrue(groups.transferAndLeave(id, "a", "b"));
        assertEquals("free", board("b").tasks().get(0).state());
        assertEquals("mine", board("c").tasks().get(1).state());
        assertTrue(groups.removeMember(id, "c"));
        assertEquals("free", board("b").tasks().get(1).state());
        clubs.join("c", id);
        clubs.change("c", id, second, "claim");
        GardenClubs.erase(db, "c");
        assertEquals("free", board("b").tasks().get(1).state());
        assertThrows(ApiException.class, () -> clubs.clear("a", id, project.id()));
        clubs.add("b", id, project.id(), "Playtest");
        assertEquals(3, board("b").tasks().size());
        clubs.clear("b", id, project.id());
        assertNull(board("b"));
        clubs.start("b", id, new GardenClubs.Plan("New", Collections.nCopies(12, "One task")));
        assertThrows(ApiException.class, () -> clubs.add("b", id, board("b").id(), "Too many"));
        assertThrows(ApiException.class, () -> clubs.clear("b", id, project.id()));
        assertThrows(ApiException.class, () -> clubs.change("b", id, first, "claim"));
    }
}
