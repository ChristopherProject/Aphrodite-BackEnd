package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.gridfs.GridFSBuckets;
import com.mongodb.client.gridfs.model.GridFSUploadOptions;
import com.mongodb.client.model.Projections;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.util.MediaMagicValidator;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.*;

/** Room-scoped actions. Attachment bytes never travel in history or through public media URLs. */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoomContentService {
    private static final Set<String> REACTIONS = Set.of("👍", "❤️", "😂", "😮", "😢", "🎉");
    private static final Pattern MENTION = Pattern.compile("(?<![\\p{L}\\p{N}_@])@([\\p{L}\\p{N}_-]{1,64})(?![\\p{L}\\p{N}_-])");
    private static final String BUCKET = "room_media";
    private final MongoDatabase db;
    private final GroupRepository groups;
    private final UserRepository users;
    private final RestrictionService restrictions;
    private final MessageCryptoService crypto;
    private final RealtimeNotifier events;
    private final ApplicationEventPublisher publisher;

    private MongoCollection<Document> messages() { return db.getCollection(MESSAGES); }

    private void access(String actor, String room, boolean write) {
        GroupRepository.Access access = groups.access(room, actor)
                .orElseThrow(() -> ApiException.forbidden("not a room member"));
        if (write && !access.canWrite()) throw ApiException.forbidden("read only");
        if (write) restrictions.assertAllowed(actor, RestrictionService.RESTRICT_MESSAGE);
    }

    private Bson scoped(String room) {
        if (users.existsById(room)) return eq("group_id", room);
        return or(eq("group_id", room), and(exists("group_id", false), eq("to", room)));
    }

    private Document message(String room, String id) {
        Document row = messages().find(and(eq("_id", id), scoped(room))).first();
        if (row == null) throw ApiException.notFound("room message not found");
        return row;
    }

    private String pack(String plain) {
        if (ChatEnvelopeService.encrypted(plain)) return plain;
        String stored = crypto.encrypt(plain);
        if (plain.equals(stored)) throw ApiException.internal("could not save room text");
        return stored;
    }

    private String text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) throw ApiException.badRequest("invalid text");
        return value.strip();
    }

    private String checkedBody(String value, int legacyLimit) {
        if (!ChatEnvelopeService.encrypted(value)) return text(value, legacyLimit);
        if (value.length() > ChatEnvelopeService.MAX_LENGTH) throw ApiException.badRequest("invalid envelope size");
        return value;
    }

    private String insert(String actor, String room, String value, Document extras) {
        String id = new ObjectId().toHexString();
        messages().insertOne(extras.append("_id", id).append("group_id", room).append("to", room).append("from", actor)
                .append("timestamp", TimeUtil.nowFormatted()).append("message", pack(value)));
        events.notifyRoom(room, false, null);
        return id;
    }

    public String send(String actor, String room, String body, String replyTo) {
        return send(actor, room, body, replyTo, null);
    }

    public String send(String actor, String room, String body, String replyTo, List<String> mentioned) {
        access(actor, room, true);
        String content = checkedBody(body, ChatService.MAX_MESSAGE_LENGTH);
        Document extras = new Document();
        if (replyTo != null) {
            Document source = message(room, replyTo);
            // Keep the original audience and bytes. Never copy a readable historical
            // excerpt into a new encrypted group message.
            String preview = ChatEnvelopeService.encrypted(content)
                    && !ChatEnvelopeService.encrypted(source.getString("message")) ? "…" : preview(source);
            extras.append("reply_to", new Document("id", replyTo).append("from", source.getString("from"))
                    .append("message", pack(preview)));
        }
        String id = insert(actor, room, content, extras);
        mentions(actor, room, id, content, "", mentioned);
        return id;
    }

    private String preview(Document row) {
        if (ChatEnvelopeService.encrypted(row.getString("message"))) return row.getString("message");
        String value = crypto.decrypt(row.getString("message"));
        if (value == null || value.isBlank()) return "…";
        return value.length() <= 180 ? value : value.substring(0, 180) + "…";
    }

    private Set<String> handles(String value) {
        Set<String> handles = new LinkedHashSet<>();
        if (value != null) {
            var match = MENTION.matcher(value);
            while (handles.size() < 20 && match.find()) handles.add(match.group(1));
        }
        return handles;
    }

    private void mentions(String actor, String room, String id, String value, String before, List<String> mentioned) {
        boolean encrypted = ChatEnvelopeService.encrypted(value);
        Set<String> targets = new LinkedHashSet<>();
        if (encrypted) {
            // No text scan for group envelopes. IDs are transient routing hints.
            if (mentioned == null) return;
            for (String user : mentioned) {
                if (user != null && !user.isBlank() && user.length() <= 64) targets.add(user);
                if (targets.size() == 20) break;
            }
        } else {
            targets.addAll(handles(value));
            targets.removeAll(handles(before));
        }
        if (targets.isEmpty()) return;
        try {
            Document group = groups.findById(room).orElseThrow();
            Set<String> members = new HashSet<>(group.getList("members", String.class));
            if (encrypted) targets.retainAll(members);
            if (targets.isEmpty()) return;
            Bson available = and(in(encrypted ? "_id" : "username", targets), ne("enemies", actor), ne("banned", true),
                    nin("_id", users.getBlocked(actor)), exists("deleting", false));
            for (Document user : db.getCollection(USERS).find(available).projection(Projections.include("_id"))) {
                String peer = user.getString("_id");
                if (!peer.equals(actor) && members.contains(peer)) {
                    publisher.publishEvent(new RoomMention(peer, actor, room, id, Boolean.TRUE.equals(group.getBoolean("is_channel"))));
                }
            }
        } catch (RuntimeException unavailable) {
            // The message is already durable. A retry of the send could duplicate it.
            log.warn("Mention delivery unavailable for a stored room message");
        }
    }

    public void edit(String actor, String room, String id, String body) {
        edit(actor, room, id, body, null);
    }

    public void edit(String actor, String room, String id, String body, List<String> mentioned) {
        access(actor, room, true);
        String value = checkedBody(body, ChatService.MAX_MESSAGE_LENGTH);
        Document before = message(room, id);
        Bson target = and(eq("_id", id), scoped(room), eq("from", actor),
                exists("room_file", false), exists("room_choices", false), eq("message", before.getString("message")));
        update(room, target, combine(set("message", pack(value)), set("edited_at", TimeUtil.nowFormatted())));
        String previous = ChatEnvelopeService.encrypted(value) ? "" : crypto.decrypt(before.getString("message"));
        mentions(actor, room, id, value, previous, mentioned);
    }

    private void update(String room, Bson target, Bson changes) {
        if (messages().updateOne(target, combine(changes, inc("revision", 1L))).getMatchedCount() == 0) {
            throw ApiException.forbidden("room action unavailable");
        }
        events.notifyRoom(room, false, null);
    }

    public void react(String actor, String room, String id, String emoji) {
        access(actor, room, false);
        restrictions.assertAllowed(actor, RestrictionService.RESTRICT_MESSAGE);
        if (emoji == null || !emoji.isEmpty() && !REACTIONS.contains(emoji)) throw ApiException.badRequest("unsupported reaction");
        String path = "reactions." + actor;
        update(room, and(eq("_id", id), scoped(room)), emoji.isEmpty() ? unset(path) : set(path, emoji));
    }

    public String poll(String actor, String room, String question, List<String> options) {
        access(actor, room, true);
        if (options == null || options.size() < 2 || options.size() > 8) throw ApiException.badRequest("choose 2 to 8 options");
        if (ChatEnvelopeService.encrypted(question)) {
            // The clients keep labels inside the envelope. Only ordinal slots are needed for counting.
            for (int i = 0; i < options.size(); i++) {
                if (!Integer.toString(i).equals(options.get(i))) throw ApiException.badRequest("expected option indices");
            }
        }
        var choices = options.stream().map(item -> text(item, 100)).toList();
        if (new HashSet<>(choices).size() != choices.size()) throw ApiException.badRequest("duplicate option");
        String value = checkedBody(question, 250);
        String id = insert(actor, room, value, new Document("room_choices", choices.stream().map(this::pack).toList()));
        mentions(actor, room, id, value, "", null);
        return id;
    }

    public void vote(String actor, String room, String id, int choice) {
        access(actor, room, false);
        restrictions.assertAllowed(actor, RestrictionService.RESTRICT_MESSAGE);
        if (choice < -1 || choice >= 8) throw ApiException.badRequest("invalid option");
        Bson eligible = and(eq("_id", id), eq("group_id", room), exists("room_choices." + Math.max(0, choice)));
        String path = "ballots." + actor;
        update(room, eligible, choice < 0 ? unset(path) : set(path, choice));
    }

    public void pin(String actor, String room, String id, boolean enabled) {
        access(actor, room, false);
        message(room, id);
        Bson eligible = GroupRepository.authorized(room, actor, "pin", null);
        if (!enabled) eligible = and(eligible, eq("pinned_message", id));
        if (db.getCollection(GROUPS).updateOne(eligible, enabled ? set("pinned_message", id) : unset("pinned_message"))
                .getMatchedCount() == 0) throw ApiException.forbidden("cannot pin this message");
        events.notifyRoom(room, false, null);
    }

    public record History(List<Document> items, boolean hasMore, boolean canWrite, int memberCount,
                          Map<String, String> authors, List<String> rights, Document pin) {}

    /** One additional batch per full history page. No ballot IDs or GridFS identifiers leave the server. */
    public History decorate(String actor, String room, GroupService.Page page, boolean revisions) {
        var group = db.getCollection(GROUPS).find(and(eq("_id", room), eq("members", actor)))
                .projection(Projections.include("grants", "owner_id", "pinned_message")).first();
        if (group == null) throw ApiException.forbidden("not a room member");
        var rights = GroupRepository.rights(group, actor);
        String pinId = group.getString("pinned_message");
        Document pin = null;
        Map<String, Document> byId = new HashMap<>();
        if (!revisions) for (Document row : page.items()) byId.put(row.getString("_id"), row);
        Set<String> ids = new HashSet<>(byId.keySet());
        if (pinId != null) ids.add(pinId);
        if (!ids.isEmpty()) {
            var fields = Projections.include("reactions", "room_file", "room_choices", "ballots", "reply_to", "edited_at", "message", "from");
            for (Document detail : messages().find(and(in("_id", ids), scoped(room))).projection(fields)) {
                String id = detail.getString("_id");
                if (id.equals(pinId)) pin = new Document("id", id).append("from", detail.getString("from"))
                        .append("text", preview(detail));
                Document row = byId.get(id);
                if (row == null) continue;
                if (detail.get("edited_at") != null) row.put("edited_at", detail.get("edited_at"));
                if (detail.containsKey("room_file")) {
                    Document file = detail.get("room_file", Document.class);
                    row.put("file", new Document("type", file.getString("type")).append("size", file.get("size")));
                }
                if (detail.containsKey("reply_to")) {
                    Document quote = detail.get("reply_to", Document.class);
                    row.put("quote", new Document("id", quote.getString("id")).append("from", quote.getString("from"))
                            .append("text", preview(quote)));
                }
                if (detail.containsKey("reactions")) {
                    Document reactions = detail.get("reactions", Document.class);
                    Map<String, Integer> counts = new HashMap<>();
                    for (Object emoji : reactions.values()) if (emoji instanceof String e) counts.merge(e, 1, Integer::sum);
                    row.put("reactions", counts);
                    row.put("reaction", reactions.getString(actor));
                }
                if (detail.containsKey("room_choices")) {
                    List<String> choices = detail.getList("room_choices", String.class).stream().map(crypto::decrypt).toList();
                    List<Integer> totals = new ArrayList<>(Collections.nCopies(choices.size(), 0));
                    Document votes = detail.get("ballots", new Document());
                    for (Object choice : votes.values()) {
                        if (choice instanceof Integer i && i >= 0 && i < totals.size()) totals.set(i, totals.get(i) + 1);
                    }
                    row.put("poll", new Document("choices", choices).append("counts", totals).append("mine", votes.get(actor)));
                }
            }
        }
        return new History(page.items(), page.hasMore(), page.canWrite(), page.memberCount(), page.authors(), rights, pin);
    }

    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "video/mp4", "audio/mp4",
            "audio/mpeg", "audio/webm", "audio/ogg");
    private static final String DOWNLOAD = "application/octet-stream";
    public record Attachment(String name, String type, Resource resource) {}

    public String upload(String actor, String room, MultipartFile upload) throws IOException {
        access(actor, room, true);
        restrictions.assertAllowed(actor, RestrictionService.RESTRICT_MEDIA);
        String name = upload.getOriginalFilename();
        boolean document = DirectDocumentService.supported(name);
        long limit = document ? DirectDocumentService.LIMIT : 49L * 1024 * 1024;
        if (upload.isEmpty() || upload.getSize() > limit) throw ApiException.badRequest("invalid file size");
        String raw = upload.getContentType();
        String type = raw == null ? "" : raw.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        type = switch (type) {
            case "image/jpg" -> "image/jpeg";
            case "audio/x-m4a" -> "audio/mp4";
            case "audio/mp3" -> "audio/mpeg";
            default -> type;
        };
        if (document) {
            DirectDocumentService.validate(name, upload.getBytes());
            type = DOWNLOAD;
        } else {
            if (!TYPES.contains(type)) throw ApiException.badRequest("unsupported media type");
            try (InputStream probe = upload.getInputStream()) {
                MediaMagicValidator.assertMatches(probe.readNBytes(16), type);
            }
            if (name == null || name.isBlank() || name.length() > 180 || name.matches("(?s).*[\\p{Cntrl}/\\\\].*")) {
                name = type.substring(0, type.indexOf('/'));
            }
        }
        return store(actor, room, upload, name, type, () -> {});
    }

    public String uploadEncrypted(String actor, String room, MultipartFile upload, String envelope,
                                  Runnable verifyRecipients) throws IOException {
        access(actor, room, true);
        restrictions.assertAllowed(actor, RestrictionService.RESTRICT_MEDIA);
        if (!ChatEnvelopeService.encrypted(envelope) || upload.getSize() <= 16
                || upload.getSize() > 49L * 1024 * 1024 + 16 || !"file.bin".equals(upload.getOriginalFilename())
                || !DOWNLOAD.equalsIgnoreCase(upload.getContentType())) {
            throw ApiException.badRequest("expected encrypted attachment");
        }
        return store(actor, room, upload, envelope, DOWNLOAD, verifyRecipients);
    }

    private String store(String actor, String room, MultipartFile upload, String name, String type,
                         Runnable verifyRecipients) throws IOException {
        var bucket = GridFSBuckets.create(db, BUCKET);
        var metadata = new Document("owner", actor).append("room", room);
        ObjectId object;
        try (InputStream stream = upload.getInputStream()) {
            object = bucket.uploadFromStream("attachment", stream, new GridFSUploadOptions().metadata(metadata));
        }
        try {
            access(actor, room, true);
            // Membership or devices may have changed during a long GridFS write.
            verifyRecipients.run();
            Document file = new Document("type", type).append("size", upload.getSize()).append("id", object);
            return insert(actor, room, name, new Document("room_file", file));
        } catch (RuntimeException failed) {
            if (messages().find(eq("room_file.id", object)).projection(Projections.include("_id")).first() == null) {
                bucket.delete(object);
            }
            throw failed;
        }
    }

    public Attachment download(String actor, String room, String id) {
        access(actor, room, false);
        Document row = message(room, id);
        var file = row.get("room_file", Document.class);
        if (file == null) throw ApiException.notFound("attachment not found");
        var bucket = GridFSBuckets.create(db, BUCKET);
        ObjectId key = file.getObjectId("id");
        var stored = bucket.find(eq("_id", key)).first();
        if (stored == null) throw ApiException.notFound("attachment not found");
        // Spring's resource converter handles Range requests for audio/video. Read GridFS chunks
        // on demand so seeking in a long video doesn't allocate the entire file per request.
        Resource resource = new AbstractResource() {
            @Override public String getDescription() { return "Room attachment"; }
            @Override public long contentLength() { return stored.getLength(); }
            @Override public InputStream getInputStream() { return bucket.openDownloadStream(key); }
        };
        String envelope = row.getString("message");
        String name = ChatEnvelopeService.encrypted(envelope) ? "file.bin" : crypto.decrypt(envelope);
        return new Attachment(name, file.getString("type"), resource);
    }

    public static void eraseUser(MongoDatabase db, String id) {
        eraseFiles(db, eq("metadata.owner", id));
        db.getCollection(MESSAGES).updateMany(exists("ballots." + id), combine(unset("ballots." + id), inc("revision", 1L)));
        var rooms = db.getCollection(GROUPS);
        for (String right : GroupRepository.RIGHTS) {
            String path = "grants." + right;
            rooms.updateMany(eq(path, id), pull(path, id));
        }
        rooms.updateMany(or(eq("invite.by", id), eq("owner_id", id)), unset("invite"));
    }

    public static void eraseRoom(MongoDatabase db, String roomId) {
        eraseFiles(db, eq("metadata.room", roomId));
    }

    private static void eraseFiles(MongoDatabase db, Bson filter) {
        var bucket = GridFSBuckets.create(db, BUCKET);
        for (var file : bucket.find(filter)) bucket.delete(file.getObjectId());
    }
}
