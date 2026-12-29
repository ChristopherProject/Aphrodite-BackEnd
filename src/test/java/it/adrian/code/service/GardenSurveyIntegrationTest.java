package it.adrian.code.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;
import java.util.UUID;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.*;
import static it.adrian.code.service.GardenService.DAY;
import static it.adrian.code.service.GardenSurvey.STUDY;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="APHRODITE_INTEGRATION", matches="true")
class GardenSurveyIntegrationTest {
    private MongoClient client;
    private MongoDatabase db;
    private GardenSurvey survey;
    private final long start = System.currentTimeMillis() - 50*DAY;

    @BeforeEach void open() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_"+UUID.randomUUID());
        survey = new GardenSurvey(db,new GardenInvitations(db,100));
        for (String id : List.of("a","b","c","staff")) {
            db.getCollection(USERS).insertOne(new Document("_id",id).append("username",id));
            if (!id.equals("staff")) survey.enroll(id,start + (id.equals("b") ? 6*DAY : 0));
        }
        db.getCollection(GROUPS).insertOne(new Document("garden", new Document("start",start+6*DAY)
                .append("end",start+6*DAY+3_600_000L).append("attended",List.of("a","b","c","staff"))
                .append("solo",List.of("b"))));
    }

    @AfterEach void close() {
        try { db.drop(); } finally { client.close(); }
    }

    private void answer(String user, int wave, int elapsed, String... peers) {
        survey.answer(user,new GardenSurvey.Answer(wave,List.of(peers)),start+elapsed*DAY);
    }

    private Document row(String id) { return db.getCollection(STUDY).find(eq("_id",id)).first(); }

    @Test void noInvitedAccountsMeansZeroTotalsEvenWithExistingStaff() {
        db.getCollection(STUDY).deleteMany(eq("invited",true));
        new GardenSurvey(db,new GardenInvitations(db,0)).enroll("staff",start);
        assertEquals(new GardenSurvey.Totals(0,0,0,0,0,0,0,0,0,0,0),survey.totals());
    }

    @Test void countMissedResponsesOnlyAfterEachPersonalDeadlineAndOnlyOnce() {
        new GardenSurvey(db,new GardenInvitations(db,0)).enroll("staff",start);
        assertEquals(0,survey.totals(start+7*DAY-1).opened7());
        assertEquals(2,survey.totals(start+7*DAY).opened7());
        answer("a",7,7);
        answer("b",7,13);
        assertEquals(0,survey.totals(start+14*DAY-1).missed7());
        assertEquals(new GardenSurvey.Totals(3,0,0,0,3,2,2,1,0,0,0),survey.totals(start+14*DAY));
        assertEquals(0,survey.totals(start+30*DAY-1).eligible30());
        assertEquals(new GardenSurvey.Totals(3,2,0,0,3,2,3,1,1,0,0),survey.totals(start+30*DAY));
        answer("a",30,30);
        assertEquals(0,survey.totals(start+37*DAY-1).closed30());
        // c missed the first question. b can still answer the second one for six more days.
        assertEquals(new GardenSurvey.Totals(3,3,1,0,3,2,3,1,2,2,0),survey.totals(start+37*DAY));
        assertEquals(0,survey.totals(start+43*DAY-1).missed30());
        assertEquals(new GardenSurvey.Totals(3,3,1,0,3,2,3,1,2,3,1),survey.totals(start+43*DAY));
    }

    @Test void onlyPilotParticipantsAppearAndAbstainingDiffersFromAnsweringNobody() {
        assertEquals(List.of("b","c"),survey.question("a",start+7*DAY).people().stream()
                .map(GardenSurvey.Choice::id).toList());
        assertThrows(ApiException.class, () -> answer("a",7,7,"staff"));
        answer("a",7,7);
        assertTrue(survey.question("a",start+30*DAY).people().isEmpty());
        assertNull(survey.question("c",start+30*DAY));
        answer("a",30,30);
        assertEquals(new GardenSurvey.Totals(3,3,1,0,3,1,3,2,1,3,0),survey.totals());
    }

    @Test void latePeerStillHasAFullWindowAndResolvedSelectionsDisappearImmediately() {
        answer("a",7,7,"b","c");
        answer("b",7,13,"a");
        answer("a",30,30,"b","c");
        survey.prune(start+40*DAY);
        assertFalse(row("a").containsKey("wave7"));
        assertEquals(List.of("b"),row("a").getList("wave30",String.class));
        answer("b",30,42,"a");
        assertEquals(new GardenSurvey.Totals(3,3,2,2,3,2,3,1,2,3,0),survey.totals());
        assertEquals(0,db.getCollection(STUDY).countDocuments(or(exists("wave7.0"),exists("wave30.0"))));
    }

    @Test void differentPairsInTheTwoRoundsNeverCount() {
        answer("a",7,7,"b","c");
        answer("b",7,13,"a");
        answer("c",7,7,"b");
        answer("b",30,36,"a");
        assertThrows(ApiException.class, () -> answer("c",30,36,"a"));
        answer("c",30,36,"b");
        answer("a",30,36,"c");
        assertEquals(new GardenSurvey.Totals(3,3,3,0,3,3,3,0,3,3,0),survey.totals());
        assertEquals(0,db.getCollection(STUDY).countDocuments(exists("wave30.0")));
    }

    @Test void missedWindowAndAccountErasureClearBothSidesOfPendingChoices() {
        answer("a",7,7,"b","c");
        answer("b",7,13,"a");
        answer("c",7,7,"a","b");
        answer("a",30,30,"b","c");
        GardenSurvey.erase(db,"b");
        assertEquals(List.of("c"),row("a").getList("wave30",String.class));
        assertEquals(List.of("a"),row("c").getList("wave7",String.class));
        assertEquals(0,db.getCollection(GROUPS).countDocuments(eq("garden.solo","b")));
        survey.prune(start+37*DAY);
        assertEquals(0,db.getCollection(STUDY).countDocuments(or(exists("wave7"),exists("wave30"))));
        assertEquals(new GardenSurvey.Totals(2,2,1,0,2,2,2,0,2,2,1),survey.totals());
    }

    @Test void hourlyCleanupCanFinishAnInterruptedCountExactlyOnce() {
        answer("a",7,7,"b");
        answer("b",7,13,"a");
        answer("a",30,30,"b");
        db.getCollection(STUDY).updateOne(eq("_id","b"),
                combine(unset("wave7"),set("wave30",List.of("a")),set("answered30",true)));
        survey.prune(start+46*DAY);
        survey.prune(start+47*DAY);
        assertEquals(new GardenSurvey.Totals(3,3,2,2,3,2,3,1,2,3,0),survey.totals());
        assertEquals(0,db.getCollection(STUDY).countDocuments(or(exists("wave7"),exists("wave30"))));
    }
}
