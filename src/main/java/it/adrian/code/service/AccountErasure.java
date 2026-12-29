package it.adrian.code.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.UpdateOptions;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PostRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.regex.Pattern;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.*;

/** Idempotent cleanup for standalone MongoDB as well as replica sets. A durable
 * marker blocks sign-in before cleanup. A timed lease covers interrupted requests
 * and retries of object storage operations without keeping the HTTP request open. */
@Slf4j
@Service
public class AccountErasure {
    private final MongoDatabase db;
    private final RefreshTokenService sessions;
    private final S3Client s3;
    private final String bucket;
    private final MongoCollection<Document> jobs;

    public AccountErasure(MongoDatabase db, RefreshTokenService sessions, @Nullable S3Client s3, AphroditeProperties props) {
        this.db = db;
        this.sessions = sessions;
        this.s3 = s3;
        this.bucket = props.getR2().getBucketName();
        this.jobs = db.getCollection("account_erasure");
        jobs.createIndex(Indexes.ascending("retryAt"));
        db.getCollection(USERS).createIndex(Indexes.ascending("deleting"), new IndexOptions().sparse(true));
    }

    public void erase(Document account, String confirmation) {
        String owner = account.getString("_id");
        if (!account.getString("username").equals(confirmation) || !owner.matches("[a-zA-Z0-9_-]{1,128}")) {
            throw ApiException.badRequest("confirm your username");
        }
        // Check the password version again as part of the state transition.
        if (db.getCollection(USERS).updateOne(and(eq("_id", owner), exists("deleting", false),
                        eq("hash_password", account.getString("hash_password"))),
                set("deleting", new Date())).getModifiedCount() != 1) {
            throw ApiException.forbidden("account changed");
        }
        enqueue(owner);
        clearRecords(owner);
        // Recheck after late requests finish, then remove objects in bounded batches.
        jobs.updateOne(eq("_id", owner), set("retryAt", after(60)));
    }

    private static Date after(long seconds) {
        return Date.from(Instant.now().plusSeconds(seconds));
    }

    private void enqueue(String owner) {
        jobs.updateOne(eq("_id", owner), setOnInsert("retryAt", after(120)), new UpdateOptions().upsert(true));
    }

    @Scheduled(fixedDelay = 15000L, initialDelay = 15000L)
    public void retry() {
        // Recover even when the process stopped between marking the user and enqueuing.
        for (Document user : db.getCollection(USERS).find(lt("deleting", after(-60)))
                .projection(Projections.include("_id")).limit(10)) enqueue(user.getString("_id"));
        Document job = jobs.findOneAndUpdate(lte("retryAt", new Date()), set("retryAt", after(300)),
                new FindOneAndUpdateOptions().sort(new Document("retryAt", 1)));
        if (job == null) return;
        String id = job.getString("_id");
        try {
            if (!job.containsKey("folder")) {
                clearRecords(id);
                jobs.updateOne(eq("_id", id), set("folder", 0));
            }
            purgeObjects(id, job.getInteger("folder", 0));
        } catch (RuntimeException unavailable) {
            log.warn("Account cleanup pending, retrying after lease expiry");
        }
    }

    private void purgeObjects(String id, int start) {
        List<String> folders = List.of("profile_pic", "photo", "video", "audio", "story", "secret-media");
        if (!LocalAssets.purgeBatch(db, id)) {
            jobs.updateOne(eq("_id", id), set("retryAt", new Date()));
            return;
        }
        for (int i = start; s3 != null && i < folders.size(); i++) {
            String prefix = folders.get(i) + "/" + id + "/";
            var page = s3.listObjectsV2(b -> b.bucket(bucket).prefix(prefix).maxKeys(50));
            for (var entry : page.contents()) {
                if (!entry.key().startsWith(prefix)) throw new IllegalStateException("unexpected media prefix");
                s3.deleteObject(b -> b.bucket(bucket).key(entry.key()));
            }
            if (Boolean.TRUE.equals(page.isTruncated())) {
                jobs.updateOne(eq("_id", id), combine(set("folder", i), set("retryAt", new Date())));
                return;
            }
        }
        // Retain just the retired numeric ID so a later account never inherits it.
        jobs.replaceOne(eq("_id", id), new Document("_id", id));
    }

    private void clearRecords(String id) {
        sessions.revokeAllForUser(id);
        db.getCollection("account_signins").deleteMany(eq("owner", id));
        RoomContentService.eraseUser(db, id);
        GardenSurvey.erase(db,id);
        GardenClubs.erase(db,id);
        db.getCollection(GardenPresence.COLLECTION).deleteOne(eq("_id",id));
        db.getCollection(SupportService.COLLECTION).deleteMany(eq("owner", id));
        PersonalService.eraseUser(db, id);
        db.getCollection("passkeys").deleteMany(eq("owner", id));
        db.getCollection("passkey_handles").deleteOne(eq("_id", id));
        db.getCollection("passkey_challenges").deleteMany(eq("owner", id));
        db.getCollection(PENDING_LOGINS).deleteMany(eq("user_id", id));
        db.getCollection(CHAIN_KEYS).deleteMany(eq("user_id", id));
        db.getCollection(E2E_PUBLIC_KEYS).deleteOne(eq("_id", id));
        db.getCollection(SECRET_CHAT_BACKUPS).deleteOne(eq("_id", id));
        db.getCollection(WS_SECRET_DEDUP).deleteMany(regex("_id", "^" + Pattern.quote(id + ":")));
        db.getCollection(MEDIAS).deleteMany(eq("user_id", id));
        db.getCollection(STORIES).deleteMany(eq("user_id", id));
        db.getCollection(CALLS).deleteMany(or(eq("from", id), eq("to", id)));
        db.getCollection("direct_chat_state").deleteMany(or(eq("_id.owner", id), eq("_id.peer", id)));
        db.getCollection("direct_outbox").deleteMany(or(eq("_id.owner", id), eq("peer", id)));
        db.getCollection("direct_documents").deleteMany(or(eq("from", id), eq("to", id)));
        it.adrian.code.repository.MessageRepository.eraseSealedFiles(db, id);
        db.getCollection("direct_folders").deleteOne(eq("_id", id));
        db.getCollection("direct_folders").updateMany(eq("folders.peers", id), pull("folders.$[].peers", id));
        db.getCollection("moderation_reports").deleteMany(or(eq("reporter", id), eq("author", id),
                and(eq("kind", "user"), eq("target", id))));
        var messages = db.getCollection(MESSAGES);
        messages.deleteMany(AccountArchive.messagesFor(db, id));
        messages.updateMany(eq("forwarded_from.user_id", id), unset("forwarded_from"));
        messages.updateMany(eq("reply_to.from", id), unset("reply_to"));
        messages.updateMany(eq("replies.from", id), pull("replies", new Document("from", id)));
        messages.updateMany(exists("reactions." + id), unset("reactions." + id));
        var posts = db.getCollection(PostRepository.COLLECTION);
        posts.deleteMany(or(eq("author_id", id), eq("reposted_from.author_id", id)));
        posts.updateMany(eq("likes", id), pull("likes", id));
        posts.updateMany(eq("comments.author_id", id), pull("comments", new Document("author_id", id)));
        var users = db.getCollection(USERS);
        users.updateMany(or(eq("friends", id), eq("enemies", id), eq("contact_requests", id)),
                combine(pull("friends", id), pull("enemies", id), pull("contact_requests", id)));
        var exceptionFields = new java.util.ArrayList<String>();
        for (String field : it.adrian.code.util.PrivacyRules.FIELDS) {
            exceptionFields.add("privacy.allow_" + field);
            exceptionFields.add("privacy.deny_" + field);
        }
        users.updateMany(or(exceptionFields.stream().map(field -> eq(field, id)).toList()),
                combine(exceptionFields.stream().map(field -> pull(field, id)).toList()));
        clearMemberships(id);
        Document account = users.find(and(eq("_id", id), exists("deleting")))
                .projection(Projections.include("username", "number")).first();
        if (account != null) {
            db.getCollection(PENDING_REGISTRATIONS).deleteMany(and(
                    eq("username", account.getString("username")), eq("number", account.getString("number"))));
        }
        users.deleteOne(and(eq("_id", id), exists("deleting")));
    }

    private void clearMemberships(String id) {
        var rooms = db.getCollection(GROUPS);
        var video = db.getCollection("room_video");
        video.updateMany(eq("peers.user", id), pull("peers", new Document("user", id)));
        // Transfer owned conversations to a remaining participant. Only empty
        // conversations are removed, with their own typed group history.
        for (var room : rooms.find(eq("owner_id", id)).projection(Projections.include("members"))) {
            String roomId = room.getString("_id");
            List<String> members = room.getList("members", String.class, List.of());
            String next = members.stream().filter(member -> !member.equals(id)).findFirst().orElse(null);
            var expected = and(eq("_id", roomId), eq("owner_id", id), eq("members", members));
            if (next != null) {
                if (rooms.updateOne(expected, combine(set("owner_id", next), addToSet("writers", next)))
                        .getModifiedCount() != 1) throw new IllegalStateException("membership changed");
            } else {
                if (rooms.deleteOne(expected).getDeletedCount() != 1) throw new IllegalStateException("membership changed");
                db.getCollection(MESSAGES).deleteMany(eq("group_id", roomId));
                RoomContentService.eraseRoom(db, roomId);
                video.deleteOne(eq("_id", roomId));
            }
        }
        rooms.updateMany(or(eq("members", id), eq("writers", id)), combine(pull("members", id), pull("writers", id)));
    }
}
