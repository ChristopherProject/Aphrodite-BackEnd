package it.adrian.code.integration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.repository.E2ePublicKeyRepository;
import it.adrian.code.repository.SecretBackupRepository;
import it.adrian.code.service.DataRetention;
import it.adrian.code.service.MessageCryptoService;
import it.adrian.code.service.SecretChatService;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static com.mongodb.client.model.Filters.eq;
import static it.adrian.code.repository.CollectionNames.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class PrivacyLifecycleIntegrationTest {
    private MongoClient client;
    private MongoDatabase db;

    @BeforeEach
    void connect() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
    }

    @AfterEach
    void close() {
        try { if (db != null) db.drop(); }
        finally { if (client != null) client.close(); }
    }

    @Test
    void oldKeyIsOnlyUsedForExplicitImportAndPersonalSnapshotsCannotBeClobbered() {
        var keys = new E2ePublicKeyRepository(db);
        var backups = new SecretBackupRepository(db);
        var service = new SecretChatService(keys, backups, null, null, null, null);
        db.getCollection(E2E_PUBLIC_KEYS).insertOne(new Document("_id","owner").append("backup_key","legacy"));
        db.getCollection(SECRET_CHAT_BACKUPS).insertOne(new Document("_id","owner").append("version",1L));
        keys.upsert("owner", "new public key");
        assertEquals("legacy", service.legacyRecovery("owner").get("backupKey"));
        assertThrows(ApiException.class, () -> service.legacyRecovery("different"));
        String iv = Base64.getEncoder().encodeToString(new byte[12]);
        String opaque = Base64.getEncoder().encodeToString(new byte[32]);
        assertThrows(ApiException.class, () -> service.saveBackup("owner", iv, opaque, 2, 1, 1));
        assertThrows(ApiException.class, () -> service.saveBackup("owner", iv, opaque, 2, 0, 2));
        service.saveBackup("owner", iv, opaque, 2, 1, 2);
        assertFalse(keys.findByUserId("owner").orElseThrow().containsKey("backup_key"));
        assertThrows(ApiException.class, () -> service.legacyRecovery("owner"));
        assertEquals(2, service.loadBackup("owner").orElseThrow().get("format"));
        assertThrows(ApiException.class, () -> service.deleteBackup("owner", 1));
        service.deleteBackup("owner", 2);
        assertTrue(service.loadBackup("owner").isEmpty());
        service.saveBackup("owner", iv, opaque, 3, 0, 2);
        assertTrue(service.loadBackup("other").isEmpty());
    }

    @Test
    void deletionPreferencesAreAccountScopedAndRespectShorterMessageTimers() {
        var users = db.getCollection(USERS);
        users.insertOne(new Document("_id", "a"));
        var policy = new DataRetention(db);
        assertEquals(new DataRetention.Policy(0,30), policy.read("a"));
        assertThrows(ApiException.class, () -> policy.save("a", 9, 1));
        policy.save("a", 7, 1);
        assertEquals(new DataRetention.Policy(7,1), policy.read("a"));
        var sender = users.find(eq("_id","a")).first();
        assertEquals(new Date(604800000), DataRetention.expiry(sender, new Date(0), 0));
        assertEquals(new Date(30000), DataRetention.expiry(sender, new Date(0), 30));
        assertNull(DataRetention.expiry(new Document(), new Date(0), 0));
        Date old = new Date(System.currentTimeMillis() - Duration.ofDays(3).toMillis());
        for (String id : new String[]{"a","b"}) {
            db.getCollection("activity").insertOne(new Document("owner",id).append("time",old));
            db.getCollection("account_signins").insertOne(new Document("owner",id).append("at",old));
        }
        db.getCollection("activity").insertOne(new Document("owner","a").append("time",new Date()));
        policy.prune();
        assertEquals(1, db.getCollection("activity").countDocuments(eq("owner","a")));
        assertEquals(1, db.getCollection("activity").countDocuments(eq("owner","b")));
        assertEquals(0, db.getCollection("account_signins").countDocuments(eq("owner","a")));
        assertEquals(1, db.getCollection("account_signins").countDocuments(eq("owner","b")));
    }

    @Test
    void encryptionFailureMustStopTheWrite() {
        assertThrows(ApiException.class, () -> new MessageCryptoService(null).encrypt("synthetic message"));
    }
}
