package it.adrian.code.integration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.CryptoService;
import it.adrian.code.service.GroupService;
import it.adrian.code.service.MessageCryptoService;
import it.adrian.code.service.PrivacyService;
import it.adrian.code.service.RestrictionService;
import it.adrian.code.service.RoomContentService;
import it.adrian.code.service.RoomInvitationService;
import it.adrian.code.service.RoomMention;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.controller.api.GroupController;
import it.adrian.code.web.controller.web.WebGroupController;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class RoomActionsIntegrationTest {
    private MongoClient client;
    private MongoDatabase db;
    private GroupService groups;
    private RoomContentService content;
    private RoomInvitationService invites;
    private String room;
    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

    @BeforeEach
    void connect() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        db.getCollection(CollectionNames.USERS).insertMany(List.of(
                new Document("_id", "a").append("username", "Alice"),
                new Document("_id", "b").append("username", "Bob"),
                new Document("_id", "c").append("username", "Carol"),
                new Document("_id", "d").append("username", "Danny")));
        var users = new UserRepository(db);
        var repository = new GroupRepository(db);
        var rules = new RestrictionService(users);
        var events = mock(RealtimeNotifier.class);
        var props = new AphroditeProperties();
        props.getJwt().setSecret(UUID.randomUUID().toString());
        var crypto = new MessageCryptoService(new CryptoService(props));
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("crypto", crypto);
        var messages = new MessageRepository(db, beans.getBeanProvider(MessageCryptoService.class), repository);
        groups = new GroupService(repository, messages, users, rules, events);
        content = new RoomContentService(db, repository, users, rules, crypto, events, publisher);
        invites = new RoomInvitationService(db, repository, users, events);
        room = groups.create("a", "Travel", "", false);
        groups.addMember("a", room, "b");
    }

    @AfterEach
    void cleanup() {
        try {
            if (db != null) db.drop();
        } finally {
            if (client != null) client.close();
        }
    }

    private RoomContentService.History history() {
        return content.decorate("b", room, groups.page("b", room, null, null, false), false);
    }

    private Document row(String id) {
        return history().items().stream().filter(item -> item.getString("_id").equals(id)).findFirst().orElseThrow();
    }

    private static String sampleBytes(int size, int marker) {
        byte[] raw = new byte[size];
        raw[0] = (byte) marker;
        return Base64.getEncoder().encodeToString(raw);
    }

    // Transport-only fixture. The browser test exercises real box and content encryption.
    private String envelope(ChatEnvelopeService directory) {
        var devices = directory.directory("a", "group", room);
        var slots = devices.stream().map(device -> new Document("user", device.user()).append("key", device.key())
                .append("nonce", sampleBytes(24, device.user().charAt(0))).append("box", sampleBytes(80, 1))).toList();
        return "e2e1:" + new Document("kind", "group").append("from", "a").append("to", room)
                .append("sender", devices.get(0).key()).append("slots", slots)
                .append("iv", sampleBytes(12, 1)).append("ciphertext", sampleBytes(48, 1)).toJson();
    }

    @Test
    void dormantGroupMembersDoNotBlockMessagesButEveryAvailableDeviceIsRequired() {
        var sessions = new RefreshTokenRepository(db);
        var directory = new ChatEnvelopeService(db, new GroupRepository(db), mock(PrivacyService.class));
        var controller = new it.adrian.code.web.controller.web.WebChatKeysController(directory);
        var alice = new AuthenticatedUser("a", "Alice", "user");
        groups.addMember("a", room, "c");
        sessions.issue("a", "one", 900, "browser");
        sessions.issue("b", "two", 900, "browser");
        directory.publish("a", "one", sampleBytes(32, 1));
        directory.publish("b", "two", sampleBytes(32, 2));
        var response = controller.directory(alice, "group", room);
        assertEquals("1", response.getHeaders().getFirst("X-Aphrodite-Unavailable-Members"));
        assertEquals(List.of("a","b"), response.getBody().stream().map(ChatEnvelopeService.Device::user).toList());
        String early = envelope(directory);
        directory.requireGroup("a", room, early);
        assertThrows(ApiException.class, () -> directory.directory("c", "group", room));
        assertThrows(ApiException.class, () -> directory.directory("d", "group", room));

        sessions.issue("c", "three", 900, "browser");
        directory.publish("c", "three", sampleBytes(32, 3));
        assertEquals(0, directory.recipients("a", "group", room).unavailable());
        assertThrows(ApiException.class, () -> directory.requireGroup("a", room, early));
        String all = envelope(directory);
        directory.requireGroup("a", room, all);
        sessions.revokeFamily("c", "three");
        assertThrows(ApiException.class, () -> directory.requireGroup("a", room, all));
        assertEquals(1, directory.recipients("a", "group", room).unavailable());
        directory.requireGroup("a", room, envelope(directory));
    }

    @Test
    void browserAndRestGroupSendsRequireCurrentDevicesAfterJoinAndLeave() {
        var sessions = new RefreshTokenRepository(db);
        var directory = new ChatEnvelopeService(db, new GroupRepository(db), mock(PrivacyService.class));
        var browser = new WebGroupController(groups, content, directory);
        var rest = new GroupController(groups, directory);
        var alice = new AuthenticatedUser("a", "Alice", "user");
        for (String user : List.of("a", "b", "c")) {
            sessions.issue(user, "test-" + user, 900, "browser");
            directory.publish(user, "test-" + user, sampleBytes(32, user.charAt(0)));
        }
        String first = envelope(directory);
        String id = (String) browser.send(alice, room, first, null, null).get("message_id");
        assertEquals(first, row(id).getString("message"));
        groups.addMember("a", room, "c");
        assertThrows(ApiException.class, () -> rest.send(alice, room, first));
        String second = envelope(directory);
        assertNotEquals(first, second);
        assertTrue(rest.send(alice, room, second).getBody().containsKey("message_id"));
        groups.leave("c", room);
        assertThrows(ApiException.class, () -> browser.send(alice, room, second, null, null));
        assertThrows(ApiException.class, () -> browser.send(alice, room, "plaintext", null, null));
        assertEquals(2, history().items().size());
        assertEquals(first, row(id).getString("message"));
    }

    @Test
    void groupStoragePreservesTheEnvelopeForMentionsQuotesEditsPinsAndPolls() {
        // Storage treats the payload as opaque, including bodies longer than the old text limit.
        String wire = "e2e1:" + "A".repeat(8192);
        String id = content.send("a", room, wire, null, List.of("b", "b", "c"));
        String reply = content.send("b", room, "e2e1:reply", id);
        content.pin("a", room, id, true);
        assertEquals(wire, history().pin().getString("text"));
        assertEquals("a", history().pin().getString("from"));
        content.edit("a", room, id, "e2e1:revision", List.of());
        assertEquals("e2e1:revision", row(id).getString("message"));
        Document quote = row(reply).get("quote", Document.class);
        assertEquals("a", quote.getString("from"));
        assertEquals(wire, quote.getString("text"));
        verify(publisher, times(1)).publishEvent(new RoomMention("b", "a", room, id, false));
        verify(publisher, times(0)).publishEvent(new RoomMention("c", "a", room, id, false));
        String original = content.send("a", room, "Historical text", null);
        String recent = content.send("b", room, "e2e1:recent", original);
        assertEquals("…", row(recent).get("quote", Document.class).getString("text"));
        assertThrows(ApiException.class, () -> content.poll("a", room, wire, List.of("Today", "Tomorrow")));
        String poll = content.poll("a", room, wire, List.of("0", "1"));
        content.vote("b", room, poll, 1);
        assertEquals(List.of(0, 1), row(poll).get("poll", Document.class).get("counts"));
        assertEquals(wire, row(poll).getString("message"));
    }

    @Test
    void opaqueFilesRecheckRecipientsAfterGridFsAndKeepTheFilenameInsideTheEnvelope() throws Exception {
        byte[] bytes = new byte[64];
        var opaque = new MockMultipartFile("file", "file.bin", "application/octet-stream", bytes);
        String wire = "e2e1:attachment";
        assertThrows(ApiException.class, () -> content.uploadEncrypted("a", room, opaque, wire,
                () -> { throw ApiException.badRequest("roster changed"); }));
        assertEquals(0, db.getCollection("room_media.files").countDocuments());
        assertEquals(0, db.getCollection("room_media.chunks").countDocuments());
        assertTrue(history().items().isEmpty());
        String id = content.uploadEncrypted("a", room, opaque, wire, () -> {});
        assertEquals(wire, row(id).getString("message"));
        var file = content.download("b", room, id);
        assertEquals("file.bin", file.name());
        assertEquals("application/octet-stream", file.type());
        try (var stream = file.resource().getInputStream()) {
            assertArrayEquals(bytes, stream.readAllBytes());
        }
        groups.leave("b", room);
        assertThrows(ApiException.class, () -> content.download("b", room, id));
    }

    @Test
    void quotesReactionsEditsAndMentionsHonorRoomBoundaries() {
        String id = content.send("a", room, "Hi @Bob! @Bob @Carol", null);
        String reply = content.send("b", room, "See you", id);
        String other = groups.create("a", "Other", null, false);
        assertThrows(ApiException.class, () -> content.send("a", other, "wrong room", id));
        assertThrows(ApiException.class, () -> content.edit("b", room, id, "Hacked"));
        assertThrows(ApiException.class, () -> content.react("c", room, id, "👍"));
        assertThrows(ApiException.class, () -> content.pin("b", room, id, true));
        content.pin("a", room, id, true);
        content.edit("a", room, id, "Updated @Bob");
        verify(publisher, times(1)).publishEvent(new RoomMention("b", "a", room, id, false));
        content.react("a", room, id, "👍");
        content.react("b", room, id, "👍");
        assertEquals(2, row(id).get("reactions", java.util.Map.class).get("👍"));
        content.react("b", room, id, "");
        assertNull(row(id).get("reaction"));
        assertEquals("Updated @Bob", history().pin().getString("text"));
        assertEquals("Hi @Bob! @Bob @Carol", row(reply).get("quote", Document.class).getString("text"));
        var persisted = db.getCollection(CollectionNames.MESSAGES).find(eq("_id", reply)).first();
        assertTrue(persisted.get("reply_to", Document.class).getString("message").startsWith("enc:"));
        content.pin("a", room, id, false);
        assertNull(history().pin());
    }

    @Test
    void pollsAreSingleChoiceAndExposeOnlyTotalsPlusTheViewersVote() {
        String poll = content.poll("a", room, "When?", List.of("Today", "Tomorrow"));
        assertThrows(ApiException.class, () -> content.poll("a", room, "Invalid", List.of("Same", "Same")));
        assertThrows(ApiException.class, () -> content.vote("b", room, poll, 5));
        assertThrows(ApiException.class, () -> content.edit("a", room, poll, "Different question"));
        content.vote("a", room, poll, 1);
        content.vote("b", room, poll, 0);
        content.vote("b", room, poll, 1);
        Document item = row(poll);
        assertFalse(item.containsKey("ballots"));
        assertFalse(groups.conversation("a", room).get(0).has("ballots"));
        assertEquals(List.of(0, 2), item.get("poll", Document.class).get("counts"));
        assertEquals(1, item.get("poll", Document.class).getInteger("mine"));
        content.vote("b", room, poll, -1);
        assertEquals(List.of(0, 1), row(poll).get("poll", Document.class).get("counts"));
        RoomContentService.eraseUser(db, "a");
        assertEquals(List.of(0, 0), row(poll).get("poll", Document.class).get("counts"));
    }

    @Test
    void administratorsCanOnlyExerciseExplicitGrantsAgainstOrdinaryMembers() {
        invites.permissions("a", room, "b", List.of("invite", "pin"));
        groups.addMember("b", room, "c");
        invites.permissions("a", room, "c", List.of("writers", "members"));
        groups.addMember("b", room, "d");
        String id = content.send("d", room, "Task", null);
        content.pin("b", room, id, true);
        assertThrows(ApiException.class, () -> invites.permissions("b", room, "d", List.of("invite")));
        assertThrows(ApiException.class, () -> groups.removeMember("b", room, "d"));
        assertThrows(ApiException.class, () -> groups.setWriter("c", room, "a", false));
        assertThrows(ApiException.class, () -> groups.setWriter("c", room, "b", false));
        groups.setWriter("c", room, "d", false);
        assertThrows(ApiException.class, () -> content.send("d", room, "read-only", null));
        groups.removeMember("c", room, "d");
        groups.leave("b", room);
        groups.addMember("a", room, "b");
        assertThrows(ApiException.class, () -> content.pin("b", room, id, false));
        assertThrows(ApiException.class, () -> groups.addMember("b", room, "d"));
    }

    @Test
    void inviteRequiresExplicitJoinAndIsRevocableRotatableAndExpiring() {
        String channel = groups.create("a", "News", null, true);
        var first = invites.create("a", channel, "https://example.test");
        assertTrue(first.qr().startsWith("data:image/png;base64,"));
        String token = first.link().substring(first.link().lastIndexOf('.') + 1);
        assertFalse(invites.open("b", channel, token, false).member());
        assertTrue(groups.directory("b", true).isEmpty());
        assertTrue(invites.open("b", channel, token, true).member());
        assertFalse(groups.page("b", channel, null, null, false).canWrite());
        assertThrows(ApiException.class, () -> invites.create("b", channel, "https://example.test"));
        var next = invites.create("a", channel, "https://example.test").link();
        assertThrows(ApiException.class, () -> invites.open("c", channel, token, true));
        invites.revoke("a", channel);
        assertThrows(ApiException.class, () -> invites.open("c", channel, next.substring(next.lastIndexOf('.') + 1), true));
        var third = invites.create("a", channel, "https://example.test").link();
        db.getCollection(CollectionNames.GROUPS).updateOne(eq("_id", channel), set("invite.expires", new Date(0)));
        assertThrows(ApiException.class, () -> invites.open("c", channel, third.substring(third.lastIndexOf('.') + 1), true));
    }

    @Test
    void binaryFilesStayPrivateAndArePurgedOnAccountDeletion() throws Exception {
        byte[] bytes = "%PDF-1.4\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        var file = new MockMultipartFile("file", "agenda.pdf", "application/pdf", bytes);
        String id = content.upload("a", room, file);
        try (var stream = content.download("b", room, id).resource().getInputStream()) {
            assertArrayEquals(bytes, stream.readAllBytes());
        }
        assertEquals("agenda.pdf", row(id).getString("message"));
        assertThrows(ApiException.class, () -> content.edit("a", room, id, "renamed"));
        assertThrows(ApiException.class, () -> content.download("c", room, id));
        groups.leave("b", room);
        assertThrows(ApiException.class, () -> content.download("b", room, id));
        assertThrows(ApiException.class, () -> content.upload("b", room, file));
        RoomContentService.eraseUser(db, "a");
        assertEquals(0, db.getCollection("room_media.files").countDocuments());
        assertEquals(0, db.getCollection("room_media.chunks").countDocuments());
    }
}
