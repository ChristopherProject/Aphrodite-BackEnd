package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.*;
import static it.adrian.code.service.GardenService.blocked;
import static it.adrian.code.service.GardenService.ids;

/**
 * Membership, moderation and the small project board share one permanent group
 * document, including on standalone MongoDB. Tasks are metadata, never copied
 * from the encrypted conversation.
 */
@Service
public class GardenClubs {
    private static final int CAPACITY = 24;
    private static final int TASKS = 12;
    private final MongoCollection<Document> rooms, users;
    private final GroupRepository groups;
    private final RestrictionService restrictions;
    private final RateLimiter rate;
    private final RealtimeNotifier events;

    public GardenClubs(MongoDatabase db, GroupRepository groups, RestrictionService restrictions,
                       RateLimiter rate, RealtimeNotifier events) {
        this.rooms = db.getCollection(GROUPS);
        this.users = db.getCollection(USERS);
        this.groups = groups;
        this.restrictions = restrictions;
        this.rate = rate;
        this.events = events;
        rooms.createIndex(Indexes.ascending("club.open", "_id"), new IndexOptions().partialFilterExpression(exists("club")));
    }

    public record Proposal(String name, String topic, String description) {}
    public record Plan(String title, List<String> tasks) {}
    public record Task(String id, String text, String state) {}
    public record Project(String id, String title, List<Task> tasks) {}
    public record Club(String id, String name, String topic, String description, String ownerId, String owner,
                       int members, int capacity, boolean joined, boolean writable, boolean open, Project project) {}

    private static String key() { return new ObjectId().toHexString(); }
    private static String text(String input, int max) {
        if (input == null || input.isBlank() || input.length() > max)
            throw ApiException.badRequest("invalid club text");
        return input.strip();
    }
    private static ApiException missing() { return ApiException.notFound("club unavailable"); }
    private static ApiException changed() { return new ApiException(HttpStatus.CONFLICT, "club changed"); }
    private void posting(String me) {
        restrictions.assertAllowed(me, RestrictionService.RESTRICT_POST);
        if (!rate.tryAcquire("club-edit:" + me, 60, 60_000)) throw ApiException.tooMany("try again later");
    }

    private Map<String, Document> profiles(Set<String> keys) {
        var result = new HashMap<String, Document>();
        for (var user : users.find(and(in("_id", keys), ne("banned", true), exists("deleting", false)))
                .projection(include("username", "enemies"))) result.put(user.getString("_id"), user);
        return result;
    }

    private boolean visible(Document group, String me, Map<String, Document> people) {
        var self = people.get(me);
        if (blocked(self, people.get(group.getString("owner_id")))) return false;
        if (groups.isMember(group, me)) return true;
        var club = group.get("club", Document.class);
        return club.getBoolean("open") && !ids(club, "removed").contains(me)
                && ids(group, "members").stream().noneMatch(id -> blocked(self, people.get(id)));
    }

    // Public previews never contain project names, tasks or the roster.
    public List<Club> list(String me) {
        var rows = new ArrayList<Document>();
        rooms.find(and(eq("members", me), exists("club"))).sort(Indexes.descending("_id")).into(rows);
        rooms.find(and(exists("club"), eq("club.open", true), ne("members", me), ne("club.removed", me)))
                .projection(include("club.topic", "club.open", "owner_id", "name", "description", "members"))
                .sort(Indexes.descending("_id")).limit(150).into(rows);
        var keys = new HashSet<String>();
        keys.add(me);
        for (var group : rows) keys.addAll(ids(group, "members"));
        var people = profiles(keys);
        return rows.stream().filter(group -> visible(group, me, people)).map(group -> {
            String owner = group.getString("owner_id");
            var club = group.get("club", Document.class);
            boolean joined = groups.isMember(group, me);
            return new Club(group.getString("_id"), group.getString("name"), club.getString("topic"),
                    group.getString("description"), owner, people.get(owner).getString("username"),
                    ids(group, "members").size(), CAPACITY, joined, groups.canWrite(group, me),
                    club.getBoolean("open"), joined ? project(club, me) : null);
        }).toList();
    }

    private static Project project(Document club, String me) {
        Document project = club.get("project", Document.class);
        if (project == null) return null;
        var assignments = new HashMap<String, String>();
        for (var row : club.getList("assignments", Document.class, List.of()))
            assignments.put(row.getString("task"), row.getString("member"));
        var tasks = new ArrayList<Task>();
        for (var row : project.getList("items", Document.class)) {
            String id = row.getString("id");
            String state = ids(club, "finished").contains(id) ? "done" : !assignments.containsKey(id)
                    ? "free" : me.equals(assignments.get(id)) ? "mine" : "busy";
            tasks.add(new Task(id, row.getString("text"), state));
        }
        return new Project(project.getString("id"), project.getString("title"), tasks);
    }

    public String create(String me, Proposal proposal) {
        String title = text(proposal.name(), 80), about = text(proposal.description(), 240);
        String topic = GardenService.topics(List.of(text(proposal.topic(), 20))).get(0);
        posting(me);
        if (!rate.tryAcquire("club-create:" + me, 4, 3_600_000)) throw ApiException.tooMany("try again later");
        String id = key();
        Document club = new Document("topic", topic).append("open", true).append("assignments", List.of());
        rooms.insertOne(new Document("_id", id).append("owner_id", me).append("members", List.of(me))
                .append("writers", List.of(me)).append("is_channel", false).append("name", title)
                .append("description", about).append("club", club).append("created_at", System.currentTimeMillis()/1000));
        events.notifyRoom(id, true, null);
        return id;
    }

    public void join(String me, String id) {
        if (!rate.tryAcquire("club-join:" + me, 30, 60_000)) throw ApiException.tooMany("try again later");
        var room = groups.findById(id).filter(doc -> doc.containsKey("club")).orElseThrow(GardenClubs::missing);
        var members = ids(room, "members");
        if (members.contains(me)) return;
        var keys = new HashSet<>(members);
        keys.add(me);
        if (!visible(room, me, profiles(keys))) throw missing();
        if (members.size() >= CAPACITY) throw changed();
        update(and(eq("_id", id), eq("members", members), eq("club.open", true), ne("club.removed", me)),
                combine(addToSet("members", me), addToSet("writers", me)));
        events.notifyRoom(id, true, null);
    }

    private void update(Bson condition, Bson changes) {
        if (rooms.updateOne(condition, changes).getMatchedCount() != 1) throw changed();
    }

    private static Bson owned(String me, String id) {
        return and(eq("_id", id), exists("club"), eq("owner_id", me), eq("members", me));
    }

    public void admission(String me, String id, boolean open) {
        if (open) posting(me);
        update(owned(me, id), set("club.open", open));
    }

    private static Document task(String title) {
        return new Document("id", key()).append("text", text(title, 120));
    }

    public void start(String me, String id, Plan plan) {
        if (plan.tasks() == null || plan.tasks().isEmpty() || plan.tasks().size() > TASKS)
            throw ApiException.badRequest("invalid task count");
        var project = new Document("id", key()).append("title", text(plan.title(), 100))
                .append("items", plan.tasks().stream().map(GardenClubs::task).toList());
        posting(me);
        update(and(owned(me, id), exists("club.project", false)), set("club.project", project));
    }

    public void add(String me, String id, String project, String title) {
        posting(me);
        update(and(owned(me, id), eq("club.project.id", project), exists("club.project.items." + (TASKS - 1), false)),
                push("club.project.items", task(title)));
    }

    public void clear(String me, String id, String project) {
        update(and(owned(me, id), eq("club.project.id", project)),
                combine(unset("club.project"), set("club.assignments", List.of()), unset("club.finished")));
    }

    // Match the exact task and its current state in the write itself. A stale page
    // cannot claim a second time or finish a task after leaving the room.
    public void change(String me, String id, String task, String action) {
        var eligible = and(eq("_id", id), eq("members", me), eq("club.project.items.id", task));
        var pending = and(eligible, ne("club.finished", task));
        var mine = new Document("task", task).append("member", me);
        switch (action) {
            case "claim", "complete" -> {
                posting(me);
                restrictions.assertAllowed(me, RestrictionService.RESTRICT_MESSAGE);
                var room = groups.findById(id).filter(doc -> doc.containsKey("club") && groups.isMember(doc, me))
                        .orElseThrow(GardenClubs::missing);
                String owner = room.getString("owner_id");
                if (!visible(room, me, profiles(new HashSet<>(List.of(me, owner))))) throw missing();
                var writable = and(pending, eq("writers", me), eq("owner_id", owner));
                if (action.equals("claim"))
                    update(and(writable, ne("club.assignments.task", task)), push("club.assignments", mine));
                else
                    update(and(writable, elemMatch("club.assignments", mine)),
                            combine(pull("club.assignments", mine), addToSet("club.finished", task)));
            }
            case "release" -> update(and(pending, elemMatch("club.assignments", mine)), pull("club.assignments", mine));
            case "reopen" -> update(and(eligible, eq("owner_id", me), eq("club.finished", task)), pull("club.finished", task));
            default -> throw ApiException.badRequest("invalid task action");
        }
    }

    static void exportMine(Document row, String id) {
        var club = row.get("club", Document.class);
        club.put("assignments", club.getList("assignments", Document.class, List.of()).stream()
                .filter(item -> id.equals(item.getString("member"))).toList());
    }

    static void erase(MongoDatabase db, String id) {
        db.getCollection(GROUPS).updateMany(or(eq("club.removed", id), eq("club.assignments.member", id)),
                combine(pull("club.removed", id), pull("club.assignments", new Document("member", id))));
    }
}
