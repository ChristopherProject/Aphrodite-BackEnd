package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.gridfs.GridFSBuckets;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.ReplaceOptions;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.set;
import static it.adrian.code.repository.CollectionNames.*;

@Service
public class PersonalService {
    private final MongoDatabase database;
    private final MongoCollection<Document> marks, activity, rooms;
    private final MessageRepository messages;
    private final UserRepository users;
    private final RealtimeNotifier events;
    private final DirectStateRepository preferences;
    private final MessageCryptoService crypto;
    public record Ring(String recipient, String caller) {}
    public record Alert(String id, String kind, String user, String name, String room,
                        String message, boolean channel, long time, boolean seen) {}
    public record Item(String id, String peer, String name, String text, String timestamp, String from) {}

    public PersonalService(MongoDatabase db, MessageRepository messages, UserRepository users,
            RealtimeNotifier events, DirectStateRepository preferences, MessageCryptoService crypto) {
        this.database = db;
        this.messages = messages;
        this.users = users;
        this.events = events;
        this.crypto = crypto;
        this.preferences = preferences;
        rooms = db.getCollection(GROUPS);
        marks = db.getCollection("personal_marks");
        activity = db.getCollection("activity");
        marks.createIndex(new Document("owner", 1).append("sort", -1));
        activity.createIndex(new Document("owner", 1).append("eventId", -1));
        activity.createIndex(new Document("time", 1), new IndexOptions().expireAfter(30L, TimeUnit.DAYS));
    }

    /** Erase references as well as private media unrelated to the public object store. */
    public static void eraseUser(MongoDatabase db, String owner) {
        db.getCollection("personal_marks").deleteMany(or(eq("owner", owner), eq("peer", owner)));
        db.getCollection("activity").deleteMany(or(eq("owner", owner), eq("actor", owner)));
        var views = db.getCollection("story_views");
        views.deleteMany(eq("viewer", owner));
        for (var row : db.getCollection(STORIES).find(eq("user_id", owner)).projection(new Document("_id",1)))
            views.deleteMany(eq("story", row.getString("_id")));
        var files = GridFSBuckets.create(db, "private_story");
        for (var file : files.find(eq("metadata.owner", owner))) files.delete(file.getObjectId());
    }

    private static String next() { return new ObjectId().toHexString(); }

    private boolean allowed(String me, String peer) {
        return users.messageRelationship(me, peer).filter(pair -> !pair.blocked() && pair.mutual()).isPresent();
    }

    public void note(String owner, String text) {
        if (text.isBlank() || text.length() > 4096) throw ApiException.badRequest("invalid note");
        String body = crypto.encrypt(text);
        if (text.equals(body)) throw ApiException.internal("could not save note");
        String id = "note-" + next();
        marks.insertOne(new Document("_id", new Document("owner", owner).append("message", id))
                .append("owner", owner).append("message", id).append("note", body)
                .append("sort", next()).append("timestamp", it.adrian.code.util.TimeUtil.nowFormatted()));
        events.activity(owner);
    }

    public void save(String owner, String id, boolean enabled) {
        var key = new Document("owner", owner).append("message", id);
        if (!enabled) marks.deleteOne(eq("_id", key));
        else {
            var row = source(owner, id);
            String peer = other(owner, row);
            marks.replaceOne(eq("_id", key), new Document("_id", key).append("owner", owner)
                    .append("message", id).append("peer", peer).append("sort", next()), new ReplaceOptions().upsert(true));
        }
        events.activity(owner);
    }

    private static String other(String owner, Document row) {
        return owner.equals(row.getString("from")) ? row.getString("to") : row.getString("from");
    }

    private Document source(String owner, String id) {
        return messages.findDirectForParticipant(id, owner)
                .filter(row -> row.get("expires_at") == null && allowed(owner, other(owner, row)))
                .orElseThrow(() -> ApiException.notFound("message unavailable"));
    }

    // One shared pin per direct conversation. Store a reference, never a copy of the message.
    private static Document pair(String owner, String peer) {
        return new Document("pair", owner.compareTo(peer) < 0 ? List.of(owner, peer) : List.of(peer, owner));
    }

    public void pin(String me, String id, boolean enabled) {
        var row = source(me, id);
        String peer = other(me, row);
        Document key = pair(me, peer);
        if (!enabled) marks.deleteOne(and(eq("_id", key), eq("message", id)));
        else marks.replaceOne(eq("_id", key), new Document("_id", key).append("owner", me).append("peer", peer)
                .append("pin", true).append("message", id), new ReplaceOptions().upsert(true));
        events.activity(me);
        events.activity(peer);
    }

    public List<Item> pinned(String owner, String peer) {
        var ref = marks.find(eq("_id", pair(owner, peer))).first();
        return ref == null ? List.of() : resolve(owner, List.of(ref));
    }

    public record Saved(List<Item> items, String next) {}

    public Saved saved(String me, String before) {
        var query = and(eq("owner", me), ne("pin", true));
        if (before != null) query = and(query, lt("sort", before));
        var page = marks.find(query).sort(new Document("sort", -1)).limit(41).into(new ArrayList<>());
        boolean more = page.size() > 40;
        if (more) page.remove(40);
        return new Saved(resolve(me, page), more ? page.get(39).getString("sort") : null);
    }

    private List<Item> resolve(String me, List<Document> refs) {
        var ids = refs.stream().map(row -> row.getString("message")).toList();
        var visible = messages.savedMessages(me, ids).stream().collect(Collectors.toMap(row -> row.getString("_id"), Function.identity()));
        var names = names(visible.values().stream().map(row -> other(me, row)).collect(Collectors.toSet()));
        var result = new ArrayList<Item>();
        var permissions = new HashMap<String, Boolean>();
        for (var ref : refs) {
            String id = ref.getString("message");
            if (ref.containsKey("note")) {
                result.add(new Item(id, null, null, crypto.decrypt(ref.getString("note")), ref.getString("timestamp"), me));
            } else {
                var message = visible.get(id);
                if (message == null) continue;
                String peer = other(me, message);
                if (!permissions.computeIfAbsent(peer, p -> allowed(me, p))) continue;
                result.add(new Item(id, peer, names.get(peer), message.getString("message"),
                        message.getString("timestamp"), message.getString("from")));
            }
        }
        return result;
    }

    private Map<String,String> names(Set<String> ids) {
        var names = new HashMap<String,String>();
        for (var p : users.findAuthorProfiles(ids)) names.put(p.getString("_id"), p.getString("username"));
        return names;
    }

    @EventListener public void direct(WebPushService.DirectMessage event) {
        if (!preferences.isMuted(event.recipientId(), event.senderId()))
            add(event.recipientId(), event.senderId(), "message", null, null, false);
    }
    @EventListener public void contact(WebPushService.ContactRequest event) {
        add(event.recipientId(), event.senderId(), "contact", null, null, false);
    }
    @EventListener public void ring(Ring event) {
        add(event.recipient(), event.caller(), "ring", null, null, false);
    }
    @EventListener public void mention(RoomMention event) {
        add(event.recipient(), event.sender(), "mention", event.roomId(), event.messageId(), event.channel());
    }

    private void add(String user, String actor, String kind, String room, String msg, boolean channel) {
        if (user.equals(actor)) return;
        // Coalesce bursts per actor, room and event kind. No previews or attachments are written.
        var key = new Document("owner", user).append("actor", actor).append("room", room).append("kind", kind);
        var item = new Document(key).append("_id", key).append("eventId", next()).append("message", msg)
                .append("time", new Date()).append("channel", channel).append("seen", false);
        activity.replaceOne(eq("_id", key), item, new ReplaceOptions().upsert(true));
        events.activity(user);
    }

    public List<Alert> alerts(String owner) {
        var rows = activity.find(eq("owner", owner)).sort(new Document("eventId", -1)).limit(100).into(new ArrayList<>());
        var names = names(rows.stream().map(row -> row.getString("actor")).collect(Collectors.toSet()));
        var result = new ArrayList<Alert>();
        var available = GardenWatches.visibleAlerts(database,owner,rows);
        for (var row : rows) {
            String actor = row.getString("actor"), room = row.getString("room");
            if (!names.containsKey(actor)) continue;
            if (GardenWatches.KIND.equals(row.getString("kind"))) {
                if (!available.contains(room)) continue;
            } else if (room != null && rooms.countDocuments(and(eq("_id", room), eq("members", owner))) == 0) continue;
            result.add(new Alert(row.getString("eventId"), row.getString("kind"), actor, names.get(actor),
                    room, row.getString("message"), row.getBoolean("channel"), row.getDate("time").getTime(), row.getBoolean("seen")));
        }
        return result;
    }

    public void seen(String owner, List<String> ids) {
        if (ids.size() > 100) throw ApiException.badRequest("too many events");
        activity.updateMany(and(eq("owner", owner), in("eventId", ids)), set("seen", true));
        events.activity(owner);
    }
}
