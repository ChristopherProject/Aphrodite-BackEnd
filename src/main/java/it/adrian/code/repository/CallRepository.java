package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * MongoDB persistence for the {@code calls} collection used by the WebRTC
 * signaling flow (initiate / answer / end).
 */
@Repository
public class CallRepository {

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_ANSWERED = "answered";
    public static final String STATUS_REJECTED = "rejected";
    public static final String STATUS_ENDED = "ended";

    private final MongoCollection<Document> calls;

    public CallRepository(MongoDatabase database) {
        this.calls = database.getCollection(CollectionNames.CALLS);
    }

    /***
     *
     * @param userId user id to check
     * @return true if the user is already party to a pending or answered call.
     */
    public boolean isUserBusy(String userId) {
        return calls.find(Filters.and(
                Filters.or(Filters.eq("from", userId), Filters.eq("to", userId)),
                Filters.in("status", STATUS_PENDING, STATUS_ANSWERED)
        )).first() != null;
    }

    /***
     *
     * @param fromId caller user id
     * @param toId callee user id
     * @return the generated call id, status set to {@code pending}.
     */
    public String create(String fromId, String toId) {
        String callId;
        do {
            callId = IdGenerator.generateRandomId();
        } while (calls.find(Filters.eq("_id", callId)).first() != null);
        String now = TimeUtil.nowFormatted();
        Document doc = new Document()
                .append("_id", callId)
                .append("from", fromId)
                .append("to", toId)
                .append("status", STATUS_PENDING)
                .append("created_at", now)
                .append("updated_at", now);
        calls.insertOne(doc);
        return callId;
    }

    /***
     *
     * @param callId unique call id
     * @return the raw call document, if present.
     */
    public Optional<Document> findById(String callId) {
        return Optional.ofNullable(calls.find(Filters.eq("_id", callId)).first());
    }

    /***
     *
     * @param callId unique call id
     * @param newStatus new status value (pending / answered / rejected / ended)
     */
    public void updateStatus(String callId, String newStatus) {
        calls.updateOne(Filters.eq("_id", callId),
                Updates.combine(
                        Updates.set("status", newStatus),
                        Updates.set("updated_at", TimeUtil.nowFormatted())
                ));
    }
}
