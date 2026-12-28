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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.*;

/** Optional admission to a manually curated pilot. No names or addresses in the invitation list. */
@Service
public class GardenInvitations {
    private final MongoCollection<Document> slots;
    private final int seats;
    public record Ticket(int slot, String code) {}
    public record Pending(int slot, String ref, long expires) {}
    public record Status(int capacity, long used, List<Pending> pending) {}

    public GardenInvitations(MongoDatabase db, @Value("${aphrodite.registration.pilot-seats:0}") int capacity) {
        if (capacity < 0 || capacity > 300) throw new IllegalArgumentException("Expected 0 to 300 pilot seats");
        seats = capacity;
        slots = db.getCollection("garden_invitations");
        if (active()) slots.createIndex(Indexes.ascending("expires"), new IndexOptions().expireAfter(0L,TimeUnit.SECONDS));
    }

    public boolean active() { return seats != 0; }

    public Status status() {
        var list = slots.find(and(lte("_id",seats),gt("expires",new Date())))
                .projection(include("ref","expires")).sort(Indexes.ascending("_id"))
                .map(d -> new Pending(d.getInteger("_id"),d.getString("ref"),d.getDate("expires").getTime()))
                .into(new java.util.ArrayList<Pending>());
        return new Status(seats,slots.countDocuments(eq("used",true)),list);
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
