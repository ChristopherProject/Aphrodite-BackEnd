package it.adrian.code.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class LocalAssetsIntegrationTest {
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10};
    private MongoClient client;
    private MongoDatabase db;
    private MessageRepository messages;
    private LocalAssets assets;
    private MediaService media;
    private StorageService storage;
    private CryptoService crypto;

    @BeforeEach
    void prepare() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_assets_" + UUID.randomUUID());
        var props = new AphroditeProperties();
        props.setStorage(AphroditeProperties.Storage.GRIDFS);
        props.getJwt().setSecret("test-only-media-storage-32-bytes");
        var users = new UserRepository(db);
        var events = mock(RealtimeNotifier.class);
        var social = new SocialService(users, mock(UserService.class), events);
        var privacy = new PrivacyService(users, social);
        assets = new LocalAssets(db, privacy, social);
        storage = new StorageService(null, props, assets);
        var beans = new DefaultListableBeanFactory();
        crypto = new CryptoService(props);
        beans.registerSingleton("crypto", new MessageCryptoService(crypto));
        messages = new MessageRepository(db, beans.getBeanProvider(MessageCryptoService.class), new GroupRepository(db));
        media = new MediaService(storage, messages, events, privacy, mock(RestrictionService.class));
        for (String id : List.of("a", "b", "c")) {
            db.getCollection("userData").insertOne(new Document("_id", id).append("username", id)
                    .append("number", "fixture" + id).append("friends", List.of("a", "b", "c")));
        }
    }

    @AfterEach
    void cleanup() {
        try {
            if (db != null) db.drop();
        } finally {
            if (client != null) client.close();
        }
    }

    private byte[] read(String user, String path) throws IOException {
        try (var stream = assets.read(user, path.substring(LocalAssets.PREFIX.length())).bytes().getInputStream()) {
            return stream.readAllBytes();
        }
    }

    @Test
    void localDirectAttachmentsFollowTheLiveMessageAndExplicitForwards() throws IOException {
        var item = media.sendAttachment(new ByteArrayInputStream(PNG), "a", "b", "image/png");
        String url = item.url();
        assertTrue(url.startsWith(LocalAssets.PREFIX));
        assertArrayEquals(PNG, read("b", url));
        assertArrayEquals(PNG, read("a", url));
        assertThrows(ApiException.class, () -> read("c", url));
        messages.insertMessage("c", "a", url, "2026-01-01 10:00:00");
        assertThrows(ApiException.class, () -> read("c", url));
        String copy = messages.insertForwarded("b", "c", url, "2026-01-01 10:00:00",
                new Document("message_id", item.messageId()));
        assertArrayEquals(PNG, read("c", url));
        messages.updateContent(copy, "replacement");
        assertThrows(ApiException.class, () -> read("c", url));
        messages.delete(item.messageId());
        assertThrows(ApiException.class, () -> read("b", url));
        db.getCollection("local_assets.files").updateMany(new Document(), set("metadata.checkAt", new Date(0)));
        assets.sweep();
        assertEquals(0, db.getCollection("local_assets.chunks").countDocuments());
    }

    @Test
    void privateAvatarsRespectLivePrivacyAndReplacement() throws IOException {
        String path = media.uploadProfilePhoto(new ByteArrayInputStream(PNG), "a", "image/png");
        var accounts = db.getCollection("userData");
        accounts.updateOne(eq("_id", "a"), set("profile_pic", path));
        assertArrayEquals(PNG, read("b", path));
        accounts.updateOne(eq("_id", "a"), set("privacy.avatar", "nobody"));
        assertThrows(ApiException.class, () -> read("b", path));
        assertArrayEquals(PNG, read("a", path));
        accounts.updateOne(eq("_id", "a"), set("profile_pic", ""));
        assertThrows(ApiException.class, () -> read("a", path));
    }

    @Test
    void encryptedBytesRequireAnAuthorizedPeerAndArePurgedOnErasure() throws IOException {
        byte[] ciphertext = new byte[500000];
        ciphertext[499999] = 9;
        var path = storage.uploadEncrypted(ciphertext, "a", "b");
        assertArrayEquals(ciphertext, read("a", path));
        assertArrayEquals(ciphertext, read("b", path));
        assertThrows(ApiException.class, () -> read("c", path));
        db.getCollection("userData").updateOne(eq("_id", "b"), set("enemies", List.of("a")));
        assertThrows(ApiException.class, () -> read("b", path));
        assertTrue(LocalAssets.purgeBatch(db, "b"));
        assertEquals(0, db.getCollection("local_assets.files").countDocuments());
        assertEquals(0, db.getCollection("local_assets.chunks").countDocuments());
    }

    @Test
    void offlineImportValidatesOwnershipAndIsRestartable(@org.junit.jupiter.api.io.TempDir Path files) throws IOException {
        String base = "https://media.example.org/";
        String pngKey = "photo/a/" + UUID.randomUUID() + ".png";
        String avatarKey = "profile_pic/a/" + UUID.randomUUID() + ".png";
        for (String key : List.of(pngKey, avatarKey)) {
            Files.createDirectories(files.resolve(key).getParent());
            Files.write(files.resolve(key), PNG);
        }
        var accounts = db.getCollection("userData");
        accounts.updateOne(eq("_id", "a"), set("profile_pic", base + avatarKey));
        String message = messages.insertMessage("a", "b", base + pngKey, "2026-01-01 10:00:00");
        String unrelated = messages.insertMessage("c", "b", base + pngKey, "2026-01-01 10:00:00");
        db.getCollection("groups").insertOne(new Document("_id", "b"));
        db.getCollection("messages").insertOne(new Document("_id", "old-room")
                .append("from", "a").append("to", "b").append("message", base + pngKey));
        var importer = new LegacyMediaImport(db, crypto, files, base);
        assertEquals(2, importer.run());
        assertEquals(0, importer.run());
        String path = messages.findById(message).orElseThrow().getString("message");
        assertArrayEquals(PNG, read("b", path));
        assertArrayEquals(PNG, read("a", accounts.find(eq("_id", "a")).first().getString("profile_pic")));
        assertEquals(base + pngKey, messages.findById(unrelated).orElseThrow().getString("message"));
        assertFalse(db.getCollection("messages").find(eq("_id", "old-room")).first().containsKey("asset_path"));
        assertTrue(Files.exists(files.resolve(pngKey)));
    }

    @Test
    void feedAndStickerReferencesAreCheckedAtReadTime() throws IOException {
        String feed = media.uploadStoryMedia(new ByteArrayInputStream(PNG), "a", "image/png").mediaUrl();
        String sticker = storage.upload(PNG, "stickers", "png", "image/png", "stickers");
        assertThrows(ApiException.class, () -> read("b", feed));
        assertThrows(ApiException.class, () -> read("a", sticker));
        db.getCollection("posts").insertOne(new Document("media_url", feed));
        db.getCollection("stickers").insertOne(new Document("image_url", sticker));
        assertArrayEquals(PNG, read("b", feed));
        assertArrayEquals(PNG, read("a", sticker));
    }
}
