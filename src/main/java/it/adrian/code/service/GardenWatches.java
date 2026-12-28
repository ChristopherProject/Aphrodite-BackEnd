package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.bson.types.ObjectId;

import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.set;
import static it.adrian.code.repository.CollectionNames.*;
import static it.adrian.code.service.GardenService.*;

/** Private, one-shot notifications. Watches never confer membership, priority or writing rights. */
final class GardenWatches {
    static final String COLLECTION = "garden_watches";
    static final String KIND = "gardenAvailable";
    private final MongoCollection<Document> watches, rooms, users, activity;

    GardenWatches(MongoDatabase db) {
        watches = db.getCollection(COLLECTION);
        rooms = db.getCollection(GROUPS);
        users = db.getCollection(USERS);
        activity = db.getCollection("activity");
        watches.createIndex(Indexes.ascending("expires"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        watches.createIndex(Indexes.ascending("owner","room"));
        watches.createIndex(Indexes.ascending("room"));
    }

    static Date midnight(long now, String zone) {
        if (zone != null && zone.length() <= 80) try {
            var local = Instant.ofEpochMilli(now).atZone(ZoneId.of(zone));
            return Date.from(local.toLocalDate().plusDays(1).atStartOfDay(local.getZone()).toInstant());
        } catch (DateTimeException ignored) { }
        throw ApiException.badRequest("invalid time zone");
    }

    private static Document key(String me, String room) {
        return new Document("owner", me).append("room", room);
    }

    void save(String me, String room, boolean solo, String topic, String area, Date expires) {
        var row = key(me,room).append("solo",solo).append("topic",topic).append("area",area)
                .append("expires",expires).append("armedAt",new Date()).append("version",new ObjectId());
        watches.replaceOne(eq("_id",key(me,room)),row,new ReplaceOptions().upsert(true));
    }

    void clear(String me, String room) {
        watches.deleteOne(eq("_id",key(me,room)));
        if (!room.isEmpty()) activity.deleteOne(and(eq("owner",me),eq("room",room),eq("kind",KIND)));
    }

    void cancel(String room) {
        watches.deleteMany(eq("room",room));
        activity.deleteMany(and(eq("room",room),eq("kind",KIND)));
    }

    Map<String, Document> mine(String me, long now) {
        var result = new HashMap<String,Document>();
        for (var row : watches.find(and(eq("owner",me),gt("expires",new Date(now)))))
            result.put(row.getString("room"),row);
        return result;
    }

    static boolean visible(Document row, String me, Map<String,Document> profiles, long now) {
        if (row == null) return false;
        var data = row.get("garden",Document.class);
        var members = ids(row,"members");
        if (data == null || data.getBoolean("cancelled",false) || data.getLong("end") <= now
                || members.contains(me) || ids(data,"removed").contains(me)) return false;
        for (String id : members) if (blocked(profiles.get(me),profiles.get(id))) return false;
        return true;
    }

    static boolean available(Document row, boolean solo) {
        var data = row.get("garden",Document.class);
        var members = ids(row,"members");
        int free = data.getInteger("capacity") - members.size();
        return free > 0 && (solo || soloRemaining(data,members,free) < free);
    }

    private static boolean matches(Document watch, Document room, Map<String,Document> profiles, long now) {
        if (!visible(room,watch.getString("owner"),profiles,now) || !available(room,watch.getBoolean("solo"))) return false;
        var data = room.get("garden",Document.class);
        String topic = watch.getString("topic"), area = watch.getString("area");
        return data.getLong("start") < watch.getDate("expires").getTime()
                && (topic.isEmpty() || topic.equals(data.getString("interest")))
                && (area.isEmpty() || area.equals(data.get("area","online")));
    }

    @FunctionalInterface
    interface Delivery {
        void send(Document room, String user, Date armedAt);
    }

    // One batch of event and account reads per tick, including seats released by moderation,
    // group departures and account deletion outside the Garden booking controller.
    void dispatch(long now, Delivery notify) {
        var ready = or(exists("processingUntil",false),lte("processingUntil",now));
        var pending = watches.find(and(gt("expires",new Date(now)),ready)).into(new ArrayList<>());
        if (pending.isEmpty()) return;
        var ids = new HashSet<String>();
        var members = new HashSet<String>();
        long until = 0;
        for (var row : pending) {
            members.add(row.getString("owner"));
            if (row.getString("room").isEmpty()) until = Math.max(until,row.getDate("expires").getTime());
            else ids.add(row.getString("room"));
        }
        var dates = new LinkedHashMap<String,Document>();
        var query = and(gt("garden.end",now),ne("garden.cancelled",true),
                or(in("_id",ids),lt("garden.start",until)));
        for (var room : rooms.find(query).sort(Indexes.ascending("garden.start","_id"))
                .projection(include("owner_id","members","garden"))) {
            dates.put(room.getString("_id"),room);
            members.addAll(ids(room,"members"));
        }
        var people = profiles(users,members);
        var sent = new HashSet<Document>();
        for (var watch : pending) {
            String id = watch.getString("room"), me = watch.getString("owner");
            var room = id.isEmpty() ? dates.values().stream().filter(r -> matches(watch,r,people,now))
                    .findFirst().orElse(null) : dates.get(id);
            var current = and(eq("_id",watch.get("_id")),eq("version",watch.get("version")));
            if (!id.isEmpty() && !visible(room,me,people,now)) {
                watches.deleteOne(current);
                continue;
            }
            if (room == null || !matches(watch,room,people,now)) continue;
            // A cancellation or a changed preference wins over a stale scan.
            // A lease allows the next scan to retry a failed write after a restart.
            // The activity upsert also deduplicates an interrupted delivery.
            if (watches.updateOne(and(current,ready),set("processingUntil",now+60_000L)).getMatchedCount() == 1) {
                if (sent.add(key(me,room.getString("_id")))) notify.send(room,me,watch.getDate("armedAt"));
                watches.deleteOne(current);
            }
        }
    }

    private static Map<String,Document> profiles(MongoCollection<Document> users, Set<String> ids) {
        var result = new HashMap<String,Document>();
        for (var user : users.find(and(in("_id",ids),ne("banned",true),exists("deleting",false)))
                .projection(include("enemies"))) result.put(user.getString("_id"),user);
        return result;
    }

    // Availability is the only non-member alert. Recheck visibility at read time, even
    // when the user has since blocked someone other than the organizer.
    static Set<String> visibleAlerts(MongoDatabase db, String me, List<Document> alerts) {
        var wanted = new HashMap<String,String>();
        for (var alert : alerts) if (KIND.equals(alert.getString("kind")))
            wanted.put(alert.getString("room"),alert.getString("actor"));
        if (wanted.isEmpty()) return Set.of();
        var rows = db.getCollection(GROUPS).find(in("_id",wanted.keySet()))
                .projection(include("members","garden","owner_id")).into(new ArrayList<>());
        var members = new HashSet<String>();
        members.add(me);
        for (var room : rows) members.addAll(ids(room,"members"));
        var people = profiles(db.getCollection(USERS),members);
        var result = new HashSet<String>();
        for (var room : rows) if (Objects.equals(wanted.get(room.getString("_id")),room.getString("owner_id"))
                && visible(room,me,people,System.currentTimeMillis()))
            result.add(room.getString("_id"));
        return result;
    }
}
