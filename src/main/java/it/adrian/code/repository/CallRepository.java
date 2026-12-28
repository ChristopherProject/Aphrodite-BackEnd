package it.adrian.code.repository;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import it.adrian.code.util.IdGenerator;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Persistent one-to-one call reservations shared by all signaling nodes. */
@Repository
public class CallRepository {

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_ANSWERED = "answered";
    public static final String STATUS_REJECTED = "rejected";
    public static final String STATUS_ENDED = "ended";
    private static final int HEARTBEAT_SECONDS = 90;
    private static final int LEGACY_SECONDS = 6 * 60 * 60;
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneOffset.UTC);

    private final MongoCollection<Document> calls;
    private final int ringSeconds;
    private final Clock clock;

    @Autowired
    public CallRepository(MongoDatabase database, @Value("${APHRODITE_CALLS_RING_SECONDS:60}") int ringSeconds) {
        this(database, ringSeconds, Clock.systemUTC());
    }

    CallRepository(MongoDatabase database, int ringSeconds, Clock clock) {
        if (ringSeconds < 1) throw new IllegalArgumentException("Expected a positive call ring timeout");
        this.ringSeconds = ringSeconds;
        this.clock = clock;
        this.calls = database.getCollection(CollectionNames.CALLS);
        calls.createIndex(Indexes.ascending("from", "status"));
        calls.createIndex(Indexes.ascending("to", "status"));
        for (String participant : List.of("from", "to")) {
            calls.createIndex(Indexes.compoundIndex(Indexes.ascending(participant),
                    Indexes.descending("created_at", "_id")));
        }
        // A unique multikey index reserves both users in the same insert, even
        // when they dial simultaneously on different application instances.
        calls.createIndex(Indexes.ascending("active_participants"), new IndexOptions().unique(true).sparse(true));
    }

    public int ringSeconds() {
        return ringSeconds;
    }

    /** Keep mobile ring expiry aligned with the same second-resolution deadline as answer(). */
    public long ringDeadline(Document call) {
        return UTC.parse(call.getString("created_at"), Instant::from).plusSeconds(ringSeconds).toEpochMilli();
    }

    private static Bson active() {
        return Filters.in("status", STATUS_PENDING, STATUS_ANSWERED);
    }

    private Bson ringing(Instant now) {
        return Filters.and(Filters.eq("status", STATUS_PENDING),
                Filters.gt("created_at", UTC.format(now.minusSeconds(ringSeconds))));
    }

    // Older clients never send heartbeats. Keep their compatibility deadline
    // anchored to the answer, independent of updates from the other participant.
    private static Bson present(String field, Instant now) {
        return Filters.or(Filters.gt(field, UTC.format(now.minusSeconds(HEARTBEAT_SECONDS))),
                Filters.and(Filters.exists(field, false),
                        Filters.gt("updated_at", UTC.format(now.minusSeconds(LEGACY_SECONDS)))));
    }

    private static Bson talking(Instant now) {
        return Filters.and(Filters.eq("status", STATUS_ANSWERED),
                present("from_seen", now), present("to_seen", now));
    }

    private Bson expired(Instant now) {
        return Filters.and(active(), Filters.nor(ringing(now), talking(now)));
    }

    private static Bson release(String status, Instant now) {
        return Updates.combine(Updates.set("status", status), Updates.set("updated_at", UTC.format(now)),
                Updates.unset("active_participants"));
    }

    public Optional<String> tryCreate(String fromId, String toId) {
        return tryCreate(fromId, toId, "audio");
    }

    public Optional<String> tryCreate(String fromId, String toId, String mode) {
        if (fromId.equals(toId)) return Optional.empty();
        Instant now = clock.instant();
        Bson involving = Filters.or(Filters.in("from", fromId, toId), Filters.in("to", fromId, toId));
        // Release expired reservations on demand. Old rows lack active_participants
        // but must count as busy until their deadline as well.
        calls.updateMany(Filters.and(involving, expired(now)), release(STATUS_ENDED, now));
        if (calls.find(Filters.and(involving, active())).first() != null) return Optional.empty();
        // An older node may have ended the call without removing its reservation.
        calls.updateMany(Filters.and(Filters.in("active_participants", fromId, toId),
                Filters.in("status", STATUS_ENDED, STATUS_REJECTED)), Updates.unset("active_participants"));

        Document doc = new Document("from", fromId).append("to", toId)
                .append("active_participants", List.of(fromId, toId))
                .append("mode", mode)
                .append("status", STATUS_PENDING)
                .append("created_at", UTC.format(now)).append("updated_at", UTC.format(now));
        for (int attempt = 0; attempt < 4; attempt++) {
            String id = IdGenerator.generateRandomId();
            doc.put("_id", id);
            try {
                calls.insertOne(doc);
                return Optional.of(id);
            } catch (MongoWriteException conflict) {
                if (conflict.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw conflict;
                if (calls.find(Filters.and(involving, active())).first() != null) return Optional.empty();
                // Collision in the legacy numeric call ID space. Retry with a fresh ID.
            }
        }
        throw new IllegalStateException("Could not allocate a call ID");
    }

    public Optional<Document> findById(String callId) {
        Instant now = clock.instant();
        Bson id = Filters.eq("_id", callId);
        Document row = calls.find(Filters.and(id, Filters.nor(expired(now)))).first();
        if (row != null) return Optional.of(row);
        return Optional.ofNullable(calls.findOneAndUpdate(Filters.and(id, expired(now)), release(STATUS_ENDED, now),
                new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER)));
    }

    public Optional<Document> answer(String callId, String calleeId, boolean accept) {
        Instant now = clock.instant();
        Bson filter = Filters.and(Filters.eq("_id", callId), Filters.eq("to", calleeId), ringing(now));
        Bson update = accept
                ? Updates.combine(Updates.set("status", STATUS_ANSWERED), Updates.set("updated_at", UTC.format(now)),
                        Updates.set("answered_at", UTC.format(now)))
                : release(STATUS_REJECTED, now);
        return Optional.ofNullable(calls.findOneAndUpdate(filter, update));
    }

    public boolean heartbeat(String callId, String userId) {
        Instant now = clock.instant();
        Bson live = Filters.and(Filters.eq("_id", callId), talking(now));
        for (String side : List.of("from", "to")) {
            if (calls.updateOne(Filters.and(live, Filters.eq(side, userId)),
                    Updates.max(side + "_seen", UTC.format(now))).getMatchedCount() == 1) return true;
        }
        return false;
    }

    public Optional<Document> end(String callId, String userId) {
        return end(callId, userId, false);
    }

    public Optional<Document> end(String callId, String userId, boolean pendingOnly) {
        Bson filter = Filters.and(Filters.eq("_id", callId), pendingOnly ? Filters.eq("status", STATUS_PENDING) : active(),
                Filters.or(Filters.eq("from", userId), Filters.eq("to", userId)));
        return Optional.ofNullable(calls.findOneAndUpdate(filter, release(STATUS_ENDED, clock.instant())));
    }

    /** A history read also retires abandoned calls, even if neither user dials again. */
    public List<Document> history(String userId, String before, String beforeId, boolean missedOnly, int limit) {
        Instant now = clock.instant();
        Bson participant = Filters.or(Filters.eq("from", userId), Filters.eq("to", userId));
        calls.updateMany(Filters.and(participant, expired(now)), release(STATUS_ENDED, now));
        // Legacy rows lack an answer timestamp. Their final state alone cannot
        // distinguish calls that went unanswered from completed conversations.
        Bson selection = missedOnly
                ? Filters.and(Filters.eq("to", userId), Filters.eq("status", STATUS_ENDED),
                        Filters.exists("mode"), Filters.exists("answered_at", false))
                : participant;
        if (before != null) {
            selection = Filters.and(selection, Filters.or(Filters.lt("created_at", before),
                    Filters.and(Filters.eq("created_at", before), Filters.lt("_id", beforeId))));
        }
        return calls.find(selection).sort(Sorts.descending("created_at", "_id"))
                .limit(limit).into(new ArrayList<>());
    }
}
