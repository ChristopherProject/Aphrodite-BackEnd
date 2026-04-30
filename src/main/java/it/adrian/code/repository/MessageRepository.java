package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.DeleteResult;
import it.adrian.code.service.MessageCryptoService;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * MongoDB persistence for the {@code messages} collection: 1-on-1 chat
 * messages and threaded replies attached to a parent message. Message bodies
 * are encrypted at rest by {@link MessageCryptoService} (server-side AES with
 * an {@code enc:} marker), decrypted transparently on read. Legacy plaintext
 * rows without the marker are returned as-is for backward compatibility.
 */
@Repository
public class MessageRepository {

    private final MongoCollection<Document> messages;
    private final ObjectProvider<MessageCryptoService> cryptoProvider;

    public MessageRepository(MongoDatabase database, ObjectProvider<MessageCryptoService> cryptoProvider) {
        this.messages = database.getCollection(CollectionNames.MESSAGES);
        this.cryptoProvider = cryptoProvider;
    }

    /***
     *
     * @param messageId unique message id
     * @return the raw message document with the body decrypted, if present.
     */
    public Optional<Document> findById(String messageId) {
        Document doc = messages.find(Filters.eq("_id", messageId)).first();
        return Optional.ofNullable(doc).map(this::decryptDoc);
    }

    /***
     *
     * @param fromId sender user id
     * @param toId recipient user id (or chat id)
     * @param content message body or media URL (encrypted before storage)
     * @param timestamp formatted UTC timestamp ("yyyy-MM-dd HH:mm:ss")
     * @return the generated message id.
     */
    public String insertMessage(String fromId, String toId, String content, String timestamp) {
        String id;
        do {
            id = IdGenerator.generateRandomId();
        } while (messages.find(Filters.eq("_id", id)).first() != null);
        Document doc = new Document()
                .append("_id", id)
                .append("from", fromId)
                .append("to", toId)
                .append("message", encryptIfPossible(content))
                .append("timestamp", timestamp);
        messages.insertOne(doc);
        return id;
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
        String id;
        do {
            id = IdGenerator.generateRandomId();
        } while (messages.find(Filters.eq("_id", id)).first() != null);
        Document doc = new Document()
                .append("_id", id)
                .append("from", fromId)
                .append("to", toId)
                .append("message", encryptIfPossible(content))
                .append("timestamp", timestamp)
                .append("forwarded_from", origin);
        messages.insertOne(doc);
        return id;
    }

    /***
     *
     * @param userA first participant user id
     * @param userB second participant user id
     * @return all messages exchanged between the two users (and self-notes),
     *         with bodies decrypted.
     */
    public List<Document> conversation(String userA, String userB) {
        Bson query = Filters.or(
                Filters.and(Filters.eq("from", userA), Filters.eq("to", userB)),
                Filters.and(Filters.eq("from", userB), Filters.eq("to", userA)),
                Filters.and(Filters.eq("from", userA), Filters.eq("to", userA)),
                Filters.and(Filters.eq("from", userB), Filters.eq("to", userB))
        );
        List<Document> out = new ArrayList<>();
        for (Document d : messages.find(query)) out.add(decryptDoc(d));
        return out;
    }

    /***
     *
     * @param messageId unique message id to update
     * @param newContent the replacement message body (encrypted before storage)
     * @return true if the message existed and was updated.
     */
    public boolean updateContent(String messageId, String newContent) {
        if (messages.find(Filters.eq("_id", messageId)).first() == null) return false;
        messages.updateMany(
                Filters.eq("_id", messageId),
                Arrays.asList(
                        Updates.set("message", encryptIfPossible(newContent)),
                        Updates.set("timestamp", TimeUtil.nowFormatted())
                )
        );
        return true;
    }

    /***
     *
     * @param messageId unique message id to delete
     * @return true if a document was actually removed.
     */
    public boolean delete(String messageId) {
        DeleteResult res = messages.deleteOne(Filters.eq("_id", messageId));
        return res.getDeletedCount() > 0;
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
        Document doc = messages.find(Filters.eq("_id", messageId)).first();
        if (doc == null) return Optional.empty();
        List<Document> replies = doc.getList("replies", Document.class);
        if (replies == null) replies = new ArrayList<>();
        String replyId;
        while (true) {
            replyId = IdGenerator.generateRandomId();
            String fId = replyId;
            if (replies.stream().noneMatch(r -> fId.equals(r.getString("reply_id")))) break;
        }
        Document reply = new Document("reply_id", replyId)
                .append("from", fromId)
                .append("content", encryptIfPossible(content))
                .append("timestamp", timestamp);
        replies.add(reply);
        messages.updateOne(Filters.eq("_id", messageId), Updates.set("replies", replies));
        return Optional.of(replyId);
    }

    /***
     *
     * @param messageId parent message id
     * @return all replies attached to the message with bodies decrypted (empty
     *         list if none / not found).
     */
    public List<Document> getReplies(String messageId) {
        Document doc = messages.find(Filters.eq("_id", messageId)).first();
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
        if (crypto == null) return d;
        Document copy = new Document(d);
        copy.put("message", crypto.decrypt(d.getString("message")));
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
