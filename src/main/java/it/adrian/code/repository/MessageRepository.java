package it.adrian.code.repository;

import com.mongodb.MongoException;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.gridfs.GridFSBuckets;
import com.mongodb.client.gridfs.model.GridFSUploadOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.FindOneAndDeleteOptions;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import it.adrian.code.service.MessageCryptoService;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.util.TimeUtil;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * MongoDB persistence for the {@code messages} collection: direct and group
 * messages and threaded replies attached to a parent message. Message bodies
 * are encrypted at rest by {@link MessageCryptoService} (server-side AES with
 * an {@code enc:} marker), decrypted transparently on read. Legacy plaintext
 * rows without the marker are returned as-is for backward compatibility.
 */
@Slf4j
@Repository
public class MessageRepository {

    private final MongoCollection<Document> messages;
    private final MongoDatabase db;
    private static final String PRIVATE_FILES = "sealed_direct_files";
    private final MongoCollection<Document> documents;
    private final MongoCollection<Document> users;
    private final ObjectProvider<MessageCryptoService> cryptoProvider;
    private final GroupRepository groups;

    public MessageRepository(MongoDatabase database, ObjectProvider<MessageCryptoService> cryptoProvider,
                             GroupRepository groups) {
        this.db = database;
        this.messages = database.getCollection(CollectionNames.MESSAGES);
        this.users = database.getCollection(CollectionNames.USERS);
        this.documents = database.getCollection("direct_documents");
        this.cryptoProvider = cryptoProvider;
        this.groups = groups;
        try {
            messages.createIndex(Indexes.compoundIndex(Indexes.ascending("from", "to", "group_id"),
                    Indexes.descending("timestamp", "_id")));
            messages.createIndex(Indexes.ascending("asset_path"), new IndexOptions().sparse(true));
            messages.createIndex(Indexes.ascending("expires_at"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        } catch (MongoException e) {
            log.warn("Could not ensure the direct chat history index", e);
        }
        try {
            messages.createIndex(Indexes.compoundIndex(Indexes.ascending("group_id"),
                    Indexes.descending("timestamp", "_id")));
            messages.createIndex(Indexes.compoundIndex(Indexes.ascending("to"),
                    Indexes.descending("timestamp", "_id")));
        } catch (MongoException e) {
            log.warn("Could not ensure group history indexes", e);
        }
    }

    /***
     *
     * @param messageId unique message id
     * @return the raw message document with the body decrypted, if present.
     */
    public Optional<Document> findById(String messageId) {
        Document doc = messages.find(Filters.and(Filters.eq("_id", messageId), live())).first();
        return Optional.ofNullable(doc).map(this::decryptDoc);
    }

    // MongoDB's TTL monitor is asynchronous. All reads and mutations enforce the deadline themselves.
    static Bson live() {
        return Filters.or(Filters.exists("expires_at", false),
                Filters.expr(new Document("$gt", List.of("$expires_at", "$$NOW"))));
    }

    public Document removeExpired() {
        return messages.findOneAndDelete(Filters.lte("expires_at", new Date()),
                new FindOneAndDeleteOptions().projection(Projections.include("_id", "from", "to")));
    }

    /***
     *
     * @param fromId sender user id
     * @param toId recipient user id
     * @param content message body or media URL (encrypted before storage)
     * @param timestamp formatted UTC timestamp ("yyyy-MM-dd HH:mm:ss")
     * @return the generated message id.
     */
    public String insertMessage(String fromId, String toId, String content, String timestamp) {
        return insert(fromId, toId, content, timestamp, null, null);
    }

    /** Only the validated upload path creates a new grant. Pasting an existing URL does not. */
    public String insertAsset(String fromId, String toId, String path, String timestamp) {
        return insert(fromId, toId, path, timestamp, null, null, null, true);
    }

    public String insertGroupMessage(String fromId, String groupId, String content, String timestamp) {
        return insert(fromId, groupId, content, timestamp, groupId, null);
    }

    /***
     *
     * @param fromId forwarder user id (who is re-sending the message)
     * @param toId recipient user id
     * @param content original message body or media URL (encrypted before storage)
     * @param timestamp formatted UTC timestamp
     * @param origin attribution document with the original author / message id
     * @return the generated message id of the forwarded copy.
     */
    public String insertForwarded(String fromId, String toId, String content, String timestamp, Document origin) {
        boolean grant = content != null && content.startsWith("/web/assets/") && origin != null
                && messages.find(Filters.and(directParent(origin.getString("message_id"), fromId),
                    Filters.eq("asset_path", content), Filters.eq("group_id", null), live()))
                    .projection(Projections.include("_id")).first() != null;
        return insert(fromId, toId, content, timestamp, null, origin, null, grant);
    }

    private String insert(String fromId, String toId, String content, String timestamp, String groupId, Document origin) {
        return insert(fromId, toId, content, timestamp, groupId, origin, null);
    }

    /** A quoted reply is a normal message, with an encrypted, bounded excerpt of its parent. */
    public String insertQuoted(String from, String to, String content, String timestamp, Document parent) {
        return insert(from, to, content, timestamp, null, null, quote(parent, content));
    }

    private Document quote(Document parent, String reply) {
        String text = parent.getString("message");
        // The client includes the quote inside the new encrypted payload.
        if (it.adrian.code.service.ChatEnvelopeService.encrypted(reply)) text = "";
        if (text == null) text = "";
        int length = text.codePointCount(0, text.length());
        if (length > 180) text = text.substring(0, text.offsetByCodePoints(0, 180)) + "…";
        return new Document("_id", parent.getString("_id"))
                .append("from", parent.getString("from")).append("message", encryptIfPossible(text));
    }

    /** A delivery retry uses the same server-issued message ID even after a worker restarts. */
    public boolean insertDelivery(String id, String from, String peer, String encrypted, Document parent, Date expires) {
        Document row = new Document("_id", id).append("from", from).append("to", peer)
                .append("group_id", null).append("timestamp", TimeUtil.nowFormatted()).append("message", encrypted);
        if (parent != null) row.append("reply_to", quote(parent, encrypted));
        if (expires != null) row.append("expires_at", expires);
        try {
            messages.insertOne(row);
            return true;
        } catch (MongoWriteException duplicate) {
            if (duplicate.getCode() != 11000) throw duplicate;
            return false;
        }
    }

    /** GridFS supports encrypted video beyond the BSON document limit. No file keys or names in metadata. */
    public String insertSealedDocument(String from, String peer, String wire, byte[] data) {
        var bucket = GridFSBuckets.create(db, PRIVATE_FILES);
        var metadata = new Document("from", from).append("to", peer);
        var file = bucket.uploadFromStream("file.bin", new java.io.ByteArrayInputStream(data),
                new GridFSUploadOptions().metadata(metadata));
        String id = file.toHexString();
        try {
            messages.insertOne(new Document("_id", id).append("from", from).append("to", peer)
                    .append("group_id", null).append("timestamp", TimeUtil.nowFormatted())
                    .append("document_size", data.length).append("message", wire).append("sealed_file", true));
        } catch (RuntimeException failed) {
            bucket.delete(file);
            throw failed;
        }
        return id;
    }

    public byte[] sealedBytes(String id) {
        var buffer = new java.io.ByteArrayOutputStream();
        GridFSBuckets.create(db, PRIVATE_FILES).downloadToStream(new ObjectId(id), buffer);
        return buffer.toByteArray();
    }

    public static void eraseSealedFiles(MongoDatabase db, String owner) {
        var bucket = GridFSBuckets.create(db, PRIVATE_FILES);
        for (var file : bucket.find(Filters.or(Filters.eq("metadata.from", owner), Filters.eq("metadata.to", owner)))) {
            bucket.delete(file.getObjectId());
        }
    }

    /** Keep private document bytes out of history projections and the public media bucket. */
    public String insertDocument(String from, String peer, String name, byte[] bytes) {
        String id = new ObjectId().toHexString();
        documents.insertOne(new Document("_id", id).append("from", from).append("to", peer)
                .append("data", new org.bson.types.Binary(bytes)));
        try {
            messages.insertOne(new Document("_id", id).append("from", from).append("to", peer)
                    .append("group_id", null).append("timestamp", TimeUtil.nowFormatted())
                    .append("document_size", bytes.length).append("message", encryptIfPossible(name)));
        } catch (MongoWriteException failed) {
            documents.deleteOne(Filters.eq("_id", id));
            throw failed;
        }
        return id;
    }

    public Optional<byte[]> documentBytes(String user, String id) {
        return Optional.ofNullable(documents.find(directParent(id, user)).first())
                .map(row -> row.get("data", org.bson.types.Binary.class).getData());
    }

    private String insert(String fromId, String toId, String content, String timestamp,
                          String groupId, Document origin, Document quote) {
        return insert(fromId, toId, content, timestamp, groupId, origin, quote, false);
    }

    private String insert(String fromId, String toId, String content, String timestamp,
                          String groupId, Document origin, Document quote, boolean grantAsset) {
        // Keep BSON strings and the existing cursor ordering, without a finite pool of short IDs
        // or a read-before-insert race between application instances.
        String id = new ObjectId().toHexString();
        Document doc = new Document()
                .append("_id", id)
                .append("from", fromId)
                .append("to", toId)
                // Explicit null distinguishes a direct message from an untyped legacy row.
                .append("group_id", groupId)
                .append("message", encryptIfPossible(content))
                .append("timestamp", timestamp);
        if (groupId == null && !grantAsset && origin == null && cryptoProvider.getIfAvailable() != null) {
            var sender = users.find(Filters.eq("_id", fromId)).projection(Projections.include("retention")).first();
            Date expiry = it.adrian.code.service.DataRetention.expiry(sender, new Date(), 0);
            if (expiry != null) doc.append("expires_at", expiry);
        }
        if (grantAsset) doc.append("asset_path", content);
        if (origin != null) doc.append("forwarded_from", origin);
        if (quote != null) doc.append("reply_to", quote);
        messages.insertOne(doc);
        return id;
    }

    /***
     *
     * @param userA first participant user id
     * @param userB second participant user id
     * @return messages exchanged between the two users, or self-notes for A = B.
     */
    public List<Document> conversation(String userA, String userB) {
        return directMessages(pair(userA, userB));
    }

    private static Bson pair(String userA, String userB) {
        return Filters.or(Filters.and(Filters.eq("from", userA), Filters.eq("to", userB)),
                Filters.and(Filters.eq("from", userB), Filters.eq("to", userA)));
    }

    public Optional<Document> findDirectMessage(String userA, String userB, String messageId) {
        return directMessages(Filters.and(Filters.eq("_id", messageId), pair(userA, userB)))
                .stream().findFirst();
    }

    /** Atomic per-actor updates keep concurrent reactions by the other participant intact. */
    public boolean react(String actor, String peer, String id, String emoji) {
        if (!actor.matches("[a-zA-Z0-9_-]{1,128}")) return false;
        var direct = pageQuery(actor, peer, null, null, true);
        String field = "reactions." + actor;
        var change = emoji.isEmpty() ? Updates.unset(field) : Updates.set(field, emoji);
        return messages.updateOne(Filters.and(Filters.eq("_id", id), direct),
                Updates.combine(change, Updates.inc("revision", 1L))).getMatchedCount() == 1;
    }

    /** Only the searchable body and metadata, not nested replies or attachments. */
    public List<Document> searchWindow(String user, String peer, String before, String beforeId, int limit) {
        if (limit <= 0) throw new IllegalArgumentException("Expected a positive window");
        var fields = Projections.include("_id", "from", "to", "timestamp", "message", "expires_at");
        var result = new ArrayList<Document>();
        for (Document row : messages.find(pageQuery(user, peer, before, beforeId, true))
                .projection(fields).sort(Sorts.descending("timestamp", "_id")).limit(limit)) {
            result.add(decryptDoc(row));
        }
        return result;
    }

    /** Newest first. Resolve ambiguous legacy recipients before Mongo applies the limit. */
    public List<Document> directPage(String userA, String userB, String before, String beforeId, int limit) {
        if (limit <= 0) throw new IllegalArgumentException("Expected a positive history limit");
        Bson query = pageQuery(userA, userB, before, beforeId, true);
        List<Document> out = new ArrayList<>();
        for (Document row : messages.find(query).sort(Sorts.descending("timestamp", "_id")).limit(limit)) {
            out.add(conversationEntry(row));
        }
        return out;
    }

    /** One lightweight query for typed messages. Never fetch or decrypt bodies during a revision check. */
    public List<Document> directRevisions(String userA, String userB, String before, String beforeId, int limit) {
        if (limit <= 0) throw new IllegalArgumentException("Expected a positive history limit");
        var fields = Projections.include("_id", "timestamp", "revision", "group_id");
        var order = Sorts.descending("timestamp", "_id");
        Bson query = pageQuery(userA, userB, before, beforeId, false);
        List<Document> rows = messages.find(query).projection(fields).sort(order).limit(limit).into(new ArrayList<>());
        // A missing group_id may denote a legacy group. Apply the same exclusions as
        // the history reader before limiting the page, including its look-ahead row.
        if (rows.stream().anyMatch(row -> !row.containsKey("group_id"))) {
            query = pageQuery(userA, userB, before, beforeId, true);
            rows = messages.find(query).projection(fields).sort(order).limit(limit).into(new ArrayList<>());
        }
        rows.forEach(row -> row.remove("group_id"));
        return rows;
    }

    private Bson pageQuery(String userA, String userB, String before, String beforeId, boolean resolveLegacy) {
        Bson query = Filters.and(pair(userA, userB), Filters.eq("group_id", null));
        if (resolveLegacy) {
            List<String> ambiguous = new ArrayList<>(2);
            if (groups.findById(userA).isPresent()) ambiguous.add(userA);
            if (!userA.equals(userB) && groups.findById(userB).isPresent()) ambiguous.add(userB);
            if (!ambiguous.isEmpty()) {
                query = Filters.and(query, Filters.or(Filters.exists("group_id"), Filters.nin("to", ambiguous)));
            }
        }
        if (before != null) {
            query = Filters.and(query, Filters.or(Filters.lt("timestamp", before),
                    Filters.and(Filters.eq("timestamp", before), Filters.lt("_id", beforeId))));
        }
        return Filters.and(query, live());
    }

    public List<Document> savedMessages(String user, List<String> ids) {
        return directMessages(Filters.and(Filters.in("_id", ids), Filters.eq("expires_at", null),
                Filters.or(Filters.eq("from", user), Filters.eq("to", user))));
    }

    public Optional<Document> findDirectForParticipant(String messageId, String userId) {
        return directMessages(directParent(messageId, userId)).stream().findFirst();
    }

    private static Bson directParent(String messageId, String userId) {
        return Filters.and(Filters.eq("_id", messageId),
                Filters.or(Filters.eq("from", userId), Filters.eq("to", userId)));
    }

    private List<Document> directMessages(Bson query) {
        // User IDs and group IDs occupy the same range. Check each legacy recipient once.
        Map<String, Boolean> groupIds = new HashMap<>();
        List<Document> out = new ArrayList<>();
        for (Document d : messages.find(Filters.and(query, Filters.eq("group_id", null), live()))) {
            if (!d.containsKey("group_id")
                    && groupIds.computeIfAbsent(d.getString("to"), id -> groups.findById(id).isPresent())) continue;
            out.add(conversationEntry(d));
        }
        return out;
    }

    private Bson groupMessages(String groupId, boolean includeLegacy) {
        Bson query = Filters.eq("group_id", groupId);
        if (includeLegacy) {
            query = Filters.or(query, Filters.and(Filters.exists("group_id", false), Filters.eq("to", groupId)));
        }
        return query;
    }

    public List<Document> groupConversation(String groupId, boolean includeLegacy) {
        Bson query = groupMessages(groupId, includeLegacy);
        List<Document> out = new ArrayList<>();
        for (Document d : messages.find(query)) out.add(conversationEntry(d));
        return out;
    }

    /** Bounded keyset reads. Idle groups only request message IDs and revisions. */
    public List<Document> groupPage(String groupId, boolean includeLegacy, String before, String beforeId,
                                    int limit, boolean revisionsOnly, String focusId) {
        if (limit <= 0) throw new IllegalArgumentException("Expected a positive history limit");
        Bson query = groupMessages(groupId, includeLegacy);
        if (focusId != null) {
            // A search result must belong to this conversation before it can anchor a history page.
            Document focus = messages.find(Filters.and(query, Filters.eq("_id", focusId)))
                    .projection(Projections.include("timestamp")).first();
            if (focus == null || focus.getString("timestamp") == null) return List.of();
            before = focus.getString("timestamp");
        }
        if (before != null) {
            Bson bound = focusId == null ? Filters.lt("_id", beforeId) : Filters.lte("_id", focusId);
            query = Filters.and(query, Filters.or(Filters.lt("timestamp", before),
                    Filters.and(Filters.eq("timestamp", before), bound)));
        }
        Bson fields = revisionsOnly ? Projections.include("_id", "revision")
                : Projections.include("_id", "from", "timestamp", "message", "revision");
        List<Document> out = new ArrayList<>();
        for (Document row : messages.find(query).projection(fields)
                .sort(Sorts.descending("timestamp", "_id")).limit(limit)) {
            out.add(revisionsOnly ? row : conversationEntry(row));
        }
        return out;
    }

    private Document conversationEntry(Document doc) {
        Document entry = decryptDoc(doc);
        entry.remove("group_id");
        return entry;
    }

    /***
     *
     * @param messageId unique message id to update
     * @param newContent the replacement message body (encrypted before storage)
     * @return true if the message existed and was updated.
     */
    public boolean updateContent(String messageId, String newContent) {
        return messages.updateOne(
                Filters.and(Filters.eq("_id", messageId), live(), Filters.exists("document_size", false)),
                Updates.combine(
                        Updates.set("message", encryptIfPossible(newContent)),
                        Updates.unset("asset_path"),
                        Updates.inc("revision", 1L),
                        Updates.set("edited_at", TimeUtil.nowFormatted())
                )
        ).getMatchedCount() > 0;
    }

    /***
     *
     * @param messageId unique message id to delete
     * @return true if a document was actually removed.
     */
    public boolean delete(String messageId) {
        var deleted = messages.findOneAndDelete(Filters.eq("_id", messageId),
                new FindOneAndDeleteOptions().projection(Projections.include("sealed_file", "document_size")));
        if (deleted == null) return false;
        if (deleted.getBoolean("sealed_file", false)) GridFSBuckets.create(db, PRIVATE_FILES).delete(new ObjectId(messageId));
        else if (deleted.containsKey("document_size")) documents.deleteOne(Filters.eq("_id", messageId));
        return true;
    }

    /***
     *
     * @param messageId parent message id
     * @param fromId author of the reply
     * @param content reply text (encrypted before storage)
     * @param timestamp formatted UTC timestamp
     * @return the generated reply id, empty if the parent message was not found.
     */
    public Optional<String> appendReply(String messageId, String fromId, String content, String timestamp) {
        Bson parent = Filters.and(directParent(messageId, fromId), Filters.eq("group_id", null), live());
        Document reply = new Document("from", fromId)
                .append("content", encryptIfPossible(content))
                .append("timestamp", timestamp);
        do {
            String replyId = IdGenerator.generateRandomId();
            reply.put("reply_id", replyId);
            Bson available = Filters.and(parent, Filters.ne("replies.reply_id", replyId));
            Bson update = Updates.combine(Updates.push("replies", reply), Updates.inc("revision", 1L));
            if (messages.updateOne(available, update).getMatchedCount() > 0) {
                return Optional.of(replyId);
            }
            // Retry an ID collision only while the same parent still exists.
        } while (messages.find(parent).first() != null);
        return Optional.empty();
    }

    /***
     *
     * @param messageId parent message id
     * @return all replies attached to the message with bodies decrypted (empty
     *         list if none / not found).
     */
    public List<Document> getReplies(String messageId) {
        Document doc = messages.find(Filters.and(Filters.eq("_id", messageId), live())).first();
        if (doc == null) return new ArrayList<>();
        List<Document> replies = doc.getList("replies", Document.class);
        if (replies == null) return new ArrayList<>();
        List<Document> out = new ArrayList<>(replies.size());
        MessageCryptoService crypto = cryptoProvider.getIfAvailable();
        for (Document r : replies) {
            Document copy = new Document(r);
            if (crypto != null) copy.put("content", crypto.decrypt(r.getString("content")));
            out.add(copy);
        }
        return out;
    }

    private String encryptIfPossible(String plain) {
        MessageCryptoService crypto = cryptoProvider.getIfAvailable();
        return crypto == null ? plain : crypto.encrypt(plain);
    }

    private Document decryptDoc(Document d) {
        MessageCryptoService crypto = cryptoProvider.getIfAvailable();
        Document copy = new Document(d);
        if (crypto == null) return copy;
        copy.put("message", crypto.decrypt(d.getString("message")));
        Document quote = d.get("reply_to", Document.class);
        if (quote != null) {
            copy.put("reply_to", new Document(quote).append("message", crypto.decrypt(quote.getString("message"))));
        }
        List<Document> replies = d.getList("replies", Document.class);
        if (replies != null) {
            List<Document> dec = new ArrayList<>(replies.size());
            for (Document r : replies) {
                Document rc = new Document(r);
                rc.put("content", crypto.decrypt(r.getString("content")));
                dec.add(rc);
            }
            copy.put("replies", dec);
        }
        return copy;
    }
}
