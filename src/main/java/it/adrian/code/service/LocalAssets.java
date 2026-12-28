package it.adrian.code.service;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.gridfs.GridFSBucket;
import com.mongodb.client.gridfs.GridFSBuckets;
import com.mongodb.client.gridfs.model.GridFSFile;
import com.mongodb.client.gridfs.model.GridFSUploadOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Updates;
import it.adrian.code.repository.PostRepository;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.mongodb.client.model.Filters.*;
import static it.adrian.code.repository.CollectionNames.*;

/** Private GridFS media. Possession of a URL never grants access. */
@Service
public class LocalAssets {
    private static final String BUCKET = "local_assets";
    private static final String FILES = BUCKET + ".files";
    public static final String PREFIX = "/web/assets/";
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("jpeg", "image/jpeg"), Map.entry("jpg", "image/jpeg"), Map.entry("png", "image/png"),
            Map.entry("gif", "image/gif"), Map.entry("webp", "image/webp"), Map.entry("mp4", "video/mp4"),
            Map.entry("webm", "audio/webm"), Map.entry("ogg", "audio/ogg"), Map.entry("mp3", "audio/mpeg"),
            Map.entry("m4a", "audio/mp4"), Map.entry("enc", "application/octet-stream"));

    private final MongoDatabase db;
    private final GridFSBucket bucket;
    private final PrivacyService privacy;
    private final SocialService social;

    public LocalAssets(MongoDatabase db, PrivacyService privacy, SocialService social) {
        this.db = db;
        this.bucket = GridFSBuckets.create(db, BUCKET);
        this.privacy = privacy;
        this.social = social;
        db.getCollection(FILES).createIndex(Indexes.ascending("metadata.owner"));
        db.getCollection(FILES).createIndex(Indexes.ascending("metadata.peer"));
        db.getCollection(FILES).createIndex(Indexes.ascending("metadata.checkAt"));
        db.getCollection(PostRepository.COLLECTION).createIndex(Indexes.ascending("media_url"));
        db.getCollection(PostRepository.COLLECTION).createIndex(Indexes.ascending("reposted_from.media_url"));
    }

    public String store(byte[] data, String owner, String ext, String contentType, String kind, String peer) {
        return write(bucket, data, owner, ext, contentType, kind, peer);
    }

    static String importObject(MongoDatabase db, byte[] data, String owner, String ext, String kind) {
        String type = TYPES.get(ext);
        if (type == null || "enc".equals(ext)) throw ApiException.badRequest("unsupported import type");
        it.adrian.code.util.MediaMagicValidator.assertMatches(data, type);
        return write(GridFSBuckets.create(db, BUCKET), data, owner, ext, type, kind, null);
    }

    private static String write(GridFSBucket bucket, byte[] data, String owner, String ext, String contentType,
                                String kind, String peer) {
        String type = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if ("image/jpg".equals(type)) type = "image/jpeg";
        if (!type.equals(TYPES.get(ext)) || data.length == 0 || data.length > 50 * 1024 * 1024)
            throw ApiException.badRequest("unsupported media");
        String name = UUID.randomUUID() + "." + ext;
        Document metadata = new Document("kind", kind).append("owner", owner).append("mime", type);
        if ("secret-media".equals(kind)) {
            if (peer == null || peer.isBlank() || !"enc".equals(ext)) throw ApiException.badRequest("missing peer");
            metadata.append("peer", peer);
        } else {
            // Let the associated post/message commit before checking for abandoned files.
            metadata.append("checkAt", nextCheck());
        }
        bucket.uploadFromStream(name, new ByteArrayInputStream(data), new GridFSUploadOptions().metadata(metadata));
        return PREFIX + name;
    }

    public record Media(Resource bytes, String type) {}

    /** Spring's resource converter streams chunks and handles range reads for audio and video. */
    public Media read(String actor, String name) {
        GridFSFile file = bucket.find(eq("filename", name)).first();
        if (file == null || file.getMetadata() == null || !visible(file, actor))
            throw ApiException.notFound("media unavailable");
        return new Media(new AbstractResource() {
            @Override public String getDescription() { return "Private attachment"; }
            @Override public long contentLength() { return file.getLength(); }
            @Override public InputStream getInputStream() { return bucket.openDownloadStream(file.getObjectId()); }
        }, file.getMetadata().getString("mime"));
    }

    private boolean visible(GridFSFile file, String actor) {
        var meta = file.getMetadata();
        String owner = meta.getString("owner");
        String kind = meta.getString("kind");
        if ("stickers".equals(kind) || "system-icons".equals(kind)) return referenced(file, actor);
        if (!actor.equals(owner) && social.eitherBlocked(actor, owner)) return false;
        if ("profile_pic".equals(kind) && !privacy.canSee(owner, actor, PrivacyService.FIELD_AVATAR)) return false;
        if ("secret-media".equals(kind)) {
            String peer = meta.getString("peer");
            return actor.equals(owner) || (actor.equals(peer) && social.areFriends(owner, peer));
        }
        return referenced(file, actor);
    }

    private boolean referenced(GridFSFile file, String viewer) {
        String path = PREFIX + file.getFilename();
        String owner = file.getMetadata().getString("owner");
        return switch (file.getMetadata().getString("kind")) {
            case "profile_pic" -> existsIn(USERS, and(eq("_id", owner), eq("profile_pic", path), exists("deleting", false)));
            case "story" -> existsIn(PostRepository.COLLECTION, or(eq("media_url", path), eq("reposted_from.media_url", path)));
            case "stickers" -> existsIn(STICKERS, eq("image_url", path));
            case "system-icons" -> existsIn(SYSTEM_ICONS, eq("image_url", path));
            case "photo", "video", "audio" -> {
                Bson live = and(eq("asset_path", path), eq("group_id", null),
                        or(exists("expires_at", false), gt("expires_at", new Date())));
                yield existsIn(MESSAGES, viewer == null ? live : and(live, or(eq("from", viewer), eq("to", viewer))));
            }
            default -> false;
        };
    }

    private boolean existsIn(String collection, Bson condition) {
        return db.getCollection(collection).find(condition).projection(Projections.include("_id")).first() != null;
    }

    private static Date nextCheck() { return Date.from(Instant.now().plusSeconds(86400)); }

    /** Replacing a profile photo or deleting a message removes read access immediately.
     * Bounded sweeps reclaim the bytes only after the last legitimate reference disappears. */
    @Scheduled(initialDelay = 60000L, fixedDelay = 30000L)
    public void sweep() {
        for (var file : bucket.find(lte("metadata.checkAt", new Date())).sort(Indexes.ascending("metadata.checkAt")).limit(50)) {
            if (referenced(file, null)) {
                db.getCollection(FILES).updateOne(eq("_id", file.getId()), Updates.set("metadata.checkAt", nextCheck()));
            } else {
                bucket.delete(file.getObjectId());
            }
        }
    }

    static boolean purgeBatch(MongoDatabase db, String owner) {
        var media = GridFSBuckets.create(db, BUCKET);
        int removed = 0;
        for (var file : media.find(or(eq("metadata.owner", owner), eq("metadata.peer", owner))).limit(50)) {
            media.delete(file.getObjectId());
            removed++;
        }
        return removed < 50;
    }
}
