package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Date;
import java.util.Set;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

@Service
public class DataRetention {
    private static final Set<Integer> DAYS = Set.of(1, 7, 30);
    private final MongoCollection<Document> users, activity, logins;
    public record Policy(int texts, int events) {}

    public DataRetention(MongoDatabase db) {
        users = db.getCollection(CollectionNames.USERS);
        activity = db.getCollection("activity");
        logins = db.getCollection("account_signins");
        users.createIndex(new Document("retention.events", 1), new IndexOptions().sparse(true));
        activity.createIndex(new Document("owner", 1).append("time", 1));
    }

    public Policy read(String owner) {
        var row = users.find(eq("_id", owner)).projection(new Document("retention", 1)).first();
        if (row == null) throw ApiException.notFound("account unavailable");
        var policy = row.get("retention", new Document());
        return new Policy(policy.getInteger("texts", 0), policy.getInteger("events", 30));
    }

    public void save(String owner, int texts, int events) {
        if ((texts != 0 && !DAYS.contains(texts)) || !DAYS.contains(events))
            throw ApiException.badRequest("unsupported duration");
        var policy = new Document("texts", texts).append("events", events);
        users.updateOne(eq("_id", owner), set("retention", policy));
    }

    public static Date expiry(Document sender, Date start, int seconds) {
        int days = sender == null ? 0 : sender.get("retention", new Document()).getInteger("texts", 0);
        if (DAYS.contains(days)) seconds = seconds > 0 ? Math.min(seconds, days * 86400) : days * 86400;
        return seconds > 0 ? new Date(start.getTime() + seconds * 1000L) : null;
    }

    // The global 30-day TTL index also covers accounts created before this preference existed.
    @Scheduled(initialDelay = 60000, fixedDelay = 3600000)
    public void prune() {
        for (int days : new int[]{1, 7}) {
            Date before = new Date(System.currentTimeMillis() - Duration.ofDays(days).toMillis());
            try (var cursor = users.find(eq("retention.events", days))
                    .projection(new Document("_id", 1)).batchSize(100).iterator()) {
                while (cursor.hasNext()) {
                    String user = cursor.next().getString("_id");
                    activity.deleteMany(and(eq("owner", user), lt("time", before)));
                    logins.deleteMany(and(eq("owner", user), lt("at", before)));
                }
            }
        }
    }
}
