package it.adrian.code.integration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.ChatService;
import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.CryptoService;
import it.adrian.code.service.DirectDeliveryService;
import it.adrian.code.service.DirectDocumentService;
import it.adrian.code.service.MediaService;
import it.adrian.code.service.MessageCryptoService;
import it.adrian.code.service.PrivacyService;
import it.adrian.code.service.PersonalService;
import it.adrian.code.service.RoomMention;
import it.adrian.code.service.WebPushService;
import it.adrian.code.service.RestrictionService;
import it.adrian.code.service.SocialService;
import it.adrian.code.service.StorageService;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class DirectExtrasIntegrationTest {
    private final RealtimeNotifier events = mock(RealtimeNotifier.class);
    private final String clientId = UUID.randomUUID().toString();
    private MongoClient client;
    private MongoDatabase db;
    private ChatService chat;
    private MessageRepository messages;
    private DirectDeliveryService first;
    private DirectDeliveryService second;
    private DirectStateRepository state;
    private DirectDocumentService files;
    private PersonalService personal;

    @Test
    void encryptionDevicesFollowLiveSessionsAndKeepDirectFilesOpaque() {
        var sessions = new RefreshTokenRepository(db);
        var directory = new ChatEnvelopeService(db, new GroupRepository(db),
                new PrivacyService(new UserRepository(db), mock(SocialService.class)));
        var firstKey = Base64.getEncoder().encodeToString("a".repeat(32).getBytes(StandardCharsets.UTF_8));
        var secondKey = Base64.getEncoder().encodeToString("b".repeat(32).getBytes(StandardCharsets.UTF_8));
        var tablet = Base64.getEncoder().encodeToString("t".repeat(32).getBytes(StandardCharsets.UTF_8));
        sessions.issue("a", "desktop", 3600, "test");
        String old = sessions.issue("b", "phone", 3600, "test");
        sessions.issue("b", "tablet", 3600, "test");
        directory.publish("a", "desktop", firstKey);
        assertThrows(ApiException.class, () -> directory.directory("a", "direct", "b"));
        directory.publish("b", "phone", secondKey);
        directory.publish("b", "tablet", tablet);
        assertTrue(sessions.rotate(old, 3600).isPresent());
        var devices = directory.directory("a", "direct", "b");
        assertEquals(3, devices.size());
        var slots = devices.stream().map(device -> new Document("user", device.user()).append("key", device.key())
                .append("nonce", Base64.getEncoder().encodeToString(new byte[24]))
                .append("box", Base64.getEncoder().encodeToString(new byte[80]))).toList();
        String wire = "e2e1:" + new Document("kind", "direct").append("from", "a").append("to", "b")
                .append("sender", firstKey).append("slots", slots)
                .append("iv", Base64.getEncoder().encodeToString(new byte[12]))
                .append("ciphertext", Base64.getEncoder().encodeToString(new byte[64])).toJson();
        directory.requireDirect("a", "b", wire);
        assertThrows(ApiException.class, () -> directory.requireDirect("a", "b", "plain"));
        var sent = first.submit("a", "b", clientId, wire, null, null, 0);
        verify(events).notifyNewMessage("b", "a", sent.message_id(), null);
        assertEquals(wire, messages.findDirectMessage("b", "a", sent.message_id()).orElseThrow().getString("message"));
        byte[] data = new byte[300000];
        String id = files.uploadSealed("a", "b", wire, data);
        assertEquals("file.bin", files.download("b", id).name());
        assertArrayEquals(data, files.download("b", id).bytes());
        assertTrue(messages.delete(id));
        assertEquals(0, db.getCollection("sealed_direct_files.chunks").countDocuments());
        assertTrue(sessions.revokeFamily("b", "tablet"));
        assertEquals(2, directory.directory("a", "direct", "b").size());
        assertThrows(ApiException.class, () -> directory.requireDirect("a", "b", wire));
    }

    @BeforeEach
    void connect() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        db.getCollection(CollectionNames.USERS).insertMany(List.of(
                new Document("_id", "a").append("username", "Alice").append("friends", List.of("b", "d")),
                new Document("_id", "b").append("username", "Bob").append("friends", List.of("a")),
                new Document("_id", "c").append("username", "Charlie"),
                new Document("_id", "d").append("enemies", List.of("a"))));
        var props = new AphroditeProperties();
        props.getJwt().setSecret(UUID.randomUUID().toString());
        var crypto = new MessageCryptoService(new CryptoService(props));
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("crypto", crypto);
        var users = new UserRepository(db);
        var privacy = new PrivacyService(users, mock(SocialService.class));
        var restrictions = new RestrictionService(users);
        messages = new MessageRepository(db, beans.getBeanProvider(MessageCryptoService.class), new GroupRepository(db));
        chat = new ChatService(messages, users, restrictions, privacy, events);
        state = new DirectStateRepository(db, crypto);
        personal = new PersonalService(db, messages, users, events, state, crypto);
        first = new DirectDeliveryService(db, messages, chat, crypto, events);
        second = new DirectDeliveryService(db, messages, chat, crypto, events);
        var media = new MediaService(mock(StorageService.class), messages, events, privacy, restrictions);
        files = new DirectDocumentService(media, messages, events);
    }

    @AfterEach
    void close() {
        try {
            if (db != null) db.drop();
        } finally {
            if (client != null) client.close();
        }
    }

    @Test
    void retriedRequestsHaveOneMessageAndCannotResurrectAnExpiredText() {
        var sent = first.submit("a", "b", clientId, "Temporary", null, null, 60);
        assertEquals(sent, second.submit("a", "b", clientId, "Temporary", null, null, 60));
        verify(events).notifyNewMessage("b", "a", sent.message_id(), null);
        assertEquals(1, messages.conversation("b", "a").size());
        assertTrue(chat.forward(sent.message_id(), "b", "a").isEmpty());
        assertThrows(ApiException.class, () -> chat.send("b", "a", "quote", sent.message_id()));
        var all = db.getCollection(CollectionNames.MESSAGES);
        all.updateOne(eq("_id", sent.message_id()), set("expires_at", new Date(0)));
        assertTrue(messages.conversation("b", "a").isEmpty());
        assertTrue(messages.directPage("b", "a", null, null, 5).isEmpty());
        assertTrue(messages.directRevisions("b", "a", null, null, 5).isEmpty());
        assertTrue(messages.findDirectMessage("b", "a", sent.message_id()).isEmpty());
        assertTrue(state.globalWindow("b", null, null, 5).isEmpty());
        assertTrue(state.acknowledge("b", Map.of("a", sent.message_id()), true).isEmpty());
        assertNull(state.inbox("b", null).get("a").get("last"));
        second.expire();
        assertEquals(sent, first.submit("a", "b", clientId, "Temporary", null, null, 60));
        assertEquals(0, all.countDocuments());
        assertNull(db.getCollection("direct_outbox").find().first().get("content"));
    }

    @Test
    void replicasCompeteForEachScheduledJobAndRecheckAccessAtDelivery() {
        long future = System.currentTimeMillis() + 3600000;
        var queued = first.submit("a", "b", clientId, "Later", null, future, 0);
        assertEquals("scheduled", queued.status());
        assertEquals("Later", second.scheduled("a", "b").get(0).message());
        assertTrue(second.scheduled("b", "a").isEmpty());
        assertFalse(second.cancel("b", "a", clientId));
        first.dispatch();
        assertTrue(messages.conversation("a", "b").isEmpty());
        var jobs = db.getCollection("direct_outbox");
        jobs.updateOne(eq("_id.clientId", clientId), set("availableAt", new Date(0)));
        var work = CompletableFuture.runAsync(first::dispatch);
        second.dispatch();
        work.join();
        var delivered = messages.conversation("b", "a");
        assertEquals(1, delivered.size());
        verify(events, times(1)).notifyNewMessage("b", "a", delivered.get(0).getString("_id"), "Later");
        var cancel = UUID.randomUUID().toString();
        first.submit("a", "b", cancel, "Cancelled", null, future, 0);
        assertTrue(second.cancel("a", "b", cancel));
        assertFalse(first.submit("a", "b", cancel, "Cancelled", null, future, 0).ok());
        var blocked = UUID.randomUUID().toString();
        first.submit("a", "b", blocked, "Do not send", null, future, 0);
        db.getCollection(CollectionNames.USERS).updateOne(eq("_id", "b"), set("enemies", List.of("a")));
        jobs.updateOne(eq("_id.clientId", blocked), set("availableAt", new Date(0)));
        second.dispatch();
        assertEquals("failed", first.scheduled("a", "b").get(0).status());
        assertEquals(1, messages.conversation("b", "a").size());
    }

    @Test
    void searchIncludesMemberRoomsAndContactsButExcludesOthersAndLegacyCollisions() {
        db.getCollection(CollectionNames.GROUPS).insertMany(List.of(
                new Document("_id", "r").append("members", List.of("a")).append("is_channel", true).append("name", "Radio"),
                new Document("_id", "b").append("members", List.of("c"))));
        db.getCollection(CollectionNames.MESSAGES).insertOne(new Document("_id", "m")
                .append("from", "a").append("to", "b").append("message", "unclassified").append("timestamp", "0"));
        messages.insertMessage("a", "b", "Visible", "1");
        messages.insertGroupMessage("b", "r", "Channel", "2");
        messages.insertMessage("d", "a", "Blocked", "3");
        messages.insertGroupMessage("c", "b", "Hidden", "4");
        messages.insertMessage("b", "c", "Elsewhere", "5");
        var results = state.globalWindow("a", null, null, 20);
        assertEquals(List.of("Channel", "Visible"), results.stream().map(row -> row.getString("message")).toList());
        assertTrue(results.get(0).getBoolean("channel"));
        assertEquals("Bob", results.get(1).getString("title"));
        assertEquals(1, state.globalWindow("a", "2", results.get(0).getString("_id"), 10).size());
    }

    @Test
    void documentsRequireParticipantsAndDeletingTheMessageRemovesItsBytes() throws Exception {
        byte[] bytes = "%PDF-1.4\n%%EOF".getBytes(StandardCharsets.UTF_8);
        var file = new MockMultipartFile("file", "Minutes.pdf", "application/pdf", bytes);
        String id = files.upload("a", "b", file);
        assertArrayEquals(bytes, files.download("b", id).bytes());
        assertThrows(ApiException.class, () -> files.download("c", id));
        assertThrows(ApiException.class, () -> files.upload("c", "b", file));
        assertFalse(chat.edit(id, "a", "renamed.html"));
        assertTrue(chat.delete(id, "a"));
        assertThrows(ApiException.class, () -> files.download("b", id));
        assertEquals(0, db.getCollection("direct_documents").countDocuments());
    }

    @Test
    void privateBookmarksAndSharedPinsFollowCurrentAccessAndContent() {
        var msg = first.submit("a", "b", clientId, "Before", null, null, 0).message_id();
        personal.save("b", msg, true);
        personal.note("b", "Only Bob");
        personal.pin("b", msg, true);
        assertEquals(2, personal.saved("b", null).items().size());
        assertTrue(personal.saved("a", null).items().isEmpty());
        assertEquals("Before", personal.pinned("a", "b").get(0).text());
        assertThrows(ApiException.class, () -> personal.save("c", msg, true));
        assertTrue(chat.edit(msg, "a", "After"));
        assertEquals("After", personal.saved("b", null).items().get(1).text());
        var temporary = first.submit("a", "b", UUID.randomUUID().toString(), "Temporary", null, null, 60);
        assertThrows(ApiException.class, () -> personal.pin("a", temporary.message_id(), true));
        assertThrows(ApiException.class, () -> personal.save("b", temporary.message_id(), true));
        assertTrue(chat.delete(msg, "a"));
        assertTrue(personal.pinned("b", "a").isEmpty());
        assertEquals(List.of("Only Bob"), personal.saved("b", null).items().stream().map(PersonalService.Item::text).toList());
        PersonalService.eraseUser(db, "b");
        assertEquals(0, db.getCollection("personal_marks").countDocuments());
    }

    @Test
    void notificationsAreScopedAndMentionsDisappearOnLeaving() {
        personal.direct(new WebPushService.DirectMessage("a", "b"));
        var old = personal.alerts("a").get(0);
        personal.direct(new WebPushService.DirectMessage("a", "b"));
        personal.seen("a", List.of(old.id()));
        var recent = personal.alerts("a").get(0);
        assertFalse(recent.seen());
        personal.seen("c", List.of(recent.id()));
        assertFalse(personal.alerts("a").get(0).seen());
        personal.seen("a", List.of(recent.id()));
        assertTrue(personal.alerts("a").get(0).seen());
        db.getCollection(CollectionNames.GROUPS).insertOne(new Document("_id", "r").append("members", List.of("a", "b")));
        personal.mention(new RoomMention("a", "b", "r", "m", false));
        assertEquals(2, personal.alerts("a").size());
        assertTrue(personal.alerts("b").isEmpty());
        db.getCollection(CollectionNames.GROUPS).deleteOne(eq("_id", "r"));
        assertEquals(1, personal.alerts("a").size());
    }

    @Test
    void folderEditsArePrivateAndRevisionChecked() {
        var requested = new DirectStateRepository.FolderList(0, List.of(
                new DirectStateRepository.Folder("one", "Work", List.of("b", "b", "c"))));
        var saved = state.saveFolders("a", requested);
        assertEquals(1, saved.revision());
        assertEquals(List.of("b"), saved.folders().get(0).peers());
        assertTrue(state.folders("b").folders().isEmpty());
        assertThrows(ApiException.class, () -> state.saveFolders("a", requested));
        assertTrue(state.saveFolders("a", new DirectStateRepository.FolderList(1, List.of())).folders().isEmpty());
    }
}
