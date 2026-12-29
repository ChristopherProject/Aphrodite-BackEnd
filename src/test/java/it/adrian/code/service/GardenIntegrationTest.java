package it.adrian.code.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.*;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.*;
import static it.adrian.code.service.GardenService.DAY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named="APHRODITE_INTEGRATION", matches="true")
class GardenIntegrationTest {
    private MongoClient client;
    private MongoDatabase db;
    private GardenService garden;
    private GardenSurvey survey;
    private GroupRepository groups;
    private SocialService social;
    private final long now = System.currentTimeMillis();

    @BeforeEach void open() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_"+UUID.randomUUID());
        groups = new GroupRepository(db);
        var users = new UserRepository(db);
        var notifier = mock(RealtimeNotifier.class);
        social = new SocialService(users,mock(UserService.class),notifier);
        survey = new GardenSurvey(db,new GardenInvitations(db,0));
        garden = new GardenService(db,groups,social,new RestrictionService(users),new RateLimiter(),notifier,survey);
        for (String id : List.of("a","b","c","d")) {
            db.getCollection(USERS).insertOne(new Document("_id",id).append("username","user"+id));
            survey.enroll(id,now);
        }
    }

    @Test void limitedPilotUsesOneSeatPerVerifiedSignup() throws Exception {
        var open = new GardenInvitations(db,0);
        assertNull(open.check(null));
        assertThrows(IllegalArgumentException.class, () -> new GardenInvitations(db,301));
        var invites = new GardenInvitations(db,2);
        var pilot = new GardenSurvey(db,invites);
        assertNull(pilot.question("existing",now));
        assertEquals(0,pilot.totals().enrolled());
        var first = invites.issue();
        var original = invites.status().pending().get(0);
        assertNotEquals(original.ref(),first.code());
        invites.revoke(original.ref());
        assertThrows(ApiException.class,() -> invites.check(first.code()));
        var current = invites.issue();
        invites.issue();
        assertThrows(ApiException.class,invites::issue);
        String digest = invites.check(current.code());
        assertNotEquals(current.code(),digest);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> join = () -> {
                try { invites.redeem(digest); return 1; }
                catch (ApiException unavailable) { return 0; }
            };
            var accepted = pool.invokeAll(List.of(join,join));
            assertEquals(1,accepted.get(0).get()+accepted.get(1).get());
        } finally { pool.shutdownNow(); }
        pilot.enroll("new",now);
        assertEquals(1,pilot.totals().enrolled());
        assertEquals(1,invites.status().used());
        assertEquals(1,invites.status().pending().size());
        assertThrows(ApiException.class,() -> invites.check(current.code()));
        db.getCollection("garden_invitations").updateOne(exists("expires"),set("expires",new Date(0)));
        assertTrue(invites.status().pending().isEmpty());
        assertNotNull(invites.issue());
        assertEquals(1,invites.status().used());
    }

    @AfterEach void close() {
        try { db.drop(); } finally { client.close(); }
    }

    private String create(int seats, int weeks) {
        return garden.create("a", new GardenService.Plan("Playtest","Find the door","gaming",
                now+300_000,30,seats,true,weeks,"Europe/Rome"));
    }

    @Test void oneOffReunionIsSuggestedOnlyAfterCommonAttendanceAndNeverAutoBooks() {
        String first = create(4,1);
        garden.join("b",first);
        garden.join("c",first);
        garden.attend("a",first);
        var plan = new GardenService.Plan("Again","Play another level","gaming",now+DAY,45,4,true,1,"UTC");
        assertThrows(ApiException.class, () -> garden.propose("b",first,plan));
        garden.attend("b",first);
        assertThrows(ApiException.class, () -> garden.propose("b",first,new GardenService.Plan(
                "Again","Overlap","gaming",now+600_000,45,4,true,1,"UTC")));
        String next = garden.propose("b",first,plan);
        var guest = garden.overview("a").events().stream().filter(e -> e.id().equals(next)).findFirst().orElseThrow();
        assertEquals(first,guest.reunionOf());
        assertFalse(guest.joined());
        assertTrue(guest.people().isEmpty());
        assertEquals(3,guest.remaining());
        for (String id : List.of("c","d"))
            assertNull(garden.overview(id).events().stream().filter(e -> e.id().equals(next)).findFirst().orElseThrow().reunionOf());
        garden.join("a",next);
        assertEquals(2,garden.overview("a").events().stream().filter(GardenService.Event::joined).count());
        garden.cancel("a",first);
        assertThrows(ApiException.class, () -> garden.propose("b",first,plan));
        assertNull(garden.overview("a").events().stream().filter(e -> e.id().equals(next)).findFirst().orElseThrow().reunionOf());
    }

    @Test void weeklyTimesSurviveDstAndInterestsStayPrivate() {
        var local = ZonedDateTime.parse("2027-03-25T21:00:00+01:00[Europe/Rome]");
        long start = local.toInstant().toEpochMilli();
        var dates = GardenService.occurrences(new GardenService.Plan("Test","Task","art",start,45,4,true,2,"Europe/Rome"),start-DAY);
        assertEquals(local.plusWeeks(1).toInstant().toEpochMilli(),dates.get(1).longValue());
        garden.preferences("a",new GardenService.Profile(List.of("art","gaming","art"),"both"));
        assertEquals(List.of("art","gaming"),garden.overview("a").interests());
        assertEquals(new GardenService.Profile(List.of(),"both"), garden.profile("b","a"));
        assertThrows(ApiException.class, () -> create(1,1));
        assertThrows(ApiException.class, () -> create(4,9));
        String first = create(3,3);
        var rows = garden.overview("b").events();
        assertEquals(3,rows.size());
        assertEquals(1,rows.stream().map(GardenService.Event::series).distinct().count());
        assertEquals(first,rows.get(0).id());
        assertTrue(rows.get(0).people().isEmpty());
        garden.join("b",first);
        garden.join("b",first);
        assertEquals(1,garden.overview("b").events().get(0).remaining());
        assertThrows(ApiException.class,() -> garden.attend("b",rows.get(1).id()));
        assertThrows(ApiException.class,() -> garden.cancel("b",first));
        garden.reminder("b",first,false);
        garden.reminders();
        assertEquals(0,db.getCollection("activity").countDocuments(eq("owner","b")));
        garden.reminder("b",first,true);
        garden.reminders();
        garden.reminders();
        assertEquals(1,db.getCollection("activity").countDocuments(eq("owner","b")));
        garden.cancel("a",first);
        assertTrue(garden.overview("b").events().get(0).cancelled());
        assertThrows(ApiException.class, () -> garden.join("c", first));
    }

    @Test void onlyOneCallerGetsTheLastSeatAndRemovedMemberCannotRejoin() throws Exception {
        String id = create(2,1);
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            var pending = new ArrayList<Future<Boolean>>();
            for (String user : List.of("b","c")) pending.add(pool.submit(() -> {
                barrier.await(10,TimeUnit.SECONDS);
                try { garden.join(user,id); return true; }
                catch (ApiException conflict) { return false; }
            }));
            assertNotEquals(pending.get(0).get(), pending.get(1).get());
        } finally { pool.shutdownNow(); }
        var members = groups.memberIds(id);
        assertEquals(2,members.size());
        assertFalse(groups.addMember(groups.findById(id).orElseThrow(),"d","a"));
        assertTrue(groups.removeMember(id,members.get(1),"a"));
        assertThrows(ApiException.class, () -> garden.join(members.get(1),id));
        garden.join("d",id);
        garden.leave("d",id);
        assertEquals(List.of("a"),groups.memberIds(id));
    }

    @Test void contactsAreIndependentOfReservationsAndRequireBothParticipants() {
        String id = create(4,1);
        social.block("c","a");
        assertThrows(ApiException.class, () -> garden.join("c",id));
        assertTrue(garden.overview("c").events().isEmpty());
        garden.join("b",id);
        garden.attend("a",id);
        assertThrows(ApiException.class, () -> garden.contact("a",id,"b"));
        garden.attend("b",id);
        garden.contact("a",id,"b");
        assertFalse(social.areFriends("a","b"));
        assertEquals(1,social.contactRequestCount("b"));
        social.dismissContact("b","a");
        assertTrue(garden.overview("b").events().get(0).joined());
        assertEquals("none",garden.overview("b").events().get(0).people().get(0).contact());
        garden.contact("b",id,"a");
        assertTrue(social.areFriends("a","b"));
        social.block("a","b");
        assertThrows(ApiException.class, () -> garden.contact("b",id,"a"));
    }

    @Test void publicRegistrationReportsOpenSeatsByAreaWithoutExposingInvitationControls() {
        var open = new GardenInvitations(db,0);
        assertThrows(ApiException.class,open::issue);
        var first = create(3,1);
        var second = garden.create("a",new GardenService.Plan("Book","Read","books",
                now+7_200_000,30,4,true,2,"Europe/Rome","milano",1));
        var cancelled = garden.create("b",new GardenService.Plan("Film","Watch","film",
                now+300_000,30,3,true,1,"Europe/Rome","bergamo",0));
        garden.cancel("b",cancelled);
        var summary = open.status();
        assertEquals(0,summary.capacity());
        assertTrue(summary.pending().isEmpty());
        assertEquals(new GardenInvitations.Week(1,2,5,1), summary.week());
        assertEquals(new GardenInvitations.Week(1,1,2,0), summary.areas().get("online"));
        assertEquals(new GardenInvitations.Week(1,1,3,1), summary.areas().get("milano"));
        assertEquals(new GardenInvitations.Week(0,0,0,0), summary.areas().get("bergamo"));
        garden.join("b",second,true);
        garden.join("c",first);
        garden.join("d",first);
        assertEquals(new GardenInvitations.Week(1,1,2,0), open.status().week());
        assertEquals(0,open.status().areas().get("online").meetings());
    }

    @Test void reservedSeatsAreIndependentAcrossDatesAndReturnOnDeparture() {
        var pilot = new GardenInvitations(db,100);
        var plan = new GardenService.Plan("Playtest","Find the door","gaming",
                now+300_000,30,3,true,2,"Europe/Rome","milano",1);
        String id = garden.create("a",plan);
        assertEquals(new GardenInvitations.Week(1,1,2,1),pilot.status().week());
        garden.join("b",id);
        assertEquals(new GardenInvitations.Week(1,1,1,1),pilot.status().week());
        var cards = garden.overview("c").events();
        assertEquals("milano",cards.get(0).area());
        assertEquals(1,cards.get(0).remaining());
        assertTrue(cards.get(0).onlySolo());
        assertFalse(cards.get(1).onlySolo());
        assertTrue(cards.get(0).people().isEmpty());
        assertThrows(ApiException.class, () -> garden.join("c",id));
        garden.join("c",id,true);
        garden.join("c",id,true);
        assertThrows(ApiException.class, () -> garden.join("d",id,true));
        assertEquals(new GardenInvitations.Week(0,0,0,0),pilot.status().week());
        garden.reminders();
        garden.leave("c",id);
        assertEquals(0,db.getCollection("activity").countDocuments(and(eq("owner","c"),eq("room",id))));
        assertEquals(1,garden.overview("d").events().get(0).soloRemaining());
        assertThrows(ApiException.class, () -> garden.join("d",id));
        garden.join("d",id,true);
        garden.join("d",cards.get(1).id());
        assertEquals(0,garden.overview("d").events().get(0).soloRemaining());
        assertEquals(1,garden.overview("d").events().get(1).soloRemaining());
        garden.cancel("a",id);
        assertThrows(ApiException.class, () -> garden.join("d",id,true));
        assertEquals(new GardenInvitations.Week(0,0,0,0),pilot.status().week());
        assertEquals(0,db.getCollection("activity").countDocuments(and(eq("kind","garden"),eq("room",id))));
    }

    @Test void twoOrdinaryBookingsCannotUseTheSeatHeldForASoloGuest() throws Exception {
        String id = garden.create("a",new GardenService.Plan("Playtest","Test","gaming",
                now+300_000,30,3,true,1,"Europe/Rome","bergamo",1));
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            var pending = new ArrayList<Future<Boolean>>();
            for (String user : List.of("b","c")) pending.add(pool.submit(() -> {
                barrier.await(10,TimeUnit.SECONDS);
                try { garden.join(user,id); return true; }
                catch (ApiException conflict) { return false; }
            }));
            assertNotEquals(pending.get(0).get(), pending.get(1).get());
        } finally { pool.shutdownNow(); }
        garden.join("d",id,true);
        assertEquals(3,groups.memberIds(id).size());
    }

    @Test void rejectUnknownLocationsAndImpossibleQuotasAndReadEarlierEvents() {
        assertThrows(ApiException.class, () -> garden.create("a",new GardenService.Plan("Test","Task","art",
                now+300_000,45,2,true,1,"Europe/Rome","online",2)));
        assertThrows(ApiException.class, () -> garden.create("a",new GardenService.Plan("Test","Task","art",
                now+300_000,45,2,true,1,"Europe/Rome","address",0)));
        assertThrows(ApiException.class, () -> garden.create("a",new GardenService.Plan("Test","Task","art",
                now+300_000,45,7,false,1,"Europe/Rome","online",0)));
        String id = create(2,1);
        db.getCollection(GROUPS).updateOne(eq("_id",id),
                combine(unset("garden.area"),unset("garden.solo"),unset("garden.soloSeats")));
        assertEquals("online",garden.overview("b").events().get(0).area());
        garden.join("b",id);
        assertTrue(garden.overview("b").events().get(0).joined());
    }

    @Test void doubleReciprocityCountsEachPersonOnceAndExpiresNames() {
        String id = create(4,1);
        for (String user : List.of("a","b","c")) {
            garden.join(user,id);
            garden.attend(user,id);
        }
        assertNull(survey.question("a",now));
        long first = now + 7 * DAY, second = now + 30 * DAY;
        assertThrows(ApiException.class, () -> survey.answer("a",new GardenSurvey.Answer(7,List.of("d")),first));
        for (int day : List.of(7,30)) {
            long time = day == 7 ? first : second;
            survey.answer("a",new GardenSurvey.Answer(day,List.of("b","c")),time);
            survey.answer("b",new GardenSurvey.Answer(day,List.of("a")),time);
            survey.answer("c",new GardenSurvey.Answer(day,day == 7 ? List.of("a") : List.of()),time);
            assertNull(survey.question("a",time));
        }
        assertEquals(4,survey.totals().enrolled());
        assertEquals(3,survey.totals().both());
        assertEquals(2,survey.totals().mutual());
        survey.prune(now + 45 * DAY);
        assertEquals(0,db.getCollection(GardenSurvey.STUDY).countDocuments(or(exists("wave7"),exists("wave30"))));
        assertEquals(2,survey.totals().mutual());
        GardenSurvey.erase(db,"b");
        assertEquals(3,survey.totals().enrolled());
        assertEquals(0,db.getCollection(GROUPS).countDocuments(eq("garden.attended","b")));
    }

    @Test void tonightUsesLocalMidnightAndOnePrivateAlertWithoutBooking() {
        var beforeDst = ZonedDateTime.parse("2027-03-28T00:15:00+01:00[Europe/Rome]");
        assertEquals(Date.from(beforeDst.plusDays(1).withMinute(0).toInstant()),
                GardenWatches.midnight(beforeDst.toInstant().toEpochMilli(),"Europe/Rome"));
        assertThrows(ApiException.class,() -> GardenWatches.midnight(now,"nowhere"));
        assertThrows(ApiException.class,() -> garden.tonight("c",new GardenService.Tonight(true,"???","",false,"UTC")));
        // Use a zone with several hours left in the day regardless of when CI runs.
        var zone = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneOffset.UTC).getHour() < 12 ?
                "UTC" : "Pacific/Honolulu";
        var watch = new GardenService.Tonight(true,"gaming","bergamo",false,zone);
        garden.tonight("c",watch);
        assertNull(garden.overview("a").tonight());
        assertEquals("bergamo",garden.overview("c").tonight().area());
        create(3,1);
        garden.opportunities();
        assertNotNull(garden.overview("c").tonight());
        String id = garden.create("a",new GardenService.Plan("Game","Task","gaming",
                now+300_000,30,3,true,2,zone,"bergamo",0));
        garden.opportunities();
        garden.opportunities();
        assertNull(garden.overview("c").tonight());
        assertEquals(List.of("a"),groups.memberIds(id));
        var alerts = db.getCollection("activity").find(eq("owner","c")).into(new ArrayList<>());
        assertEquals(1,alerts.size());
        assertEquals(id,alerts.get(0).getString("room"));
        assertEquals(Set.of(id),GardenWatches.visibleAlerts(db,"c",alerts));
        assertEquals(1,garden.overview("c").events().stream().filter(GardenService.Event::opportunity).count());
        garden.join("b",id);
        social.block("c","b");
        assertTrue(GardenWatches.visibleAlerts(db,"c",alerts).isEmpty());
        garden.tonight("c",watch);
        garden.tonight("c",new GardenService.Tonight(false,null,null,false,null));
        assertNull(garden.overview("c").tonight());
    }

    @Test void rearmingTonightRefreshesTheSameOpportunityExactlyOnce() {
        var zone = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneOffset.UTC).getHour() < 12 ?
                "UTC" : "Pacific/Honolulu";
        var watch = new GardenService.Tonight(true,"gaming","",false,zone);
        String id = create(3,1);
        var inbox = db.getCollection("activity");
        var target = and(eq("owner","c"),eq("room",id),eq("kind",GardenWatches.KIND));
        garden.tonight("c",watch);
        garden.opportunities();
        var original = inbox.find(target).first();
        assertNotNull(original);
        inbox.updateOne(target,combine(set("seen",true),set("time",new Date(now-1_000))));
        garden.tonight("c",watch);
        var watches = db.getCollection(GardenWatches.COLLECTION);
        var pending = watches.find(eq("owner","c")).first();
        assertNotNull(pending);
        garden.opportunities();
        var renewed = inbox.find(target).first();
        assertNotNull(renewed);
        assertNotEquals(original.getString("eventId"),renewed.getString("eventId"));
        assertFalse(renewed.getBoolean("seen"));
        // Simulate a restart after writing the alert but before clearing the watch.
        watches.insertOne(pending);
        inbox.updateOne(target,set("seen",true));
        renewed.put("seen",true);
        garden.opportunities();
        assertEquals(1,inbox.countDocuments(target));
        assertEquals(renewed,inbox.find(target).first());
        assertNull(garden.overview("c").tonight());
    }

    @Test void waitlistIsPrivateChecksSoloAndOnlyConsumesAnAvailableSeatAfterBooking() throws Exception {
        String id = garden.create("a",new GardenService.Plan("Game","Task","gaming",
                now+300_000,30,3,true,1,"UTC","online",1));
        assertThrows(ApiException.class,() -> garden.waitlist("b",id,true,false));
        garden.join("b",id);
        garden.waitlist("c",id,true,false);
        assertThrows(ApiException.class,() -> garden.waitlist("d",id,true,true));
        assertFalse(garden.overview("a").events().get(0).watching());
        assertTrue(garden.overview("c").events().get(0).watching());
        garden.opportunities();
        assertEquals(0,db.getCollection("activity").countDocuments(eq("kind",GardenWatches.KIND)));
        garden.leave("b",id);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(garden::opportunities);
            var b = pool.submit(garden::opportunities);
            a.get();
            b.get();
        } finally { pool.shutdownNow(); }
        assertEquals(1,db.getCollection("activity").countDocuments(eq("owner","c")));
        assertFalse(garden.overview("c").events().get(0).watching());
        assertEquals(2,garden.overview("c").events().get(0).remaining());
        garden.join("c",id);
        assertEquals(0,db.getCollection("activity").countDocuments(eq("owner","c")));
        garden.join("b",id,true);
        garden.waitlist("d",id,true,true);
        assertTrue(garden.overview("d").events().get(0).watchSolo());
        garden.leave("b",id);
        garden.opportunities();
        assertEquals(1,db.getCollection("activity").countDocuments(eq("owner","d")));
        garden.cancel("a",id);
        assertEquals(0,db.getCollection("activity").countDocuments(eq("owner","d")));
    }

    @Test void failedNotificationCanResumeAndRewatchingALaterReleaseWorks() {
        var watches = new GardenWatches(db);
        var id = create(2,1);
        garden.join("b",id);
        garden.waitlist("c",id,true,false);
        garden.leave("b",id);
        assertThrows(IllegalStateException.class, () -> watches.dispatch(now,(room,user,armedAt) -> {
            throw new IllegalStateException("interrupted");
        }));
        watches.dispatch(now+500,(room,user,armedAt) -> fail("overlapping lease"));
        var received = new ArrayList<String>();
        watches.dispatch(now+61_000,(room,user,armedAt) -> received.add(user));
        assertEquals(List.of("c"),received);
        for (int i=0; i<2; i++) {
            garden.join("b",id);
            garden.waitlist("c",id,true,false);
            assertFalse(garden.overview("c").events().get(0).opportunity());
            garden.leave("b",id);
            garden.opportunities();
            assertTrue(garden.overview("c").events().get(0).opportunity());
        }
    }

    @Test void expiredRemovedBlockedAndWithdrawnWatchesDoNotNotify() {
        String id = create(2,1);
        garden.join("b",id);
        garden.waitlist("c",id,true,false);
        garden.waitlist("c",id,false,false);
        garden.waitlist("d",id,true,false);
        social.block("d","a");
        garden.leave("b",id);
        garden.opportunities();
        assertEquals(0,db.getCollection(GardenWatches.COLLECTION).countDocuments());
        assertThrows(ApiException.class,() -> garden.waitlist("d",id,true,false));
        garden.join("b",id);
        groups.removeMember(id,"b","a");
        garden.join("c",id);
        assertThrows(ApiException.class,() -> garden.waitlist("b",id,true,false));
        garden.tonight("c",new GardenService.Tonight(true,"","",true,"UTC"));
        db.getCollection(GardenWatches.COLLECTION).updateMany(eq("owner","c"),set("expires",new Date(0)));
        assertNull(garden.overview("c").tonight());
        garden.opportunities();
        assertEquals(0,db.getCollection("activity").countDocuments(eq("kind",GardenWatches.KIND)));
        garden.tonight("c",new GardenService.Tonight(true,"","",true,"UTC"));
        GardenSurvey.erase(db,"c");
        assertEquals(0,db.getCollection(GardenWatches.COLLECTION).countDocuments(eq("owner","c")));
    }

    @Test void reliabilityExcludesTinySamplesOldDatesAndHandoffsAndCountsCancellations() {
        var rooms = db.getCollection(GROUPS);
        create(3,1);
        for (int i=0; i<5; i++) {
            String id = create(3,1);
            garden.join("b",id);
            if (i==1) garden.cancel("a",id);
            else {
                garden.attend("a",id);
                if (i!=2) garden.attend("b",id);
            }
            rooms.updateOne(eq("_id",id),combine(set("garden.start",now-100*DAY),
                    set("garden.end",now-(i==3 ? 91 : 1)*DAY),set("garden.transferred",i==4)));
            if (i<2) assertNull(garden.overview("c").events().get(0).reliability());
        }
        assertEquals(new GardenService.Reliability(1,3),garden.overview("c").events().get(0).reliability());
        garden.preferences("c",new GardenService.Profile(List.of("gaming"),"",false));
        assertFalse(garden.overview("c").suggestions());
        assertTrue(garden.overview("d").suggestions());
        assertNull(garden.profile("d","c").suggestions());
    }
}
