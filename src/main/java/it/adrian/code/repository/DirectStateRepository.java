package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.MongoException;
import com.mongodb.client.model.BulkWriteOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.UpdateOneModel;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import com.mongodb.client.model.WriteModel;
import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.MessageCryptoService;
import it.adrian.code.web.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.mongodb.client.model.Aggregates.*;
import static com.mongodb.client.model.Filters.eq;

/**
 * One document per (owner, peer). Receipts are high-water marks using the
 * same UTC timestamp/string id order as direct history. A late mobile ack
 * cannot move another device's cursor backwards. No message bodies are
 * copied into this collection, so edits and deletions require no fan-out.
 */
@Repository
public class DirectStateRepository {
    private static final String COLLECTION = "direct_chat_state";
    private final MongoCollection<Document> states;
    private final MongoCollection<Document> messages;
    private final MongoCollection<Document> users;
    private final MongoCollection<Document> groups;
    private final MongoCollection<Document> folders;
    private final MessageCryptoService crypto;

    public DirectStateRepository(MongoDatabase db, MessageCryptoService crypto) {
        this.states = db.getCollection(COLLECTION);
        this.messages = db.getCollection(CollectionNames.MESSAGES);
        this.users = db.getCollection(CollectionNames.USERS);
        this.groups = db.getCollection(CollectionNames.GROUPS);
        this.folders = db.getCollection("direct_folders");
        this.crypto = crypto;
    }

    private static Document key(Object owner, Object peer) {
        return new Document("owner", owner).append("peer", peer);
    }

    private static Document cursor(Document row) {
        return row == null ? null : new Document("timestamp", row.getString("timestamp"))
                .append("_id", row.getString("_id"));
    }

    private Set<String> contacts(String user, Set<String> only) {
        Document me = users.find(eq("_id", user)).projection(Projections.include("friends", "enemies")).first();
        if (me == null) return Set.of();
        Set<String> peers = new HashSet<>(me.getList("friends", String.class, List.of()));
        peers.removeAll(me.getList("enemies", String.class, List.of()));
        if (only != null) peers.retainAll(only);
        return peers;
    }

    private Bson visible(String user, Set<String> contacts) {
        return Filters.and(Filters.in("_id", contacts), Filters.ne("enemies", user));
    }

    public boolean isMuted(String recipientId, String senderId) {
        return states.find(Filters.and(eq("_id", key(recipientId, senderId)), eq("muted", true)))
                .projection(Projections.include("_id")).first() != null;
    }

    /** One bounded message window over visible contacts and current group/channel memberships. */
    public List<Document> globalWindow(String user, String before, String beforeId, int limit) {
        Map<String, Document> peers = new LinkedHashMap<>();
        Map<String, Document> rooms = new LinkedHashMap<>();
        users.find(visible(user, contacts(user, null))).projection(Projections.include("username"))
                .forEach(row -> peers.put(row.getString("_id"), row));
        groups.find(eq("members", user)).projection(Projections.include("name", "is_channel"))
                .forEach(row -> rooms.put(row.getString("_id"), row));
        if (peers.isEmpty() && rooms.isEmpty()) return List.of();

        Set<String> endpoints = new HashSet<>(peers.keySet());
        endpoints.add(user);
        var ambiguous = groups.find(Filters.in("_id", endpoints)).projection(Projections.include("_id"))
                .map(row -> row.getString("_id")).into(new ArrayList<>());
        Set<String> legacyRooms = new HashSet<>(rooms.keySet());
        users.find(Filters.in("_id", rooms.keySet())).projection(Projections.include("_id"))
                .forEach(row -> legacyRooms.remove(row.getString("_id")));
        Bson direct = Filters.and(eq("group_id", null),
                Filters.or(Filters.exists("group_id"), Filters.nin("to", ambiguous)),
                Filters.or(Filters.and(eq("from", user), Filters.in("to", peers.keySet())),
                        Filters.and(eq("to", user), Filters.in("from", peers.keySet()))));
        Bson eligible = Filters.or(direct, Filters.in("group_id", rooms.keySet()),
                Filters.and(Filters.exists("group_id", false), Filters.in("to", legacyRooms)));
        Bson query = Filters.and(eligible, MessageRepository.live());
        if (before != null) {
            query = Filters.and(query, Filters.or(Filters.lt("timestamp", before),
                    Filters.and(eq("timestamp", before), Filters.lt("_id", beforeId))));
        }
        List<Document> rows = new ArrayList<>();
        for (Document row : messages.find(query).sort(Sorts.descending("timestamp", "_id"))
                .projection(Projections.include("from", "to", "group_id", "timestamp", "message", "expires_at"))
                .limit(limit)) {
            String to = row.getString("to");
            String room = row.containsKey("group_id") ? row.getString("group_id") : legacyRooms.contains(to) ? to : null;
            String peer = user.equals(to) ? row.getString("from") : to;
            if (room != null) {
                row.put("group_id", room);
                row.put("title", rooms.get(room).getString("name"));
                row.put("channel", rooms.get(room).getBoolean("is_channel", false));
            } else {
                row.put("peerId", peer);
                row.put("title", peers.get(peer).getString("username"));
            }
            row.put("message", crypto.decrypt(row.getString("message")));
            rows.add(row);
        }
        return rows;
    }

    public record Folder(String id, String name, List<String> peers) {}
    public record FolderList(long revision, List<Folder> folders) {}

    public FolderList folders(String owner) {
        Document row = folders.find(eq("_id", owner)).first();
        if (row == null) return new FolderList(0, List.of());
        return new FolderList(row.getLong("revision"), row.getList("folders", Document.class).stream()
                .map(d -> new Folder(d.getString("id"), d.getString("name"), d.getList("peers", String.class))).toList());
    }

    /** A stale tab cannot overwrite a newer set of folder assignments. */
    public FolderList saveFolders(String owner, FolderList list) {
        if (list == null || list.folders() == null || list.folders().size() > 20 || list.revision() < 0) {
            throw ApiException.badRequest("invalid folders");
        }
        Set<String> ids = new HashSet<>();
        Set<String> friends = contacts(owner, null);
        List<Document> rows = new ArrayList<>();
        for (Folder item : list.folders()) {
            if (item == null || item.id() == null || !item.id().matches("[A-Za-z0-9_-]{1,64}") || !ids.add(item.id())
                    || item.name() == null || item.name().isBlank() || item.name().length() > 40
                    || item.peers() == null || item.peers().size() > 1000) {
                throw ApiException.badRequest("invalid folder");
            }
            rows.add(new Document("id", item.id()).append("name", item.name().strip())
                    .append("peers", item.peers().stream().filter(p -> p != null && friends.contains(p)).distinct().toList()));
        }
        try {
            var result = folders.updateOne(Filters.and(eq("_id", owner), eq("revision", list.revision())),
                    Updates.combine(Updates.set("folders", rows), Updates.inc("revision", 1L)),
                    new UpdateOptions().upsert(list.revision() == 0));
            if (result.getMatchedCount() == 1 || result.getUpsertedId() != null) return folders(owner);
        } catch (MongoException conflict) {
            if (conflict.getCode() != 11000) throw conflict;
        }
        throw new ApiException(HttpStatus.CONFLICT, "folders changed on another device");
    }

    public boolean preferences(String user, String peer, Boolean pinned, Boolean archived, Boolean muted) {
        var peers = contacts(user, Set.of(peer));
        if (peers.isEmpty() || users.find(visible(user, peers)).projection(Projections.include("_id")).first() == null) {
            return false;
        }
        List<Bson> changes = new ArrayList<>();
        if (pinned != null) changes.add(Updates.set("pinned", pinned));
        if (archived != null) changes.add(Updates.set("archived", archived));
        if (muted != null) changes.add(Updates.set("muted", muted));
        if (changes.isEmpty()) return false;
        states.updateOne(eq("_id", key(user, peer)), Updates.combine(changes), new UpdateOptions().upsert(true));
        return true;
    }

    /**
     * Resolve timestamps from actual incoming messages in one indexed read.
     * Ignore stale/deleted messages, other users' ids and ambiguous legacy groups.
     * One bulk write advances all affected cursors atomically per conversation.
     */
    public Set<String> acknowledge(String user, Map<String, String> batch, boolean read) {
        return acknowledge(user, batch, read, false);
    }

    /** Hidden reads update only the private cursor, never a peer-visible watermark. */
    public Set<String> acknowledge(String user, Map<String, String> batch, boolean read, boolean hidden) {
        Set<String> peers = contacts(user, batch.keySet());
        if (peers.isEmpty()) return Set.of();
        Set<String> allowed = users.find(visible(user, peers)).projection(Projections.include("_id"))
                .map(row -> row.getString("_id")).into(new HashSet<>());
        if (allowed.isEmpty()) return Set.of();
        Bson query = Filters.and(Filters.in("_id", batch.values()), Filters.in("from", allowed),
                eq("to", user), eq("group_id", null), MessageRepository.live());
        if (groups.find(eq("_id", user)).projection(Projections.include("_id")).first() != null) {
            query = Filters.and(query, Filters.exists("group_id"));
        }

        List<WriteModel<Document>> writes = new ArrayList<>();
        Set<String> affected = new HashSet<>();
        for (Document row : messages.find(query).projection(Projections.include("from", "timestamp"))) {
            String peer = row.getString("from");
            if (!row.getString("_id").equals(batch.get(peer)) || row.getString("timestamp") == null) continue;
            Document position = cursor(row);
            Bson update = Updates.max("delivered", position);
            if (read) {
                update = Updates.combine(update, Updates.max("read", position), Updates.set("splitRead", true));
                if (!hidden) update = Updates.combine(update, Updates.max("sharedRead", position));
            }
            writes.add(new UpdateOneModel<Document>(eq("_id", key(user, peer)), update, new UpdateOptions().upsert(true)));
            affected.add(peer);
        }
        if (writes.isEmpty()) return Set.of();
        var result = states.bulkWrite(writes, new BulkWriteOptions().ordered(false));
        return result.getModifiedCount() > 0 || !result.getUpserts().isEmpty() ? affected : Set.of();
    }

    /**
     * The number of network round trips is independent of the contact count.
     * Each indexed lookup reads only a conversation head or counts the unread
     * suffix. Exclude ambiguous legacy rows before sorting or counting.
     */
    public Map<String, Document> inbox(String user, String onlyPeer) {
        Set<String> peers = contacts(user, onlyPeer == null ? null : Set.of(onlyPeer));
        if (peers.isEmpty()) return Map.of();
        Set<String> endpoints = new HashSet<>(peers);
        endpoints.add(user);
        List<String> ambiguous = groups.find(Filters.in("_id", endpoints)).projection(Projections.include("_id"))
                .map(row -> row.getString("_id")).into(new ArrayList<>());

        Document owner = new Document("$literal", user);
        List<Bson> pipeline = List.of(
                match(visible(user, peers)),
                project(new Document("_id", 1).append("localKey", key(owner, "$_id"))
                        .append("remoteKey", key("$_id", owner))
                        .append("mutual", new Document("$in", List.of(owner, new Document("$ifNull", List.of("$friends", List.of())))))
                        .append("privacy.read_receipts", 1).append("privacy.allow_read_receipts", 1)
                        .append("privacy.deny_read_receipts", 1)),
                lookup(COLLECTION, "localKey", "_id", "localState"),
                lookup(COLLECTION, "remoteKey", "_id", "remoteState"),
                project(new Document("_id", 1).append("mine", new Document("$first", "$localState"))
                        .append("theirs", new Document("$first", "$remoteState")).append("mutual", 1).append("privacy", 1)),
                messagesFor(user, ambiguous, true, false),
                messagesFor(user, ambiguous, false, false),
                messagesFor(user, ambiguous, true, true));
        Map<String, Document> results = new LinkedHashMap<>();
        for (Document row : users.aggregate(pipeline)) {
            Document mine = row.get("mine", new Document());
            Document theirs = row.get("theirs", new Document());
            boolean showRead = it.adrian.code.util.PrivacyRules.allows(row.get("privacy", new Document()),
                    "read_receipts", user, row.getBoolean("mutual", false));
            Object receipt = theirs.get(theirs.getBoolean("splitRead", false) ? "sharedRead" : "read");
            Document received = first(row, "received");
            Document sent = first(row, "sent");
            Document unread = first(row, "unread");
            results.put(row.getString("_id"), new Document("unread", unread == null ? 0 : unread.get("total"))
                    .append("pinned", mine.getBoolean("pinned", false))
                    .append("archived", mine.getBoolean("archived", false))
                    .append("muted", mine.getBoolean("muted", false))
                    .append("delivered", theirs.get("delivered"))
                    .append("read", showRead ? receipt : null)
                    .append("myDelivered", mine.get("delivered"))
                    .append("myRead", mine.get("read"))
                    .append("incoming", cursor(received))
                    .append("last", preview(received, sent)));
        }
        return results;
    }

    private static Document messagesFor(String user, List<String> ambiguous, boolean incoming, boolean count) {
        Document variables = new Document("peer", "$_id");
        List<Document> conditions = new ArrayList<>();
        conditions.add(new Document("$eq", List.of(incoming ? "$from" : "$to", "$$peer")));
        Document filter = new Document(incoming ? "to" : "from", user).append("group_id", null);
        conditions.add(new Document("$or", List.of(
                new Document("$eq", List.of(new Document("$type", "$expires_at"), "missing")),
                new Document("$gt", List.of("$expires_at", "$$NOW")))));
        if (!ambiguous.isEmpty()) {
            filter.append("$or", List.of(new Document("group_id", new Document("$exists", true)),
                    new Document("to", new Document("$nin", ambiguous))));
        }
        List<Document> pipeline = new ArrayList<>();
        pipeline.add(new Document("$match", filter.append("$expr", new Document("$and", conditions))));
        if (count) {
            variables.append("when", new Document("$ifNull", List.of("$mine.read.timestamp", "")))
                    .append("after", new Document("$ifNull", List.of("$mine.read._id", "")));
            conditions.add(new Document("$gte", List.of("$timestamp", "$$when")));
            conditions.add(new Document("$or", List.of(new Document("$gt", List.of("$timestamp", "$$when")),
                    new Document("$gt", List.of("$_id", "$$after")))));
            pipeline.add(new Document("$count", "total"));
        } else {
            pipeline.add(new Document("$sort", new Document("timestamp", -1).append("_id", -1)));
            pipeline.add(new Document("$limit", 1));
            pipeline.add(new Document("$project", new Document("_id", 1).append("from", 1)
                    .append("to", 1).append("message", 1).append("timestamp", 1).append("expires_at", 1)));
        }
        String field = count ? "unread" : incoming ? "received" : "sent";
        return new Document("$lookup", new Document("from", CollectionNames.MESSAGES)
                .append("let", variables).append("pipeline", pipeline).append("as", field));
    }

    private static Document first(Document row, String name) {
        List<Document> values = row.getList(name, Document.class);
        return values.isEmpty() ? null : values.get(0);
    }

    private Document preview(Document incoming, Document outgoing) {
        Document head = incoming;
        if (incoming == null || (outgoing != null && newer(outgoing, incoming))) head = outgoing;
        if (head == null) return null;
        String text = crypto.decrypt(head.getString("message"));
        // A recipient needs the entire envelope to construct the preview on its own device.
        if (text != null && !ChatEnvelopeService.encrypted(text) && text.codePointCount(0, text.length()) > 120) {
            text = text.substring(0, text.offsetByCodePoints(0, 120)) + "…";
        }
        head.put("message", text);
        return head;
    }

    private static boolean newer(Document a, Document b) {
        int time = a.getString("timestamp").compareTo(b.getString("timestamp"));
        return time > 0 || time == 0 && a.getString("_id").compareTo(b.getString("_id")) > 0;
    }
}
