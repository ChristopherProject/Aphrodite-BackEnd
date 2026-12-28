package it.adrian.code.service;

import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Projections;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PostRepository;
import org.bson.Document;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.*;

/**
 * Opt-in, offline import from a read-only export of the old media bucket.
 * Never dereference a URL from a message. Import only the application's object-key format.
 * Existing remote files are not changed. Each database write checks its original value.
 */
public final class LegacyMediaImport {
    private static final Pattern KEY = Pattern.compile(
            "([a-z_-]+)/([a-zA-Z0-9_-]{1,128})/([a-f0-9-]{36})\\.([a-z0-9]{2,5})");
    private static final int MAX_BYTES = 50 * 1024 * 1024;
    private static final Set<String> DM = Set.of("photo", "audio", "video");
    private final MongoDatabase db;
    private final CryptoService crypto;
    private final Path folder;
    private final String base;
    private int changed;

    LegacyMediaImport(MongoDatabase db, CryptoService crypto, Path root, String base) throws IOException {
        this.db = db;
        this.crypto = crypto;
        folder = root.toRealPath();
        if (base == null || !(base.startsWith("https://") || base.startsWith("http://")))
            throw new IllegalArgumentException("Expected a complete legacy media URL prefix");
        this.base = base.endsWith("/") ? base : base + "/";
    }

    public static void runOffline() {
        var env = System.getenv();
        if (!"gridfs".equals(env.get("APHRODITE_STORAGE")) || !"yes".equals(env.get("OFFLINE_IMPORT")))
            throw new IllegalStateException("Select GridFS storage and confirm OFFLINE_IMPORT=yes");
        var props = new AphroditeProperties();
        props.getJwt().setSecret(Objects.requireNonNull(env.get("APHRODITE_JWT_SECRET")));
        props.getJwt().setPreviousSecret(env.getOrDefault("APHRODITE_JWT_SECRET_PREVIOUS", ""));
        try (var client = MongoClients.create(Objects.requireNonNull(env.get("MONGO_URI")))) {
            var database = client.getDatabase(Objects.requireNonNull(env.get("MONGO_DATABASE")));
            var importer = new LegacyMediaImport(database, new CryptoService(props),
                    Path.of("/import"), env.get("LEGACY_MEDIA_BASE"));
            System.out.println("MEDIA_IMPORT_OK references=" + importer.run());
        } catch (IOException | RuntimeException e) {
            // Paths can identify users. Never print object keys, database URIs or message contents.
            throw new IllegalStateException("Media import stopped. Check database, export, keyring and read permissions.");
        }
    }

    int run() throws IOException {
        changed = 0;
        copyField(USERS, "profile_pic", "profile_pic", "_id");
        copyField(STICKERS, "image_url", "stickers", null);
        copyField(SYSTEM_ICONS, "image_url", "system-icons", null);
        copyField(PostRepository.COLLECTION, "media_url", "story", "author_id");
        copyField(PostRepository.COLLECTION, "reposted_from.media_url", "story", "reposted_from.author_id");

        var messages = db.getCollection(MESSAGES);
        var candidates = and(eq("group_id", null), exists("asset_path", false), exists("document_size", false));
        for (Document row : messages.find(candidates)
                .projection(Projections.include("message", "from", "to", "group_id", "forwarded_from")).batchSize(100)) {
            String old = row.getString("message");
            String url = old != null && old.startsWith("enc:") ? crypto.read(old.substring(4)) : old;
            if (url == null || !url.startsWith(base)) continue;
            // Old rows omit group_id. Their recipient might be a room with a coincidentally
            // identical account ID. Never turn ambiguous group content into a direct grant.
            if (!row.containsKey("group_id") && db.getCollection(GROUPS).find(eq("_id", row.getString("to")))
                    .projection(Projections.include("_id")).first() != null) continue;
            String owner = row.get("forwarded_from", new Document()).getString("user_id");
            String path = copy(url, DM, owner == null ? row.getString("from") : owner);
            if (path == null) continue;
            String encrypted = "enc:" + crypto.sign(path);
            changed += (int) messages.updateOne(and(eq("_id", row.get("_id")), eq("message", old)),
                    combine(set("message", encrypted), set("asset_path", path), inc("revision", 1L))).getModifiedCount();
        }
        return changed;
    }

    private void copyField(String name, String field, String kind, String ownerField) throws IOException {
        var rows = db.getCollection(name);
        var projection = ownerField == null ? Projections.include(field) : Projections.include(field, ownerField);
        for (Document row : rows.find(regex(field, "^" + Pattern.quote(base))).projection(projection).batchSize(100)) {
            String old = value(row, field);
            String owner = ownerField == null ? null : value(row, ownerField);
            if (ownerField != null && owner == null) continue;
            String path = copy(old, Set.of(kind), owner);
            if (path != null) {
                changed += (int) rows.updateOne(and(eq("_id", row.get("_id")), eq(field, old)),
                        set(field, path)).getModifiedCount();
            }
        }
    }

    private static String value(Document row, String name) {
        if (name.startsWith("reposted_from."))
            return row.get("reposted_from", Document.class).getString(name.substring(name.indexOf('.') + 1));
        return row.getString(name);
    }

    private String copy(String url, Set<String> kinds, String owner) throws IOException {
        if (url == null || !url.startsWith(base)) return null;
        String key = url.substring(base.length());
        var match = KEY.matcher(key);
        if (!match.matches() || !kinds.contains(match.group(1))) return null;
        if (owner != null && !owner.equals(match.group(2))) return null;
        Path file = folder.resolve(key).toRealPath();
        if (!file.startsWith(folder) || !Files.isRegularFile(file)) throw new IOException("Unexpected file");
        try (var input = Files.newInputStream(file)) {
            byte[] data = input.readNBytes(MAX_BYTES + 1);
            return LocalAssets.importObject(db, data, match.group(2), match.group(4), match.group(1));
        }
    }
}
