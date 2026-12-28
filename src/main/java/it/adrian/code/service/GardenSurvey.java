package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.UpdateOptions;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.*;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.*;
import static it.adrian.code.service.GardenService.*;

/** Optional two-wave follow-up. No reads from messages, calls or contact requests. */
@Service
public class GardenSurvey {
    static final String STUDY = "garden_study";
    private final MongoCollection<Document> study, rooms, users;
    public record Choice(String id, String username) {}
    public record Question(int day, List<Choice> people, boolean answered) {}
    public record Answer(int day, List<String> people) {}
    public record Totals(long enrolled, long mature, long both, long mutual) {}

    private final GardenInvitations invites;

    public GardenSurvey(MongoDatabase db, GardenInvitations invites) {
        this.invites = invites;
        study = db.getCollection(STUDY);
        users = db.getCollection(USERS);
        rooms = db.getCollection(GROUPS);
        study.createIndex(Indexes.ascending("since"));
    }

    public void enroll(String id, long now) {
        study.updateOne(eq("_id",id), combine(setOnInsert("since",now),
                setOnInsert("invited",invites.active())), new UpdateOptions().upsert(true));
    }

    public Question question(String me, long now) {
        var row = study.find(eq("_id",me)).first();
        if (row == null) {
            // Existing accounts enter the pilot on their first visit.
            if (!invites.active()) enroll(me,now);
            return null;
        }
        if (invites.active() && !row.getBoolean("invited",false)) return null;
        long since = row.getLong("since");
        int day = now >= since+7*DAY && now < since+14*DAY ? 7 :
                now >= since+30*DAY && now < since+37*DAY ? 30 : 0;
        if (day == 0 || row.containsKey("answered"+day) || (day == 30 && !row.getBoolean("answered7",false)))
            return null;
        Set<String> candidates = new HashSet<>();
        if (day == 7) {
            for (var room : rooms.find(and(eq("garden.attended",me), ne("garden.cancelled",true),
                    gt("garden.end",since),lte("garden.start",since+7*DAY)))
                    .projection(include("garden.attended"))) {
                candidates.addAll(ids(room.get("garden",Document.class),"attended"));
            }
        } else candidates.addAll(ids(row,"wave7"));
        candidates.remove(me);
        // Existing hosts and moderators can attend the same event without entering the pilot.
        if (invites.active() && !candidates.isEmpty()) {
            var invited = study.find(and(in("_id",candidates),eq("invited",true)))
                    .projection(include("_id")).map(d -> d.getString("_id")).into(new HashSet<String>());
            candidates.retainAll(invited);
        }
        var self = users.find(eq("_id",me)).projection(include("enemies")).first();
        var choices = new ArrayList<Choice>();
        for (var peer : users.find(and(in("_id",candidates),ne("banned",true),exists("deleting",false)))
                .projection(include("username","enemies")).sort(Indexes.ascending("username"))) {
            if (!blocked(self,peer)) choices.add(new Choice(peer.getString("_id"),peer.getString("username")));
        }
        return new Question(day,choices,false);
    }

    public void answer(String me, Answer answer, long now) {
        var question = question(me, now);
        if (question == null || answer == null || answer.day() != question.day() || answer.people() == null ||
                answer.people().size() > question.people().size() ||
                !question.people().stream().map(Choice::id).toList().containsAll(answer.people()))
            throw ApiException.badRequest("invalid survey response");
        var selected = answer.people().stream().distinct().toList();
        String key = "answered"+question.day();
        // Day 30 can only select from this person's day-7 choices. Keep that intersection
        // in place of the first list, including when the participant replies "nobody".
        var choices = answer.day() == 7 ? set("wave7",selected) : combine(unset("wave7"),set("wave30",selected));
        if (study.updateOne(and(eq("_id",me),exists(key,false)),
                combine(set(key,true),choices)).getModifiedCount() == 0)
            throw ApiException.badRequest("response already recorded");
        if (answer.day() == 30) settle(me,selected,now);
    }

    // Both sides must select each other twice. Persist idempotent flags before
    // discarding nominations so the hourly task can resume an interrupted write.
    private void settle(String me, List<String> selected, long now) {
        var pending = new HashSet<String>();
        var matched = new HashSet<String>();
        for (var peer : study.find(and(in("_id",selected),eq("answered7",true)))
                .projection(include("since","answered30","wave30"))) {
            if (peer.getBoolean("answered30",false)) {
                if (ids(peer,"wave30").contains(me)) matched.add(peer.getString("_id"));
            } else if (now < peer.getLong("since") + 37*DAY) {
                pending.add(peer.getString("_id"));
            }
        }
        if (!matched.isEmpty()) {
            matched.add(me);
            study.updateMany(in("_id",matched),set("matched",true));
        }
        // A pending peer may submit between our read and cleanup. Leave both sides
        // untouched for that pair. The later submitter will complete the comparison.
        var resolved = selected.stream().filter(id -> !pending.contains(id)).toList();
        if (!resolved.isEmpty()) study.updateOne(eq("_id",me),pullAll("wave30",resolved));
        study.updateMany(and(eq("wave30",me),nin("_id",pending)),pull("wave30",me));
    }

    public Totals totals() {
        var cohort = invites.active() ? eq("invited",true) : exists("since");
        return new Totals(study.countDocuments(cohort),
                study.countDocuments(and(cohort,lte("since",System.currentTimeMillis()-30*DAY))),
                study.countDocuments(and(cohort,eq("answered7",true),eq("answered30",true))),
                study.countDocuments(and(cohort,eq("matched",true))));
    }

    @Scheduled(fixedDelay = 3600000)
    public void prune() { prune(System.currentTimeMillis()); }

    void prune(long now) {
        study.updateMany(and(exists("wave7"),or(eq("answered30",true),lte("since",now-37*DAY))),unset("wave7"));
        for (var row : study.find(exists("wave30.0")).projection(include("wave30")))
            settle(row.getString("_id"),ids(row,"wave30"),now);
        study.updateMany(size("wave30",0),unset("wave30"));
    }

    static void erase(MongoDatabase db, String id) {
        db.getCollection(GardenWatches.COLLECTION).deleteMany(eq("owner",id));
        var entries = db.getCollection(STUDY);
        entries.deleteOne(eq("_id",id));
        entries.updateMany(or(eq("wave7",id),eq("wave30",id)),combine(pull("wave7",id),pull("wave30",id)));
        db.getCollection(GROUPS).updateMany(exists("garden"),
                combine(pull("garden.remind",id),pull("garden.attended",id),pull("garden.removed",id),
                        pull("garden.solo",id)));
    }
}
