package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.UpdateOptions;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.GROUPS;

/** Optional admission to a manually curated pilot. No names or addresses in the invitation list. */
@Service
public class GardenInvitations {
    private final MongoCollection<Document> slots, rooms;
    private final int seats;
    public record Ticket(int slot, String code) {}
    public record Pending(int slot, String ref, long expires) {}
    public record Week(int hosts, int meetings, int free, int solo) {}
    public record Status(int capacity, long used, List<Pending> pending, Week week, Map<String,Week> areas) {}

    public GardenInvitations(MongoDatabase db, @Value("${aphrodite.registration.pilot-seats:0}") int capacity) {
        if (capacity < 0 || capacity > 300) throw new IllegalArgumentException("Expected 0 to 300 pilot seats");
        seats = capacity;
        slots = db.getCollection("garden_invitations");
        rooms = db.getCollection(GROUPS);
        if (active()) slots.createIndex(Indexes.ascending("expires"), new IndexOptions().expireAfter(0L,TimeUnit.SECONDS));
    }

    public boolean active() { return seats != 0; }

    public Status status() {
        var list = slots.find(and(lte("_id",seats),gt("expires",new Date())))
                .projection(include("ref","expires")).sort(Indexes.ascending("_id"))
                .map(d -> new Pending(d.getInteger("_id"),d.getString("ref"),d.getDate("expires").getTime()))
                .into(new java.util.ArrayList<Pending>());
        return statusForWeek(System.currentTimeMillis(),list);
    }

    private static final class Supply {
        private final HashSet<String> hosts = new HashSet<>();
        private int meetings, free, solo;

        void add(String host, int available, int reserved) {
            hosts.add(host);
            meetings++;
            free += available;
            solo += reserved;
        }

        Week totals() { return new Week(hosts.size(),meetings,free,solo); }
    }

    // Keep launch planning available when invitations are switched off.
    // Count each host once overall even if they host dates in multiple areas.
    private Status statusForWeek(long now, List<Pending> pending) {
        var all = new Supply();
        var regions = new HashMap<String,Supply>();
        for (String area : GardenService.AREAS) regions.put(area,new Supply());
        var dates = and(gt("garden.start",now),lte("garden.start",now + 7 * GardenService.DAY),
                ne("garden.cancelled",true));
        for (var room : rooms.find(dates).projection(include("owner_id","members","garden.capacity",
                "garden.area","garden.soloSeats","garden.solo"))) {
            var data = room.get("garden",Document.class);
            var members = GardenService.ids(room,"members");
            int remaining = data.getInteger("capacity") - members.size();
            var region = regions.get(data.get("area","online"));
            if (remaining <= 0 || region == null) continue;
            int reserved = GardenService.soloRemaining(data,members,remaining);
            all.add(room.getString("owner_id"),remaining,reserved);
            region.add(room.getString("owner_id"),remaining,reserved);
        }
        var areas = new HashMap<String,Week>();
        regions.forEach((name,region) -> areas.put(name,region.totals()));
        return new Status(seats,slots.countDocuments(eq("used",true)),pending,all.totals(),areas);
    }

    private static String digest(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public Ticket issue() {
        Date now = new Date();
        slots.deleteMany(lte("expires",now));
        var occupied = slots.distinct("_id",Integer.class).into(new java.util.HashSet<Integer>());
        if (occupied.size() >= seats) throw ApiException.badRequest("pilot full");
        String code = UUID.randomUUID().toString();
        for (int slot = 1; slot <= seats; slot++) {
            if (occupied.contains(slot)) continue;
            var result = slots.updateOne(eq("_id",slot),combine(
                    setOnInsert("ref",UUID.randomUUID().toString()),setOnInsert("digest",digest(code)),
                    setOnInsert("expires",new Date(now.getTime() + TimeUnit.DAYS.toMillis(7)))),
                    new UpdateOptions().upsert(true));
            if (result.getUpsertedId() != null) return new Ticket(slot,code);
        }
        throw ApiException.badRequest("pilot full");
    }

    public void revoke(String ref) {
        if (ref == null || slots.deleteOne(and(eq("ref",ref),exists("expires"))).getDeletedCount() == 0)
            throw ApiException.badRequest("invitation unavailable");
    }

    private static ApiException unavailable() { return ApiException.badRequest("pilot invitation required or expired"); }

    public String check(String code) {
        if (!active()) return null;
        if (code == null || code.length() > 64) throw unavailable();
        String hash = digest(code.strip());
        if (slots.find(and(lte("_id",seats),eq("digest",hash),gt("expires",new Date()))).first() == null)
            throw unavailable();
        return hash;
    }

    /** Only consume a seat after successful verification, including any OTP retries. */
    public void redeem(String hash) {
        if (!active()) return;
        if (hash == null || slots.updateOne(and(lte("_id",seats),eq("digest",hash),gt("expires",new Date())),
                combine(set("used",true),unset("expires"),unset("digest"),unset("ref"))).getModifiedCount() != 1)
            throw unavailable();
    }
}
