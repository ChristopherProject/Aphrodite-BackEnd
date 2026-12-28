package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/** Text-only help requests. No implicit diagnostics, chat records or account profile. */
@Service
public class SupportService {
    static final String COLLECTION = "support_tickets";
    private static final Set<String> CATEGORIES = Set.of("problem", "feedback", "account", "privacy");
    private static final int PAGE_SIZE = 20;
    private final MongoCollection<Document> tickets;
    private final AdminService admin;
    private final MessageCryptoService crypto;
    private final RateLimiter rate;

    public record Summary(String id, String category, String status, long created, long expires) {}
    public record Page(List<Summary> items, String next) {}
    public record Ticket(Summary ticket, String text, String reply) {}

    public SupportService(MongoDatabase db, AdminService admin, MessageCryptoService crypto, RateLimiter rate) {
        this.admin = admin;
        this.crypto = crypto;
        this.rate = rate;
        tickets = db.getCollection(COLLECTION);
        tickets.createIndex(Indexes.ascending("owner", "_id"));
        tickets.createIndex(Indexes.ascending("status", "_id"));
        tickets.createIndex(Indexes.ascending("expires"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
    }

    private static Date expiry() {
        return Date.from(Instant.now().plus(30, ChronoUnit.DAYS));
    }

    private void budget(String key, int limit, long seconds) {
        if (!rate.tryAcquire("help:" + key, limit, seconds * 1000L))
            throw ApiException.tooMany("try again later");
    }

    private String protect(String text) {
        String body = text == null ? "" : text.strip();
        if (body.isBlank() || body.length() > 1500) throw ApiException.badRequest("invalid text");
        String stored = crypto.encrypt(body);
        if (body.equals(stored)) throw ApiException.badRequest("plain text required");
        return stored;
    }

    public Summary submit(String owner, String category, String text) {
        if (category == null || !CATEGORIES.contains(category)) throw ApiException.badRequest("invalid category");
        budget("new:" + owner, 5, 3600);
        var row = new Document("_id", new ObjectId().toHexString()).append("owner", owner)
                .append("category", category).append("status", "open").append("text", protect(text))
                .append("created", new Date()).append("expires", expiry());
        tickets.insertOne(row);
        return summary(row);
    }

    private static Summary summary(Document row) {
        return new Summary(row.getString("_id"), row.getString("category"), row.getString("status"),
                row.getDate("created").getTime(), row.getDate("expires").getTime());
    }

    private static Bson active() { return gt("expires", new Date()); }

    public Page mine(String owner, String cursor) {
        budget("read:" + owner, 120, 60);
        return page(eq("owner", owner), cursor, false);
    }

    public Page queue(AuthenticatedUser caller, String cursor) {
        admin.requireAdmin(caller);
        budget("read:" + caller.userId(), 120, 60);
        return page(eq("status", "open"), cursor, true);
    }

    // Only show summaries until a ticket is explicitly opened. Staff see oldest first.
    private Page page(Bson scope, String cursor, boolean ascending) {
        var query = and(scope, active());
        if (cursor != null && !cursor.isEmpty()) {
            if (!ObjectId.isValid(cursor)) throw ApiException.badRequest("invalid cursor");
            query = and(query, ascending ? gt("_id", cursor) : lt("_id", cursor));
        }
        var items = new ArrayList<Summary>();
        for (var row : tickets.find(query).sort(new Document("_id", ascending ? 1 : -1))
                .projection(Projections.include("category", "status", "created", "expires")).limit(PAGE_SIZE + 1)) {
            if (items.size() == PAGE_SIZE) return new Page(items, items.get(PAGE_SIZE - 1).id());
            items.add(summary(row));
        }
        return new Page(items, null);
    }

    public Ticket read(String owner, String id) {
        budget("read:" + owner, 120, 60);
        return detail(eq("owner", owner), id);
    }

    public Ticket inspect(AuthenticatedUser caller, String id) {
        admin.requireAdmin(caller);
        budget("read:" + caller.userId(), 120, 60);
        return detail(eq("status", "open"), id);
    }

    private Ticket detail(Bson scope, String id) {
        var row = tickets.find(and(scope, active(), eq("_id", id))).first();
        if (row == null) throw ApiException.notFound("ticket unavailable");
        return new Ticket(summary(row), crypto.decrypt(row.getString("text")), crypto.decrypt(row.getString("reply")));
    }

    public void answer(AuthenticatedUser caller, String id, String reply) {
        admin.requireAdmin(caller);
        budget("reply:" + caller.userId(), 60, 60);
        if (tickets.updateOne(and(eq("_id", id), eq("status", "open"), active()),
                combine(set("status", "answered"), set("reply", protect(reply)), set("expires", expiry())))
                .getModifiedCount() != 1) throw new ApiException(HttpStatus.CONFLICT, "ticket no longer open");
    }

    public void close(String owner, String id) {
        budget("edit:" + owner, 60, 60);
        if (tickets.updateOne(and(eq("_id", id), eq("owner", owner), ne("status", "closed"), active()),
                combine(set("status", "closed"), set("expires", expiry()))).getModifiedCount() != 1)
            throw ApiException.notFound("ticket unavailable");
    }

    public void delete(String owner, String id) {
        budget("edit:" + owner, 60, 60);
        if (tickets.deleteOne(and(eq("_id", id), eq("owner", owner))).getDeletedCount() != 1)
            throw ApiException.notFound("ticket unavailable");
    }
}
