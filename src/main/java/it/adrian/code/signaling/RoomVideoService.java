package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.UpdateOptions;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.RestrictionService;
import it.adrian.code.service.SocialService;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/**
 * A small opt-in mesh per group. Only temporary participant leases are stored.
 * Each tab has its own signaling address so a second open page cannot answer
 * a group offer meant for another peer connection. Media never hits Tomcat.
 */
@Service
public class RoomVideoService {
    private static final long LEASE_MS = 25_000;
    private final MongoCollection<Document> rooms;
    private final GroupRepository groups;
    private final UserRepository users;
    private final SocialService social;
    private final RestrictionService restrictions;
    private final SseSignalingHub hub;
    private final RealtimeNotifier relay;

    public RoomVideoService(MongoDatabase database, GroupRepository groups, UserRepository users,
                            SocialService social, RestrictionService restrictions,
                            SseSignalingHub hub, RealtimeNotifier relay) {
        this.rooms = database.getCollection("room_video");
        this.groups = groups;
        this.users = users;
        this.social = social;
        this.restrictions = restrictions;
        this.hub = hub;
        this.relay = relay;
        rooms.createIndex(Indexes.ascending("updated"), new IndexOptions().expireAfter(2L, TimeUnit.MINUTES));
    }

    public record Participant(String session, String name) {}
    public record Description(String session, String to, String type, String sdp) {}

    private Set<String> members(String group, String user) {
        Document doc = groups.findById(group).orElseThrow(() -> ApiException.notFound("group"));
        if (doc.getBoolean("is_channel", false)) throw ApiException.forbidden("groups only");
        Set<String> ids = new HashSet<>(doc.getList("members", String.class));
        if (!ids.contains(user)) throw ApiException.forbidden("membership required");
        return ids;
    }

    private List<Document> live(String group, Set<String> members) {
        Document room = rooms.find(eq("_id", group)).first();
        if (room == null) return List.of();
        long cutoff = System.currentTimeMillis() - LEASE_MS;
        return room.getList("peers", Document.class).stream().filter(p ->
                members.contains(p.getString("user")) && p.getDate("seen").getTime() > cutoff).toList();
    }

    public int count(String group, String user) {
        return live(group, members(group, user)).size();
    }

    public String join(String group, String user) {
        return join(group, user, 6);
    }

    boolean hasSeat(String group, String session) {
        Document room = rooms.find(and(eq("_id", group), elemMatch("peers", and(eq("session", session),
                gt("seen", new Date(System.currentTimeMillis() - LEASE_MS)))))).first();
        if (room == null) return false;
        String user = seat(room.getList("peers", Document.class), session).getString("user");
        return groups.access(group, user).isPresent();
    }

    String join(String group, String user, int capacity) {
        Set<String> members = members(group, user);
        restrictions.assertAllowed(user, RestrictionService.RESTRICT_CALL);
        var key = eq("_id", group);
        Date now = new Date();
        try {
            rooms.updateOne(key, combine(setOnInsert("peers", List.of()), setOnInsert("updated", now)),
                    new UpdateOptions().upsert(true));
        } catch (MongoWriteException conflict) {
            if (conflict.getError().getCode() != 11000) throw conflict;
        }
        rooms.updateOne(key, pullByFilter(new Document("peers",
                new Document("seen", new Document("$lte", new Date(now.getTime() - LEASE_MS))))));
        for (Document p : live(group, members)) {
            if (social.eitherBlocked(user, p.getString("user"))) throw ApiException.forbidden("call unavailable");
        }
        String id = "room:" + UUID.randomUUID();
        Document peer = new Document("user", user).append("session", id).append("seen", now).append("ready", false);
        // Capacity and the single seat per account are checked in the same write.
        var result = rooms.updateOne(and(key, ne("peers.user", user), exists("peers." + (capacity - 1), false)),
                combine(push("peers", peer), set("updated", now)));
        if (result.getModifiedCount() != 1) throw ApiException.tooMany("room full or already connected");
        // Resolve simultaneous joins too, before issuing an SFU grant to either seat.
        try {
            for (Document p : live(group, members(group, user))) {
                if (!user.equals(p.getString("user")) && social.eitherBlocked(user, p.getString("user"))) {
                    throw ApiException.forbidden("call unavailable");
                }
            }
        } catch (RuntimeException error) {
            leave(group, user, id);
            throw error;
        }
        return id;
    }

    private static Document seat(List<Document> peers, String session) {
        return peers.stream().filter(p -> p.getString("session").equals(session))
                .findFirst().orElseThrow(() -> ApiException.notFound("participant no longer connected"));
    }

    private static void requireOwner(List<Document> peers, String user, String session) {
        if (!user.equals(seat(peers, session).getString("user"))) throw ApiException.forbidden("wrong participant");
    }

    public SseEmitter listen(String group, String user, String session, java.util.function.BooleanSupplier active) {
        requireOwner(live(group, members(group, user)), user, session);
        return hub.connect(session, true, active);
    }

    public List<Participant> pulse(String group, String user, String session) {
        Set<String> members = members(group, user);
        restrictions.assertAllowed(user, RestrictionService.RESTRICT_CALL);
        Date now = new Date();
        var match = elemMatch("peers", and(eq("user", user), eq("session", session),
                gt("seen", new Date(now.getTime() - LEASE_MS))));
        if (rooms.updateOne(and(eq("_id", group), match), combine(set("peers.$.seen", now),
                set("peers.$.ready", true), set("updated", now))).getMatchedCount() == 0) {
            throw ApiException.notFound("call has ended");
        }
        List<Document> current = live(group, members);
        Set<String> ids = new HashSet<>();
        current.forEach(p -> ids.add(p.getString("user")));
        var profiles = users.findAuthorProfiles(ids);
        List<Participant> result = new ArrayList<>();
        for (Document peer : current) {
            String id = peer.getString("user");
            if (!peer.getBoolean("ready", false) || user.equals(id)) continue;
            profiles.stream().filter(profile -> id.equals(profile.getString("_id"))).findFirst().ifPresent(profile ->
                    result.add(new Participant(peer.getString("session"), profile.getString("username"))));
        }
        return result;
    }

    public boolean signal(String group, String user, Description message) {
        if (message == null || !("offer".equals(message.type()) || "answer".equals(message.type()))
                || message.sdp() == null || message.sdp().isBlank() || message.sdp().length() > 65_536) {
            throw ApiException.badRequest("invalid description");
        }
        List<Document> current = live(group, members(group, user));
        requireOwner(current, user, message.session());
        Document target = seat(current, message.to());
        if (!target.getBoolean("ready", false) || user.equals(target.getString("user"))
                || social.eitherBlocked(user, target.getString("user"))) throw ApiException.forbidden("call unavailable");
        // Use the existing short-lived call relay, never the chat or notification channels.
        var frame = JsonNodeFactory.instance.objectNode().put("callId", group)
                .put("from", message.session()).put("to", message.to())
                .put("type", "offer".equals(message.type()) ? "incoming-offer" : "answer");
        frame.putObject("sdp").put("type", message.type()).put("sdp", message.sdp());
        return relay.notifyCall(message.to(), frame);
    }

    public void leave(String group, String user, String session) {
        rooms.updateOne(eq("_id", group), pullByFilter(new Document("peers",
                new Document("user", user).append("session", session))));
    }
}
