package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.UpdateOptions;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.*;

/** Each occurrence is one ordinary encrypted room. The members array is also the seat ledger. */
@Service
public class GardenService {
    static final long DAY = 86_400_000L;
    static final int NOTICE = 15 * 60_000;
    private static final Set<String> TOPICS = Set.of("gaming","art","coding","music","film","books","sport","other");
    private static final Set<String> INTENTS = Set.of("", "friends", "collab", "both");
    static final Set<String> AREAS = Set.of("online", "milano", "bergamo");
    private final MongoCollection<Document> rooms, users, activity;
    private final GroupRepository groups;
    private final SocialService social;
    private final RestrictionService restrictions;
    private final RateLimiter rate;
    private final RealtimeNotifier events;
    private final GardenSurvey surveys;
    private final GardenWatches watches;

    public GardenService(MongoDatabase db, GroupRepository groups, SocialService social, RestrictionService restrictions,
                         RateLimiter rate, RealtimeNotifier events, GardenSurvey surveys) {
        this.rooms = db.getCollection(GROUPS);
        this.users = db.getCollection(USERS);
        this.activity = db.getCollection("activity");
        this.groups = groups;
        this.social = social;
        this.restrictions = restrictions;
        this.rate = rate;
        this.events = events;
        this.surveys = surveys;
        this.watches = new GardenWatches(db);
        rooms.createIndex(Indexes.ascending("owner_id","garden.end"));
        rooms.createIndex(Indexes.ascending("garden.start", "garden.end"));
        rooms.createIndex(Indexes.ascending("members", "garden.end"));
        rooms.createIndex(Indexes.ascending("garden.reunionOf", "garden.end"));
    }

    public record Profile(List<String> interests, String intent, Boolean suggestions) {
        public Profile(List<String> interests, String intent) { this(interests,intent,null); }
    }
    public record Plan(String title, String task, String interest, long start, int duration, int capacity,
                       boolean micOptional, int weeks, String zone, String area, int soloSeats) {
        public Plan {
            if (area == null) area = "online";
        }

        public Plan(String title, String task, String interest, long start, int duration, int capacity,
                    boolean micOptional, int weeks, String zone) {
            this(title, task, interest, start, duration, capacity, micOptional, weeks, zone, "online", 0);
        }
    }
    public record Person(String id, String username, String intent, boolean attended, String contact) {}
    public record Event(String id, String title, String task, String interest, long start, int duration, int capacity,
                        int remaining, boolean micOptional, String series, String hostId, String host, boolean joined,
                        boolean attended, boolean remind, boolean cancelled, List<Person> people,
                        String area, int soloRemaining, boolean onlySolo, boolean watching, boolean watchSolo,
                        boolean opportunity, Reliability reliability, String reunionOf) {}
    public record Tonight(boolean enabled, String topic, String area, boolean solo, String zone) {}
    public record Availability(String topic, String area, boolean solo, long expires) {}
    public record Reliability(int confirmed, int dates) {}
    public record Overview(List<String> interests, String intent, List<Event> events, GardenSurvey.Question survey,
                           Availability tonight, boolean suggestions) {}

    static List<String> topics(List<String> values) {
        if (values == null || values.size() > TOPICS.size()
                || values.stream().anyMatch(v -> v == null || !TOPICS.contains(v)))
            throw ApiException.badRequest("invalid interests");
        return values.stream().distinct().toList();
    }

    private static ApiException missing() { return ApiException.notFound("event unavailable"); }
    private static ApiException conflict() { return new ApiException(HttpStatus.CONFLICT, "event changed or full"); }
    static List<String> ids(Document row, String key) { return row.getList(key, String.class, List.of()); }
    static boolean blocked(Document a, Document b) {
        return a == null || b == null || ids(a,"enemies").contains(b.getString("_id"))
                || ids(b,"enemies").contains(a.getString("_id"));
    }
    private static String intent(Document user) { return Objects.toString(user.get("garden_intent"),""); }
    private static String relationship(Document me, Document peer) {
        String id = peer.getString("_id");
        if (ids(me, "friends").contains(id))
            return ids(peer, "friends").contains(me.getString("_id")) ? "mutual" : "sent";
        return ids(me, "contact_requests").contains(id) ? "received" : "none";
    }

    private Map<String, Document> profiles(Set<String> ids) {
        var result = new HashMap<String, Document>();
        for (var user : users.find(and(in("_id", ids), ne("banned",true), exists("deleting",false)))
                .projection(include("username","garden_intent","garden_interests","garden_suggestions","friends","enemies","contact_requests"))) {
            result.put(user.getString("_id"), user);
        }
        return result;
    }

    public Profile profile(String me, String peer) {
        var batch = profiles(new HashSet<>(List.of(me, peer)));
        Document user = batch.get(peer);
        if (blocked(batch.get(me), user)) throw missing();
        return new Profile(me.equals(peer) ? ids(user, "garden_interests") : List.of(), intent(user));
    }

    public void preferences(String me, Profile profile) {
        if (profile.intent() == null || !INTENTS.contains(profile.intent())) throw ApiException.badRequest("invalid intent");
        var changes = new ArrayList<Bson>(List.of(set("garden_intent",profile.intent()),
                set("garden_interests",topics(profile.interests()))));
        if (profile.suggestions() != null) changes.add(set("garden_suggestions",profile.suggestions()));
        users.updateOne(eq("_id",me),combine(changes));
    }

    public Overview overview(String me) {
        long now = System.currentTimeMillis();
        var subscriptions = watches.mine(me,now);
        var availability = subscriptions.remove("");
        var alerts = new HashSet<String>();
        for (var item : activity.find(and(eq("owner",me),eq("kind",GardenWatches.KIND))).projection(include("room")))
            alerts.add(item.getString("room"));
        var tonight = availability == null ? null : new Availability(availability.getString("topic"),
                availability.getString("area"),availability.getBoolean("solo"),availability.getDate("expires").getTime());
        var rows = new LinkedHashMap<String,Document>();
        for (var room : rooms.find(and(eq("members",me), gt("garden.end", now - 30 * DAY)))
                .sort(Indexes.ascending("garden.start")).limit(500)) rows.put(room.getString("_id"), room);
        var available = and(gt("garden.end",now), ne("garden.cancelled",true), ne("members",me),
                ne("garden.removed",me));
        for (var room : rooms.find(available).sort(Indexes.ascending("garden.start")).limit(250))
            rows.put(room.getString("_id"), room);
        // Include proposals for my check-ins even when a busy calendar fills Explore.
        var attended = new HashSet<String>();
        for (var row : rows.values()) {
            var data = row.get("garden", Document.class);
            if (ids(row,"members").contains(me) && ids(data,"attended").contains(me)
                    && !data.getBoolean("cancelled",false)) attended.add(row.getString("_id"));
        }
        if (!attended.isEmpty()) for (var room : rooms.find(and(available,in("garden.reunionOf",attended)))
                .sort(Indexes.ascending("garden.start")).limit(100))
            rows.put(room.getString("_id"),room);
        // Keep watched dates accessible even if they fall beyond the discovery page.
        var tracked = new HashSet<>(subscriptions.keySet());
        tracked.addAll(alerts);
        if (!tracked.isEmpty()) for (var room : rooms.find(and(available,in("_id",tracked))))
            rows.put(room.getString("_id"),room);
        var keys = new HashSet<String>();
        keys.add(me);
        var hosts = new HashSet<String>();
        for (var room : rows.values()) hosts.add(room.getString("owner_id"));
        var reliability = reliability(hosts,now);
        for (var room : rows.values()) keys.addAll(ids(room,"members"));
        var people = profiles(keys);
        var self = people.get(me);
        if (self == null) throw missing();
        var cards = new ArrayList<Event>();
        for (var row : rows.values()) {
            Document data = row.get("garden", Document.class);
            String owner = row.getString("owner_id");
            Document host = people.get(owner);
            List<String> members = ids(row, "members");
            boolean joined = members.contains(me);
            if (blocked(self, host) || !joined &&
                    members.stream().anyMatch(id -> blocked(self, people.get(id)))) continue;
            var roster = new ArrayList<Person>();
            if (joined) for (String id : members) {
                var person = people.get(id);
                if (!blocked(self, person)) roster.add(new Person(id, person.getString("username"), intent(person),
                        ids(data,"attended").contains(id), relationship(self, person)));
            }
            int capacity = data.getInteger("capacity");
            int remaining = Math.max(0, capacity - members.size());
            int solo = soloRemaining(data, members, remaining);
            var watch = subscriptions.get(row.getString("_id"));
            // The new activity is public like any ordinary date. Its connection to a
            // past meeting is private to people still entitled to see both meetings.
            String source = data.getString("reunionOf");
            Document prior = attended.contains(source) ? rows.get(source) : null;
            if (prior == null || data.getBoolean("transferred",false)
                    || blocked(self,people.get(prior.getString("owner_id")))
                    || !ids(prior,"members").contains(owner)
                    || !ids(prior.get("garden",Document.class),"attended").contains(owner)) source = null;
            cards.add(new Event(row.getString("_id"), row.getString("name"), row.getString("description"),
                    data.getString("interest"), data.getLong("start"), data.getInteger("duration"), capacity,
                    remaining, data.getBoolean("micOptional"), data.getString("series"),
                    owner, host.getString("username"), joined, joined && ids(data,"attended").contains(me),
                    joined && ids(data,"remind").contains(me), data.getBoolean("cancelled",false), roster,
                    data.get("area", "online"), solo, solo > 0 && solo == remaining,
                    !joined && watch != null, !joined && watch != null && watch.getBoolean("solo"),
                    !joined && remaining > 0 && alerts.contains(row.getString("_id")), reliability.get(owner),source));
        }
        cards.sort(Comparator.comparingLong(Event::start));
        return new Overview(ids(self,"garden_interests"), intent(self), cards, surveys.question(me, now),
                tonight,self.getBoolean("garden_suggestions",true));
    }

    // Only completed dates with a guest count. A host needs a second check-in for
    // confirmation. Cancellations with bookings count in the denominator.
    private Map<String,Reliability> reliability(Set<String> hosts, long now) {
        var result = new HashMap<String,Reliability>();
        if (hosts.isEmpty()) return result;
        var past = and(in("owner_id",hosts),gt("garden.end",now-90*DAY),lte("garden.end",now),
                exists("members.1"),ne("garden.transferred",true));
        for (var room : rooms.find(past).projection(include("owner_id","garden.attended","garden.cancelled"))) {
            var data = room.get("garden",Document.class);
            var host = room.getString("owner_id");
            var attendees = ids(data,"attended");
            boolean confirmed = !data.getBoolean("cancelled",false) && attendees.contains(host) && attendees.size() > 1;
            var old = result.getOrDefault(host,new Reliability(0,0));
            result.put(host,new Reliability(old.confirmed() + (confirmed ? 1 : 0),old.dates() + 1));
        }
        result.values().removeIf(score -> score.dates() < 3);
        return result;
    }

    private void limitWatches(String me) {
        if (!rate.tryAcquire("garden-watch:"+me,30,3_600_000)) throw ApiException.tooMany("try again later");
    }

    public void tonight(String me, Tonight request) {
        if (!request.enabled()) { watches.clear(me,""); return; }
        if (request.topic() == null || request.area() == null ||
                !request.topic().isEmpty() && !TOPICS.contains(request.topic()) ||
                !request.area().isEmpty() && !AREAS.contains(request.area()))
            throw ApiException.badRequest("invalid availability");
        limitWatches(me);
        watches.save(me,"",request.solo(),request.topic(),request.area(),
                GardenWatches.midnight(System.currentTimeMillis(),request.zone()));
    }

    public void waitlist(String me, String id, boolean enabled, boolean solo) {
        if (!enabled) { watches.clear(me,id); return; }
        limitWatches(me);
        var row = room(id);
        var members = new HashSet<>(ids(row,"members"));
        members.add(me);
        if (!GardenWatches.visible(row,me,profiles(members),System.currentTimeMillis())) throw missing();
        if (GardenWatches.available(row,solo)) throw conflict();
        // A newly full date can be watched again after the first alert.
        activity.deleteOne(and(eq("owner",me),eq("room",id),eq("kind",GardenWatches.KIND)));
        watches.save(me,id,solo,"","",new Date(row.get("garden",Document.class).getLong("end")));
    }

    @Scheduled(fixedDelay = 15000)
    public void opportunities() {
        watches.dispatch(System.currentTimeMillis(),(room,me,armedAt) -> alert(room,me,GardenWatches.KIND,armedAt));
    }

    private static String checked(String value, int limit) {
        if (value == null || value.isBlank() || value.length() > limit) throw ApiException.badRequest("invalid event text");
        return value.strip();
    }

    static List<Long> occurrences(Plan plan, long now) {
        if (plan.interest() == null || !TOPICS.contains(plan.interest()) || plan.capacity() < 2 || plan.capacity() > 12
                || !AREAS.contains(plan.area()) || plan.soloSeats() < 0 || plan.soloSeats() >= plan.capacity()
                || !plan.micOptional() && plan.capacity() > 6
                || plan.duration() < 15 || plan.duration() > 240 || plan.start() <= now || plan.start() > now + 180 * DAY
                || plan.weeks() < 1 || plan.weeks() > 8 || plan.zone() == null || plan.zone().length() > 80)
            throw ApiException.badRequest("invalid event parameters");
        try {
            var local = Instant.ofEpochMilli(plan.start()).atZone(ZoneId.of(plan.zone()));
            var starts = new ArrayList<Long>();
            for (int i = 0; i < plan.weeks(); i++) starts.add(local.plusWeeks(i).toInstant().toEpochMilli());
            return starts;
        } catch (DateTimeException badZone) { throw ApiException.badRequest("invalid time zone"); }
    }

    public String create(String me, Plan plan) {
        return create(me,plan,null);
    }

    public String propose(String me, String id, Plan plan) {
        long now = System.currentTimeMillis();
        Document prior = rooms.find(and(joined(me,id), eq("garden.attended",me),
                gt("garden.end",now-30*DAY))).first();
        if (prior == null || social.eitherBlocked(me,prior.getString("owner_id"))) throw missing();
        if (plan.weeks() != 1 || plan.start() < prior.get("garden",Document.class).getLong("end"))
            throw ApiException.badRequest("choose one date after the previous meeting");
        return create(me,plan,id);
    }

    private String create(String me, Plan plan, String source) {
        restrictions.assertAllowed(me, RestrictionService.RESTRICT_POST);
        String title = checked(plan.title(),100), task = checked(plan.task(),500);
        long now = System.currentTimeMillis();
        var times = occurrences(plan, now);
        if (!rate.tryAcquire("garden-create:" + me, 6, 3_600_000)) throw ApiException.tooMany("try again later");
        String series = new ObjectId().toHexString();
        List<Document> batch = new ArrayList<>();
        for (long start : times) {
            var data = new Document("series", series).append("interest",plan.interest()).append("start", start)
                    .append("end", start + plan.duration() * 60_000L).append("duration",plan.duration())
                    .append("capacity",plan.capacity()).append("micOptional",plan.micOptional())
                    .append("area",plan.area()).append("soloSeats",plan.soloSeats()).append("solo",List.of())
                    .append("remind", List.of(me)).append("attended", List.of());
            if (source != null) data.append("reunionOf",source);
            batch.add(new Document("_id", new ObjectId().toHexString()).append("owner_id",me)
                    .append("members",List.of(me)).append("writers",List.of(me)).append("is_channel",false)
                    .append("name",title).append("description",task).append("garden", data).append("created_at",now/1000));
        }
        try { rooms.insertMany(batch); }
        catch (com.mongodb.MongoException error) {
            rooms.deleteMany(and(eq("garden.series",series),eq("owner_id",me)));
            throw error;
        }
        String id = batch.get(0).getString("_id");
        events.notifyRoom(id, true, null);
        return id;
    }

    private Document room(String id) {
        Document row = rooms.find(and(eq("_id", id),exists("garden"))).first();
        if (row == null) throw missing();
        return row;
    }

    public void join(String me, String id) {
        join(me, id, false);
    }

    public void join(String me, String id, boolean solo) {
        // A concurrent booking can change the roster while seats are still available.
        for (int attempt = 0; attempt < 12; attempt++) {
            if (reserve(me,id,solo)) { watches.clear(me,id); return; }
        }
        throw conflict();
    }

    // Unused reserved seats are part of the total. Count only current members and
    // never expose their individual choices in the event or the public roster.
    static int soloRemaining(Document data, List<String> members, int remaining) {
        int reserved = data.getInteger("soloSeats", 0);
        for (String id : ids(data, "solo")) if (members.contains(id)) reserved--;
        return Math.min(remaining, Math.max(0, reserved));
    }

    private boolean reserve(String me, String id, boolean solo) {
        var room = room(id);
        var members = ids(room,"members");
        var data = room.get("garden", Document.class);
        if (data.getBoolean("cancelled",false) || data.getLong("end") <= System.currentTimeMillis()
                || ids(data,"removed").contains(me)) throw conflict();
        if (members.contains(me)) return true;
        var keys = new HashSet<>(members);
        keys.add(me);
        var batch = profiles(keys);
        if (members.stream().anyMatch(member -> blocked(batch.get(me), batch.get(member)))) throw missing();
        int freeCount = data.getInteger("capacity") - members.size();
        int held = soloRemaining(data, members, freeCount);
        if (freeCount <= 0 || !solo && held == freeCount) throw conflict();
        // Check both arrays, including a leave/rejoin with a different choice.
        Bson free = and(eq("_id",id),eq("members",members),ne("garden.removed",me),
                eq("garden.solo", data.get("solo")),
                gt("garden.end",System.currentTimeMillis()),ne("garden.cancelled",true));
        List<Bson> changes = new ArrayList<>(List.of(addToSet("members",me),addToSet("writers",me),
                addToSet("garden.remind",me)));
        if (solo && held > 0) changes.add(addToSet("garden.solo",me));
        if (rooms.updateOne(free, combine(changes)).getModifiedCount() != 1) return false;
        events.notifyRoom(id, true, null);
        return true;
    }

    public void leave(String me, String id) {
        room(id);
        if (!groups.removeMember(id, me)) throw conflict();
        activity.deleteMany(and(eq("owner",me),in("kind","garden","gardenCancelled"),eq("room",id)));
        events.notifyRoom(id, true, me);
    }

    private static Bson joined(String me, String id) {
        return and(eq("_id",id),exists("garden"),ne("garden.cancelled",true),eq("members",me));
    }

    public void cancel(String me, String id) {
        cancelDate(me, id, null);
    }

    // Only the report service supplies a case ID, after an explicit admin decision.
    // Matching the reported host avoids cancelling an occurrence after a handover.
    void cancelDate(String host, String id, String report) {
        var updates = new ArrayList<Bson>(List.of(set("garden.cancelled",true),unset("garden.remind")));
        if (report != null) updates.add(set("garden.cancelledByReport",report));
        var before = rooms.findOneAndUpdate(and(joined(host,id),eq("owner_id",host),gt("garden.end",System.currentTimeMillis())),
                combine(updates));
        // A previous attempt can have committed the date before updating the case.
        if (before == null && report != null) before = rooms.find(and(eq("_id",id),
                eq("garden.cancelledByReport",report),eq("garden.cancelled",true))).first();
        if (before == null) throw missing();
        watches.cancel(id);
        activity.deleteMany(and(eq("kind","garden"),eq("room",id)));
        for (var user : ids(before,"members")) alert(before, user, "gardenCancelled");
        events.notifyRoom(id,true,null);
    }

    public void attend(String me, String id) {
        long now = System.currentTimeMillis();
        if (rooms.updateOne(and(joined(me,id),lte("garden.start",now+NOTICE),gt("garden.end",now)),
                addToSet("garden.attended",me)).getMatchedCount() == 0) throw conflict();
    }

    public void contact(String me, String id, String peer) {
        if (peer == null || peer.isBlank() || peer.equals(me)) throw missing();
        var together = and(joined(me,id),eq("members",peer),all("garden.attended",me,peer),
                gt("garden.end",System.currentTimeMillis()-30*DAY));
        if (rooms.find(together).projection(include("_id")).first() == null || social.eitherBlocked(me, peer)) throw missing();
        social.addFriend(me,peer);
    }

    public void reminder(String me, String id, boolean enabled) {
        if (rooms.updateOne(and(joined(me,id), gt("garden.start",System.currentTimeMillis())),
                enabled ? addToSet("garden.remind",me) : pull("garden.remind",me)).getMatchedCount() == 0) throw conflict();
        if (!enabled) activity.deleteOne(and(eq("owner",me),eq("kind","garden"),eq("room",id)));
    }

    private void alert(Document room, String user, String kind) {
        alert(room,user,kind,null);
    }

    private void alert(Document room, String user, String kind, Date armedAt) {
        String actor = room.getString("owner_id"), id = room.getString("_id");
        if (!actor.equals(user) && social.eitherBlocked(user, actor)) return;
        var key = new Document("owner",user).append("actor",actor).append("room",id).append("kind",kind);
        var item = new Document(key).append("eventId",new ObjectId().toHexString())
                .append("time",new Date()).append("channel",false).append("seen",false);
        // Refresh a previous notice only on explicit reactivation. A retried delivery
        // or a second watch armed before this notice must leave its read state intact.
        if (armedAt != null && activity.updateOne(and(eq("_id",key),lt("time",armedAt)),
                new Document("$set",item)).getModifiedCount() == 1) {
            events.garden(user);
            return;
        }
        if (activity.updateOne(eq("_id",key), new Document("$setOnInsert",item),
                new UpdateOptions().upsert(true)).getUpsertedId() != null) events.garden(user);
    }

    @Scheduled(fixedDelay = 30000)
    public void reminders() {
        long now = System.currentTimeMillis();
        for (var room : rooms.find(and(lte("garden.start", now+NOTICE),gt("garden.start",now),
                ne("garden.cancelled",true),exists("garden.remind.0")))) {
            for (var id : ids(room.get("garden",Document.class),"remind"))
                if (ids(room,"members").contains(id)) alert(room,id,"garden");
        }
    }
}
