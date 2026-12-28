package it.adrian.code.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.PostRepository;
import it.adrian.code.repository.StoryRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.signaling.RoomVideoService;
import it.adrian.code.signaling.SseSignalingHub;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class CommunityIntegrationTest {
    private static final long DAY = 86_400L;
    private static final AuthenticatedUser ADMIN = new AuthenticatedUser("mod", "Moderator", "admin");
    private static final AuthenticatedUser MEMBER = new AuthenticatedUser("a", "Alice", "user");

    private final AphroditeProperties props = new AphroditeProperties();
    private final StorageService storage = mock(StorageService.class);
    private final SseSignalingHub hub = mock(SseSignalingHub.class);
    private MongoClient client;
    private MongoDatabase db;
    private UserRepository users;
    private GroupRepository groups;
    private StoryRepository stories;
    private StoryService story;
    private SocialService social;
    private RoomVideoService video;

    @BeforeEach
    void connect() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        props.setStoryTtlSeconds(DAY);
        db.getCollection(CollectionNames.USERS).insertMany(List.of(
                new Document("_id", "a").append("username", "Alice").append("friends", List.of("b", "c")),
                new Document("_id", "b").append("username", "Bob").append("friends", List.of("a"))
                        .append("profile_pic", "/bob.jpg"),
                new Document("_id", "c").append("username", "Charlie"),
                new Document("_id", "d").append("username", "Dara").append("friends", List.of("a")),
                new Document("_id", "e").append("username", "Eva"),
                new Document("_id", "f").append("username", "Fran"),
                new Document("_id", "g").append("username", "Gabriel")));
        users = new UserRepository(db);
        groups = new GroupRepository(db);
        stories = new StoryRepository(db);
        var restrictions = new RestrictionService(users);
        var relay = new RealtimeNotifier(hub, Optional.empty(), Optional.empty());
        social = new SocialService(users, new UserService(users, null, props, null), relay);
        story = new StoryService(stories, storage, restrictions, social, mock(MediaService.class), props);
        video = new RoomVideoService(db, groups, users, social, restrictions, hub, relay);
    }

    @AfterEach
    void cleanUp() {
        try {
            if (db != null) db.drop();
        } finally {
            if (client != null) client.close();
        }
    }

    private static void rejected(HttpStatus status, Executable operation) {
        assertEquals(status, assertThrows(ApiException.class, operation).getStatus());
    }

    private String group(String... others) {
        String id = groups.create("a", "Friends", "", false);
        var room = groups.findById(id).orElseThrow();
        for (String user : others) assertTrue(groups.addMember(room, user));
        return id;
    }

    @Test
    void shelfIncludesSelfAndMutualFriendsUntilTheExactExpirySecond() {
        try (var clock = mockStatic(TimeUtil.class)) {
            long now = 1_800_000_000L;
            clock.when(TimeUtil::nowSeconds).thenReturn(now);
            String bob = stories.create("b", "/story/b/one.jpg", "image/jpeg", "Trip");
            stories.create("c", "/story/c/one.jpg", "image/jpeg", "One way");
            stories.create("d", "/story/d/one.jpg", "image/jpeg", "Other way");
            clock.when(TimeUtil::nowSeconds).thenReturn(now + DAY - 1);
            String mine = stories.create("a", "/story/a/two.mp4", "video/mp4", "Today");
            var shelf = story.shelf("a");
            assertEquals(List.of(mine, bob), shelf.stream().map(StoryService.Slide::id).toList());
            assertEquals(new StoryService.Slide(bob, "b", "Bob", "/bob.jpg", StoryService.path(bob),
                    "image/jpeg", "Trip", now, now + DAY), shelf.get(1));
            assertEquals(1, story.activeStories("b", "a").size());

            // Keep the relationship intact to isolate each direction of the block check.
            for (String blockedBy : List.of("a", "b")) {
                var accounts = db.getCollection(CollectionNames.USERS);
                var account = Filters.eq("_id", blockedBy);
                accounts.updateOne(account, Updates.set("enemies", List.of(blockedBy.equals("a") ? "b" : "a")));
                assertEquals(List.of(mine), story.shelf("a").stream().map(StoryService.Slide::id).toList());
                accounts.updateOne(account, Updates.unset("enemies"));
            }
            clock.when(TimeUtil::nowSeconds).thenReturn(now + DAY);
            assertEquals(List.of(mine), story.shelf("a").stream().map(StoryService.Slide::id).toList());
            assertTrue(story.activeStories("b", "a").isEmpty());
            assertTrue(stories.findById(bob).isPresent());
            verifyNoInteractions(storage);
        }
    }

    @Test
    void cleanupRetriesUnavailableStorageAndRetainsOnlyLiveStories() {
        String expired = stories.create("b", "/old.jpg", "image/jpeg", "");
        String removed = stories.create("a", "/removed.jpg", "image/jpeg", "");
        String active = stories.create("a", "/live.jpg", "image/jpeg", "");
        var rows = db.getCollection(CollectionNames.STORIES);
        rows.updateOne(Filters.eq("_id", expired), Updates.set("created_at", TimeUtil.nowSeconds() - DAY));
        assertFalse(story.delete(removed, "b"));
        assertTrue(story.delete(removed, "a"));
        assertEquals(List.of(active), story.shelf("a").stream().map(StoryService.Slide::id).toList());
        when(storage.deleteOwned("b", "/old.jpg")).thenThrow(new IllegalStateException("offline")).thenReturn(true);
        when(storage.deleteOwned("a", "/removed.jpg")).thenReturn(true);
        story.cleanup();
        story.cleanup();
        verify(storage).deleteOwned("a", "/removed.jpg");
        verify(storage).deleteOwned("b", "/old.jpg");
        assertTrue(stories.findById(removed).isEmpty());
        assertTrue(stories.findById(expired).orElseThrow().getLong("retry_after") > TimeUtil.nowSeconds());
        rows.updateOne(Filters.eq("_id", expired), Updates.set("retry_after", 0L));
        story.cleanup();
        verify(storage, times(2)).deleteOwned("b", "/old.jpg");
        verify(storage, never()).deleteOwned("a", "/live.jpg");
        assertTrue(stories.findById(expired).isEmpty());
        assertTrue(stories.findById(active).isPresent());
    }

    private MessageRepository messages() {
        var beans = new DefaultListableBeanFactory();
        return new MessageRepository(db, beans.getBeanProvider(MessageCryptoService.class), groups);
    }

    @Test
    void encryptedReportsAreOptInScopedAndTemporary() {
        props.getJwt().setSecret(UUID.randomUUID().toString());
        var messages = messages();
        var reports = reports(messages);
        String id = messages.insertMessage("b","a","e2e1:opaque",TimeUtil.nowFormatted());
        rejected(HttpStatus.BAD_REQUEST, () -> reports.submit("a","direct",id,"b","spam","",false,"unapproved"));
        reports.submit("a","direct",id,"b","spam","");
        String first = reports.queue(ADMIN).get(0).getString("_id");
        assertNull(reports.inspect(ADMIN,first).text());
        reports.close(ADMIN,first,"dismissed");
        reports.submit("a","direct",id,"b","abuse","",true,"selected text");
        var entry = reports.queue(ADMIN).get(0);
        String report = entry.getString("_id");
        assertFalse(entry.containsKey("excerpt"));
        assertTrue(reports.inspect(ADMIN,report).supplied());
        assertEquals("selected text",reports.inspect(ADMIN,report).text());
        var cases = db.getCollection("moderation_reports");
        var key = Filters.eq("_id",report);
        assertFalse(cases.find(key).first().toJson().contains("selected text"));
        cases.updateOne(key, new Document("$set",new Document("excerptUntil",new Date(0))));
        assertNull(reports.inspect(ADMIN,report).text());
        reports.expireExcerpts();
        assertFalse(cases.find(key).first().containsKey("excerpt"));
        reports.close(ADMIN,report,"resolved");
    }

    @Test
    void gardenModeratorOnlyReceivesAConsentedStatementForTheSelectedMessage() {
        props.getJwt().setSecret(UUID.randomUUID().toString());
        var messages = messages();
        var reports = reports(messages);
        var garden = garden();
        String id = garden.create("a",new GardenService.Plan("Meeting","Draw","art",
                System.currentTimeMillis()+300_000,30,4,true,1,"Europe/Rome"));
        garden.join("b",id);
        String msg = messages.insertGroupMessage("a",id,"e2e1:opaque",TimeUtil.nowFormatted());
        reports.submit("b","room",msg,id,"abuse","");
        String first = reports.queue(ADMIN).get(0).getString("_id");
        assertNull(reports.inspect(ADMIN,first).text());
        reports.close(ADMIN,first,"dismissed");
        reports.submit("b","room",msg,id,"abuse","",true,"selected sentence");
        var entry = reports.queue(ADMIN).get(0);
        String second = entry.getString("_id");
        assertFalse(entry.containsKey("excerpt"));
        rejected(HttpStatus.UNAUTHORIZED, () -> reports.inspect(MEMBER,second));
        assertEquals("selected sentence",reports.inspect(ADMIN,second).text());
        garden.leave("b",id);
        rejected(HttpStatus.NOT_FOUND, () -> reports.inspect(ADMIN,second));
        reports.close(ADMIN,second,"resolved");
        var closed = db.getCollection("moderation_reports").find(Filters.eq("_id",second)).first();
        assertFalse(closed.containsKey("excerpt"));
        assertFalse(closed.containsKey("excerptUntil"));
    }

    private ReportService reports(MessageRepository messages) {
        var admin = new AdminService(users, mock(ChatService.class), social);
        return new ReportService(db, users, messages, groups, new PostRepository(db), stories,
                admin, new RateLimiter(), props, new MessageCryptoService(new CryptoService(props)),garden());
    }

    private GardenService garden() {
        return new GardenService(db,groups,social,new RestrictionService(users),new RateLimiter(),
                new RealtimeNotifier(hub,Optional.empty(),Optional.empty()),new GardenSurvey(db,new GardenInvitations(db,0)));
    }

    @Test
    void moderatorCanCancelOnlyTheReportedDateAndNotifyItsMembers() {
        var garden = garden();
        var reports = reports(messages());
        var id = garden.create("b",new GardenService.Plan("Session","Task","art",
                System.currentTimeMillis()+300_000,30,4,true,2,"Europe/Rome"));
        garden.join("a",id);
        reports.submit("a","garden",id,"","spam","");
        String report = reports.queue(ADMIN).get(0).getString("_id");
        rejected(HttpStatus.UNAUTHORIZED, () -> reports.close(MEMBER,report,"cancelEvent"));
        assertFalse(garden.overview("a").events().get(0).cancelled());
        reports.close(ADMIN,report,"cancelEvent");
        var dates = garden.overview("a").events();
        assertTrue(dates.get(0).cancelled());
        assertFalse(dates.get(1).cancelled());
        assertTrue(reports.queue(ADMIN).isEmpty());
        assertEquals(2,db.getCollection("activity").countDocuments(new Document("kind","gardenCancelled")
                .append("room",id)));
        assertEquals("cancelEvent",db.getCollection("moderation_reports").find(new Document("_id",report))
                .first().getString("action"));
        rejected(HttpStatus.NOT_FOUND, () -> reports.close(ADMIN,report,"cancelEvent"));
        garden.join("a",dates.get(1).id());
        assertTrue(groups.memberIds(dates.get(1).id()).contains("a"));
    }

    @Test
    void directReportsDeduplicateWhileOpenAndOnlyAdminsCanReviewOrCloseThem() {
        var messages = messages();
        var reports = reports(messages);
        String id = messages.insertMessage("b", "a", "Private content", TimeUtil.nowFormatted());
        rejected(HttpStatus.NOT_FOUND, () -> reports.submit("c", "direct", id, "b", "abuse", ""));
        rejected(HttpStatus.NOT_FOUND, () -> reports.submit("a", "direct", id, "c", "abuse", ""));
        rejected(HttpStatus.BAD_REQUEST, () -> reports.submit("b", "direct", id, "a", "abuse", ""));
        reports.submit("a", "direct", id, "b", "abuse", "  Please review  ");
        reports.submit("a", "direct", id, "b", "spam", "duplicate");
        rejected(HttpStatus.UNAUTHORIZED, () -> reports.queue(MEMBER));
        var queue = reports.queue(ADMIN);
        assertEquals(1, queue.size());
        var row = queue.get(0);
        String report = row.getString("_id");
        assertEquals("Please review", row.getString("detail"));
        assertFalse(row.toJson().contains("Private content"));
        rejected(HttpStatus.UNAUTHORIZED, () -> reports.inspect(MEMBER, report));
        rejected(HttpStatus.UNAUTHORIZED, () -> reports.close(MEMBER, report, "resolved"));
        assertEquals(new ReportService.Subject("b", "Private content", null), reports.inspect(ADMIN, report));
        rejected(HttpStatus.BAD_REQUEST, () -> reports.close(ADMIN, report, "unknown"));
        reports.close(ADMIN, report, "resolved");
        assertTrue(reports.queue(ADMIN).isEmpty());
        rejected(HttpStatus.NOT_FOUND, () -> reports.inspect(ADMIN, report));
        rejected(HttpStatus.NOT_FOUND, () -> reports.close(ADMIN, report, "dismissed"));
        var resolved = db.getCollection("moderation_reports").find(Filters.eq("_id", report)).first();
        assertNotNull(resolved);
        assertEquals("resolved", resolved.getString("status"));
        assertEquals(ADMIN.userId(), resolved.getString("reviewedBy"));
        assertNotNull(resolved.getDate("reviewedAt"));
        reports.submit("a", "direct", id, "b", "spam", "new case");
        assertNotEquals(report, reports.queue(ADMIN).get(0).getString("_id"));
    }

    @Test
    void aModeratorCannotRecoverContentAfterMembershipEndsOrAStoryExpires() {
        var messages = messages();
        var reports = reports(messages);
        String room = group("b");
        String id = messages.insertGroupMessage("a", room, "Room message", TimeUtil.nowFormatted());
        rejected(HttpStatus.NOT_FOUND, () -> reports.submit("c", "room", id, room, "other", ""));
        rejected(HttpStatus.NOT_FOUND, () -> reports.submit("b", "room", id, group("b"), "other", ""));
        reports.submit("b", "room", id, room, "other", "");
        String report = reports.queue(ADMIN).get(0).getString("_id");
        assertEquals("Room message", reports.inspect(ADMIN, report).text());
        assertTrue(groups.removeMember(room, "b"));
        rejected(HttpStatus.NOT_FOUND, () -> reports.inspect(ADMIN, report));
        reports.close(ADMIN, report, "dismissed");

        String slide = stories.create("b", "/photo.jpg", "image/jpeg", "Trip");
        rejected(HttpStatus.NOT_FOUND, () -> reports.submit("c", "story", slide, "", "spam", ""));
        reports.submit("a", "story", slide, "", "spam", "");
        String caseId = reports.queue(ADMIN).get(0).getString("_id");
        assertEquals(new ReportService.Subject("b", "Trip", StoryService.path(slide) + "?review=" + caseId), reports.inspect(ADMIN, caseId));
        db.getCollection(CollectionNames.STORIES).updateOne(Filters.eq("_id", slide),
                Updates.set("created_at", TimeUtil.nowSeconds() - DAY));
        rejected(HttpStatus.NOT_FOUND, () -> reports.inspect(ADMIN, caseId));
        rejected(HttpStatus.NOT_FOUND, () -> reports.submit("a", "story", slide, "", "spam", ""));
    }

    @Test
    void roomParticipantsMustBeCurrentMembersAndOnlyReadyPeersCanReceiveOffers() {
        String room = group("b", "c");
        String channel = groups.create("a", "News", "", true);
        rejected(HttpStatus.FORBIDDEN, () -> video.join(channel, "a"));
        rejected(HttpStatus.FORBIDDEN, () -> video.join(room, "d"));
        String alice = video.join(room, "a");
        String bob = video.join(room, "b");
        assertTrue(video.pulse(room, "a", alice).isEmpty());
        var offer = new RoomVideoService.Description(alice, bob, "offer", "v=0");
        rejected(HttpStatus.FORBIDDEN, () -> video.signal(room, "a", offer));
        BooleanSupplier active = () -> true;
        var stream = new SseEmitter();
        when(hub.connect(bob, true, active)).thenReturn(stream);
        assertSame(stream, video.listen(room, "b", bob, active));
        rejected(HttpStatus.FORBIDDEN, () -> video.listen(room, "a", bob, active));
        assertEquals(List.of(new RoomVideoService.Participant(alice, "Alice")), video.pulse(room, "b", bob));
        assertEquals(List.of(new RoomVideoService.Participant(bob, "Bob")), video.pulse(room, "a", alice));
        when(hub.pushToUser(eq(bob), any())).thenReturn(true);
        assertTrue(video.signal(room, "a", offer));
        verify(hub).pushToUser(eq(bob), argThat(frame -> "incoming-offer".equals(frame.path("type").asText())
                && alice.equals(frame.path("from").asText()) && room.equals(frame.path("callId").asText())));
        verify(hub, never()).pushToAll(anyString(), any());
        video.leave(room, "a", bob);
        assertEquals(2, video.count(room, "a"));
        users.addBlocked("b", "c");
        rejected(HttpStatus.FORBIDDEN, () -> video.join(room, "c"));
        assertTrue(groups.removeMember(room, "b"));
        assertEquals(1, video.count(room, "a"));
        assertTrue(video.pulse(room, "a", alice).isEmpty());
        rejected(HttpStatus.FORBIDDEN, () -> video.pulse(room, "b", bob));
        rejected(HttpStatus.FORBIDDEN, () -> video.listen(room, "b", bob, active));
        rejected(HttpStatus.NOT_FOUND, () -> video.signal(room, "a", offer));
        video.leave(room, "a", alice);
        assertEquals(0, video.count(room, "a"));
    }

    @Test
    void sixSeatsAreSharedAcrossInstancesAndExpiredLeasesCannotBeRenewed() {
        String room = group("b", "c", "d", "e", "f", "g");
        var other = new RoomVideoService(db, groups, users, social, new RestrictionService(users),
                hub, mock(RealtimeNotifier.class));
        String first = video.join(room, "a");
        rejected(HttpStatus.TOO_MANY_REQUESTS, () -> other.join(room, "a"));
        for (String member : List.of("b", "c", "d", "e", "f")) other.join(room, member);
        assertEquals(6, video.count(room, "b"));
        rejected(HttpStatus.TOO_MANY_REQUESTS, () -> video.join(room, "g"));

        // Move only the first lease into the past without waiting for the TTL monitor.
        var seat = Filters.and(Filters.eq("_id", room), Filters.eq("peers.session", first));
        var expired = Updates.set("peers.$.seen", new Date(System.currentTimeMillis() - 60_000L));
        assertEquals(1, db.getCollection("room_video").updateOne(seat, expired).getModifiedCount());
        assertEquals(5, other.count(room, "b"));
        rejected(HttpStatus.NOT_FOUND, () -> video.pulse(room, "a", first));
        String replacement = other.join(room, "a");
        assertNotEquals(first, replacement);
        video.leave(room, "a", first);
        assertEquals(6, video.count(room, "b"));
        video.leave(room, "a", replacement);
        assertNotNull(other.join(room, "g"));
        assertEquals(6, video.count(room, "g"));
    }
}
