package it.adrian.code.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.set;

/** A public device directory. The private key and the clear payload never enter this service. */
@Service
public class ChatEnvelopeService {
    public static final int MAX_LENGTH = 262144;
    private static final String PREFIX = "e2e1:";
    private static final int MAX_DEVICES = 768;
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final MongoCollection<Document> sessions;
    private final GroupRepository groups;
    private final PrivacyService privacy;

    public ChatEnvelopeService(MongoDatabase db, GroupRepository groups, PrivacyService privacy) {
        this.sessions = db.getCollection(CollectionNames.REFRESH_TOKENS);
        this.groups = groups;
        this.privacy = privacy;
    }

    public record Device(String user, String key) {}
    public record Recipients(List<Device> devices, int unavailable) {}

    public static boolean encrypted(String text) {
        return text != null && text.startsWith(PREFIX);
    }

    public void publish(String user, String family, String publicKey) {
        if (family == null || !bytes(publicKey, 32) || publicKey.equals(Base64.getEncoder().encodeToString(new byte[32]))) {
            throw ApiException.badRequest("invalid encryption device");
        }
        // Rotation updates this same live row. Revoked and expired families disappear from future rosters.
        if (sessions.updateOne(and(eq("user_id", user), eq("family_id", family), RefreshTokenRepository.live()),
                set("chat_public", publicKey)).getMatchedCount() != 1) {
            throw ApiException.unauthorized("session unavailable");
        }
    }

    private Document room(String id) {
        return groups.findById(id).orElseThrow(() -> ApiException.notFound("room not found"));
    }

    public boolean channel(String id) {
        return room(id).getBoolean("is_channel", false);
    }

    public List<Device> directory(String actor, String kind, String target) {
        return recipients(actor, kind, target).devices();
    }

    public Recipients recipients(String actor, String kind, String target) {
        if ("direct".equals(kind)) {
            if (!privacy.canMessage(actor, target, false)) throw ApiException.forbidden("conversation unavailable");
            return devices(actor.equals(target) ? Set.of(actor) : Set.of(actor, target), actor, true);
        }
        if (!"group".equals(kind)) throw ApiException.badRequest("unknown conversation type");
        var room = room(target);
        if (room.getBoolean("is_channel", false)) throw ApiException.badRequest("broadcast channel");
        return members(room, actor);
    }

    private Recipients members(Document room, String actor) {
        var ids = Set.copyOf(room.getList("members", String.class, List.of()));
        if (!ids.contains(actor)) throw ApiException.forbidden("not a room member");
        return devices(ids, actor, false);
    }

    private Recipients devices(Set<String> ids, String actor, boolean requireEveryone) {
        var missing = new HashSet<>(ids);
        var result = new HashSet<Device>();
        for (var row : sessions.find(and(in("user_id", ids), exists("chat_public"), RefreshTokenRepository.live()))
                .projection(include("user_id", "chat_public"))) {
            var device = new Device(row.getString("user_id"), row.getString("chat_public"));
            result.add(device);
            missing.remove(device.user());
            if (result.size() > MAX_DEVICES) throw conflict("too many encryption devices");
        }
        // A dormant group member must not stall every other member. The caller can never
        // choose which available devices to skip. Offline devices with live sessions still count.
        if (missing.contains(actor) || (requireEveryone && !missing.isEmpty())) {
            throw conflict("recipient device unavailable");
        }
        return new Recipients(result.stream().sorted(Comparator.comparing(Device::user)
                .thenComparing(Device::key)).toList(), missing.size());
    }

    public void requireGroup(String actor, String groupId, String wire) {
        var room = room(groupId);
        if (room.getBoolean("is_channel", false)) return;
        validate(wire, "group", actor, groupId, members(room, actor).devices());
    }

    public void requireDirect(String actor, String peer, String wire) {
        validate(wire, "direct", actor, peer, directory(actor, "direct", peer));
    }

    /** Require the exact recipient set at submission. Clients rebuild on any roster change. */
    static void validate(String wire, String kind, String actor, String target, List<Device> expected) {
        if (!encrypted(wire) || wire.length() > MAX_LENGTH) throw invalid();
        JsonNode frame;
        try {
            frame = JSON.readTree(wire.substring(PREFIX.length()));
        } catch (JsonProcessingException e) {
            throw invalid();
        }
        if (frame == null || !frame.isObject() || frame.size() != 7
                || !kind.equals(frame.path("kind").textValue()) || !actor.equals(frame.path("from").textValue())
                || !target.equals(frame.path("to").textValue()) || !bytes(frame.path("iv").textValue(), 12)
                || !bytes(frame.path("ciphertext").textValue(), -1)) throw invalid();
        String sender = frame.path("sender").textValue();
        var slots = frame.path("slots");
        if (!slots.isArray() || slots.size() != expected.size() || !expected.contains(new Device(actor, sender))) {
            throw conflict("encryption devices changed");
        }
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            if (!slot.isObject() || slot.size() != 4 || !bytes(slot.path("nonce").textValue(), 24)
                    || !bytes(slot.path("box").textValue(), 80)) throw invalid();
            if (!expected.get(i).equals(new Device(slot.path("user").textValue(), slot.path("key").textValue()))) {
                throw conflict("encryption devices changed");
            }
        }
    }

    private static boolean bytes(String encoded, int size) {
        if (encoded == null || size > 0 && encoded.length() != ((size + 2) / 3) * 4) return false;
        try {
            byte[] raw = Base64.getDecoder().decode(encoded);
            return (size > 0 ? raw.length == size : raw.length > 16 && raw.length <= 32768)
                    && Base64.getEncoder().encodeToString(raw).equals(encoded);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static ApiException invalid() {
        return ApiException.badRequest("encrypted chat envelope required");
    }

    private static ApiException conflict(String reason) {
        return new ApiException(HttpStatus.CONFLICT, reason);
    }
}
