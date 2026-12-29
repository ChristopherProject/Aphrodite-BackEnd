package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import it.adrian.code.util.PrivacyRules;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.USERS;
import static it.adrian.code.service.GardenService.blocked;
import static it.adrian.code.service.GardenService.ids;

/** An explicit offer to meet, separate from online activity and private seat alerts. */
@Service
public class GardenPresence {
    static final String COLLECTION = "garden_presence";
    private final MongoCollection<Document> users, offers;
    private final RestrictionService restrictions;

    public GardenPresence(MongoDatabase db, RestrictionService restrictions) {
        this.users = db.getCollection(USERS);
        this.offers = db.getCollection(COLLECTION);
        this.restrictions = restrictions;
        offers.createIndex(Indexes.ascending("expires"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
    }

    public record Offer(Boolean enabled, String zone) {}
    public record Contact(String id, String username) {}
    public record Tonight(long expires, List<Contact> contacts) {}
    public record Card(String making, String learning, String ask, String audience) {}
    private static final Card EMPTY = new Card("", "", "", "friends");

    private static Bson active(Bson filter) {
        return and(filter, ne("banned", true), exists("deleting", false));
    }

    private Document viewer(String me) {
        Document self = users.find(active(eq("_id", me))).projection(include("friends", "enemies")).first();
        if (self == null) throw ApiException.notFound("account unavailable");
        return self;
    }

    public void share(String me, Offer offer, long now) {
        if (offer == null || offer.enabled() == null) throw ApiException.badRequest("choose availability");
        if (!offer.enabled()) {
            offers.deleteOne(eq("_id", me));
            return;
        }
        viewer(me);
        restrictions.assertAllowed(me, RestrictionService.RESTRICT_POST);
        Date until = GardenWatches.midnight(now, offer.zone());
        offers.replaceOne(eq("_id", me), new Document("_id", me).append("expires", until),
                new ReplaceOptions().upsert(true));
    }

    public Tonight tonight(String me, long now) {
        Document self = viewer(me);
        var eligible = new LinkedHashSet<>(ids(self, "friends"));
        eligible.removeAll(ids(self, "enemies"));
        eligible.add(me);
        var available = new ArrayList<String>();
        long expires = 0;
        // Enforce expiration on read even if the Mongo TTL sweep hasn't run yet.
        for (var row : offers.find(and(in("_id", eligible), gt("expires", new Date(now))))) {
            String id = row.getString("_id");
            if (me.equals(id)) expires = row.getDate("expires").getTime();
            else available.add(id);
        }
        var contacts = new ArrayList<Contact>();
        if (!available.isEmpty()) {
            var mutual = and(in("_id", available), eq("friends", me), ne("enemies", me));
            for (var peer : users.find(active(mutual)).projection(include("username", "privacy"))
                    .sort(Indexes.ascending("username", "_id"))) {
                if (PrivacyRules.allows(peer.get("privacy", new Document()), "online", me, true))
                    contacts.add(new Contact(peer.getString("_id"), peer.getString("username")));
            }
        }
        return new Tonight(expires, contacts);
    }

    public Card card(String me, String peer) {
        Document self = viewer(me);
        Document other = users.find(active(eq("_id", peer)))
                .projection(include("garden_card", "friends", "enemies", "privacy")).first();
        if (blocked(self, other)) throw ApiException.notFound("profile unavailable");
        Document data = other.get("garden_card", Document.class);
        if (data == null) return EMPTY;
        String audience = data.getString("audience");
        if (!me.equals(peer)) {
            boolean mutual = ids(self, "friends").contains(peer) && ids(other, "friends").contains(me);
            if ((!mutual && !"everyone".equals(audience))
                    || !PrivacyRules.allows(other.get("privacy", new Document()), "discovery", me, mutual))
                return EMPTY;
            // Do not publish the owner's audience choice.
            audience = "";
        }
        return new Card(data.getString("making"), data.getString("learning"), data.getString("ask"), audience);
    }

    private static String prompt(String value) {
        if (value == null || value.length() > 120 || value.chars().anyMatch(Character::isISOControl))
            throw ApiException.badRequest("invalid profile answer");
        return value.strip();
    }

    public Card save(String me, Card card) {
        if (card == null || !("friends".equals(card.audience()) || "everyone".equals(card.audience())))
            throw ApiException.badRequest("invalid audience");
        String making = prompt(card.making()), learning = prompt(card.learning()), ask = prompt(card.ask());
        boolean clear = making.isEmpty() && learning.isEmpty() && ask.isEmpty();
        if (!clear) restrictions.assertAllowed(me, RestrictionService.RESTRICT_POST);
        var values = new Document("making", making).append("learning", learning)
                .append("ask", ask).append("audience", card.audience());
        if (users.updateOne(active(eq("_id", me)), clear ? unset("garden_card") : set("garden_card", values))
                .getMatchedCount() == 0) throw ApiException.notFound("profile unavailable");
        return clear ? EMPTY : new Card(making, learning, ask, card.audience());
    }
}
