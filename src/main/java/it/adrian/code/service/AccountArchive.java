package it.adrian.code.service;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Projections;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PostRepository;
import it.adrian.code.util.TimeUtil;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import static com.mongodb.client.model.Filters.*;
import static it.adrian.code.repository.CollectionNames.*;

/** Stream allowlisted fields directly from Mongo cursors. The archive excludes
 * authentication state, secret chat, drafts, push endpoints and attachment bytes. */
@Service
@RequiredArgsConstructor
public class AccountArchive {
    private final MongoDatabase db;
    private final MessageCryptoService crypto;
    private final ObjectMapper json;
    private final AphroditeProperties props;

    static Document profile(Document user) {
        Document result = new Document();
        for (String key : List.of("_id", "username", "number", "recovery_email", "biography", "profile_pic",
                "last_seen", "friends", "enemies", "contact_requests", "garden_interests", "garden_intent",
                "beta_agreement", "garden_suggestions", "garden_card")) {
            if (user.containsKey(key)) result.put(key, user.get(key));
        }
        Document privacy = user.get("privacy", new Document());
        var policy = new Document();
        for (String key : it.adrian.code.util.PrivacyRules.FIELDS) {
            if (privacy.containsKey(key)) policy.put(key, privacy.getString(key));
            for (String prefix : List.of("allow_", "deny_")) {
                if (privacy.containsKey(prefix + key)) policy.put(prefix + key, privacy.getList(prefix + key, String.class));
            }
        }
        if (privacy.containsKey("relay_only")) policy.put("relay_only", privacy.getBoolean("relay_only"));
        return result.append("privacy", policy);
    }

    /** Legacy rows with an ambiguous recipient could belong to an unrelated group. */
    static Bson messagesFor(MongoDatabase db, String id) {
        boolean ambiguous = db.getCollection(GROUPS).find(eq("_id", id))
                .projection(Projections.include("_id")).first() != null;
        Bson inbox = and(eq("to", id), eq("group_id", null));
        return or(eq("from", id), ambiguous ? and(inbox, exists("group_id")) : inbox);
    }

    public void write(Document account, OutputStream output) throws IOException {
        String id = account.getString("_id");
        try (JsonGenerator out = json.getFactory().createGenerator(output)) {
            out.writeStartObject();
            out.writeNumberField("exportedAt", TimeUtil.nowSeconds());
            out.writeObjectField("profile", profile(account));
            rows(out, "messages", MESSAGES, and(messagesFor(db, id),
                    or(eq("expires_at", null), gt("expires_at", new Date()))),
                    row -> row.put("message", crypto.decrypt(row.getString("message"))),
                    "from", "to", "timestamp", "message", "group_id", "edited_at", "document_size", "expires_at");
            rows(out, "conversations", "direct_chat_state", eq("_id.owner", id), null,
                    "pinned", "muted", "archived", "read", "delivered");
            rows(out, "saved", "personal_marks", eq("owner", id), row -> {
                if (row.containsKey("note")) row.put("note", crypto.decrypt(row.getString("note")));
            }, "note", "message", "peer", "timestamp", "pin");
            rows(out, "support", SupportService.COLLECTION, and(eq("owner", id), gt("expires", new Date())), row -> {
                row.put("text", crypto.decrypt(row.getString("text")));
                if (row.containsKey("reply")) row.put("reply", crypto.decrypt(row.getString("reply")));
            }, "category", "status", "created", "expires", "text", "reply");
            rows(out, "folders", "direct_folders", eq("_id", id), null,
                    "folders.id", "folders.name", "folders.peers");
            rows(out, "calls", CALLS, or(eq("from", id), eq("to", id)), null,
                    "from", "to", "mode", "created_at", "answered_at", "updated_at", "status");
            rows(out, "groups", GROUPS, eq("members", id), null, "name", "description", "is_channel", "owner_id",
                    "garden.start", "garden.interest", "garden.duration", "garden.cancelled", "garden.area");
            rows(out, "gardenWatches", GardenWatches.COLLECTION, and(eq("owner",id),gt("expires",new Date())),
                    row -> row.remove("_id"), "room","topic","area","solo","expires");
            rows(out, "gardenPresence", GardenPresence.COLLECTION, and(eq("_id",id),gt("expires",new Date())), null, "expires");
            rows(out, "gardenClubs", GROUPS, and(eq("members", id), exists("club")),
                    row -> GardenClubs.exportMine(row,id), "club.topic", "club.open", "club.project",
                    "club.finished", "club.assignments");
            rows(out, "gardenSurvey", GardenSurvey.STUDY, eq("_id",id), null,
                    "since","answered7","answered30","wave7","wave30");
            rows(out, "posts", PostRepository.COLLECTION, eq("author_id", id), null,
                    "content", "media_url", "media_type", "created_at", "reposted_from.post_id");
            rows(out, "likes", PostRepository.COLLECTION, eq("likes", id), null, "_id");
            rows(out, "comments", PostRepository.COLLECTION, eq("comments.author_id", id), row ->
                    row.put("comments", row.getList("comments", Document.class).stream()
                            .filter(comment -> id.equals(comment.getString("author_id"))).toList()),
                    "comments.author_id", "comments.created_at", "comments.content");
            rows(out, "stories", STORIES, and(eq("user_id", id), ne("removed", true),
                    gt("created_at", TimeUtil.nowSeconds() - props.getStoryTtlSeconds())),
                    row -> row.put("media_url", StoryService.path(row.getString("_id"))),
                    "caption", "media_url", "media_type", "created_at");
            out.writeEndObject();
        }
    }

    private void rows(JsonGenerator out, String name, String collection, Bson filter,
                      Consumer<Document> prepare, String... fields) throws IOException {
        out.writeArrayFieldStart(name);
        try (var rows = db.getCollection(collection).find(filter).projection(Projections.include(fields))
                .batchSize(100).iterator()) {
            while (rows.hasNext()) {
                Document row = rows.next();
                if (prepare != null) prepare.accept(row);
                out.writeObject(row);
            }
        }
        out.writeEndArray();
    }
}
