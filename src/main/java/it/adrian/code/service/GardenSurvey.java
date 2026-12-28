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
        if (day == 0 || row.containsKey("answered"+day)) return null;
        Set<String> candidates = new HashSet<>();
        if (day == 7) {
            for (var room : rooms.find(and(eq("garden.attended",me), ne("garden.cancelled",true),
                    gt("garden.end",since),lte("garden.start",since+7*DAY)))
                    .projection(include("garden.attended"))) {
                candidates.addAll(ids(room.get("garden",Document.class),"attended"));
            }
        } else candidates.addAll(ids(row,"wave7"));
        candidates.remove(me);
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
        if (question == null || answer.day() != question.day() || answer.people() == null ||
                answer.people().size() > question.people().size() ||
                !question.people().stream().map(Choice::id).toList().containsAll(answer.people()))
            throw ApiException.badRequest("invalid survey response");
        var selected = answer.people().stream().distinct().toList();
        String key = "answered"+question.day();
        if (study.updateOne(and(eq("_id",me),exists(key,false)),
                combine(set(key,true),set("wave"+question.day(),selected))).getModifiedCount() == 0)
            throw ApiException.badRequest("response already recorded");
        if (answer.day() == 30) count(me,selected);
    }

    // The second of a pair to submit discovers the match. The boolean counts each person once.
    private void count(String me, List<String> selected) {
        if (selected.isEmpty()) return;
        var ids = new HashSet<String>();
        for (var match : study.find(and(in("_id",selected),eq("wave7",me),eq("wave30",me)))
                .projection(include("_id"))) ids.add(match.getString("_id"));
        if (!ids.isEmpty()) {
            ids.add(me);
            study.updateMany(in("_id",ids),set("matched",true));
        }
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
        // Allow peers enrolled up to a week apart to finish the second seven-day window.
        var expired = and(lte("since",now-44*DAY),or(exists("wave7"),exists("wave30")));
        for (var row : study.find(expired)) {
            String id = row.getString("_id");
            count(id, ids(row,"wave30"));
            study.updateOne(eq("_id",id),combine(unset("wave7"),unset("wave30")));
        }
    }

    static void erase(MongoDatabase db, String id) {
        var entries = db.getCollection(STUDY);
        entries.deleteOne(eq("_id",id));
        entries.updateMany(or(eq("wave7",id),eq("wave30",id)),combine(pull("wave7",id),pull("wave30",id)));
        db.getCollection(GROUPS).updateMany(exists("garden"),
                combine(pull("garden.remind",id),pull("garden.attended",id),pull("garden.removed",id)));
    }
}
