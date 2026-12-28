package it.adrian.code.integration;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.PostRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.ChatHistoryService;
import it.adrian.code.service.CryptoService;
import it.adrian.code.service.FeedService;
import it.adrian.code.service.MessageCryptoService;
import it.adrian.code.service.UserService;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class MongoIntegrationTest {
    private static final String TIME = "2026-01-01 10:00:00";
    private final AtomicInteger finds = new AtomicInteger();
    private MongoClient client;
    private MongoDatabase db;

    @BeforeEach
    void connect() {
        var settings = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000"))
                .addCommandListener(new CommandListener() {
                    @Override public void commandStarted(CommandStartedEvent event) {
                        if ("find".equals(event.getCommandName())) finds.incrementAndGet();
                    }
                }).build();
        client = MongoClients.create(settings);
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
    }

    @AfterEach
    void cleanUp() {
        try {
            if (db != null) db.drop();
        } finally {
            if (client != null) client.close();
        }
    }

    private MessageRepository messages() {
        var beans = new DefaultListableBeanFactory();
        return new MessageRepository(db, beans.getBeanProvider(MessageCryptoService.class), new GroupRepository(db));
    }

    private Document row(String id, String from, String to) {
        return new Document("_id", id).append("from", from).append("to", to)
                .append("timestamp", TIME).append("message", id);
    }

    @Test
    void inboxResolvesCurrentPreviewsAndMonotonicReceiptsForBothPeers() {
        var repo = messages();
        var states = new DirectStateRepository(db, new MessageCryptoService(null));
        db.getCollection(CollectionNames.USERS).insertMany(List.of(
                new Document("_id", "a").append("friends", List.of("b", "c", "d", "e")),
                new Document("_id", "b").append("friends", List.of("a")),
                new Document("_id", "c").append("friends", List.of("a")),
                new Document("_id", "d").append("enemies", List.of("a")),
                new Document("_id", "e")));
        db.getCollection(CollectionNames.GROUPS).insertOne(new Document("_id", "a"));
        db.getCollection(CollectionNames.MESSAGES).insertMany(List.of(
                row("a1", "b", "a").append("group_id", null),
                row("a2", "b", "a").append("group_id", null),
                row("a3", "a", "b").append("group_id", null),
                row("a4", "c", "a").append("group_id", null),
                row("a5", "b", "a"), row("a6", "b", "a").append("group_id", "a"),
                row("a7", "d", "a").append("group_id", null)));

        finds.set(0);
        var inbox = states.inbox("a", null);
        assertEquals(2, finds.get(), "one contact query and one legacy group query for the entire inbox");
        assertEquals(Set.of("b", "c", "e"), inbox.keySet());
        assertNull(inbox.get("e").get("last"));
        assertEquals(2, inbox.get("b").getInteger("unread").intValue());
        assertEquals("a3", inbox.get("b").get("last", Document.class).getString("_id"));
        assertEquals("a2", inbox.get("b").get("incoming", Document.class).getString("_id"));
        assertFalse(states.preferences("a", "d", true, null, null));
        assertTrue(states.preferences("a", "b", true, true, true));
        assertTrue(states.isMuted("a", "b"));
        assertFalse(states.isMuted("b", "a"));
        assertTrue(states.acknowledge("a", Map.of("b", "a4", "c", "a2", "d", "a7"), true).isEmpty());
        assertTrue(states.acknowledge("a", Map.of("b", "a3"), true).isEmpty());
        assertTrue(states.acknowledge("a", Map.of("b", "a5"), true).isEmpty());
        assertEquals(Set.of("b", "c"), states.acknowledge("a", Map.of("b", "a2", "c", "a4"), false));
        var remote = states.inbox("b", "a").get("a");
        assertFalse(remote.getBoolean("muted"));
        assertEquals("a2", remote.get("delivered", Document.class).getString("_id"));
        assertNull(remote.get("read"));
        assertEquals(Set.of("b"), states.acknowledge("a", Map.of("b", "a1"), true));
        assertEquals(1, states.inbox("a", "b").get("b").getInteger("unread").intValue());
        assertEquals(Set.of("b"), states.acknowledge("a", Map.of("b", "a2"), true));
        assertTrue(states.acknowledge("a", Map.of("b", "a1"), true).isEmpty());
        assertTrue(states.acknowledge("a", Map.of("b", "a2"), true).isEmpty());
        assertTrue(states.preferences("a", "b", null, false, null));
        var local = new DirectStateRepository(db, new MessageCryptoService(null)).inbox("a", "b").get("b");
        assertEquals(0, local.getInteger("unread").intValue());
        assertTrue(local.getBoolean("pinned"));
        assertTrue(local.getBoolean("muted"));
        assertFalse(local.getBoolean("archived"));
        assertEquals(local.get("myRead"), states.inbox("b", "a").get("a").get("read"));
        assertTrue(repo.updateContent("a3", "edited"));
        assertEquals("edited", states.inbox("a", "b").get("b").get("last", Document.class).getString("message"));
        assertTrue(repo.delete("a3"));
        assertEquals("a2", states.inbox("a", "b").get("b").get("last", Document.class).getString("message"));
    }

    @Test
    void reactionsAndQuotesStayWithTheirDirectConversation() {
        var properties = new AphroditeProperties();
        properties.getJwt().setSecret(UUID.randomUUID().toString());
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("crypto", new MessageCryptoService(new CryptoService(properties)));
        var repo = new MessageRepository(db, beans.getBeanProvider(MessageCryptoService.class), new GroupRepository(db));
        var history = new ChatHistoryService(repo);
        String first = repo.insertMessage("a", "b", "Saluti 🌊", TIME);
        var parent = history.message("a", "b", first);
        String second = repo.insertQuoted("b", "a", "Ciao!", TIME, parent);
        var raw = db.getCollection(CollectionNames.MESSAGES).find(new Document("_id", second)).first();
        assertNotNull(raw);
        assertTrue(raw.getString("message").startsWith("enc:"));
        assertTrue(raw.get("reply_to", Document.class).getString("message").startsWith("enc:"));
        assertEquals("Saluti 🌊", history.message("b", "a", second).get("reply_to", Document.class).getString("message"));
        assertTrue(repo.react("a", "b", first, "👋"));
        assertTrue(repo.react("b", "a", first, "🔥"));
        assertFalse(repo.react("c", "a", first, "😂"));
        assertTrue(repo.react("a", "b", first, ""));
        var row = history.message("b", "a", first);
        assertEquals(new Document("b", "🔥"), row.get("reactions"));
        assertEquals(3L, row.getLong("revision").longValue());
        String group = repo.insertGroupMessage("a", "b", "Saluti", TIME);
        assertFalse(repo.react("b", "a", group, "😂"));
        var found = history.search("b", "a", "saluti", null, null);
        assertEquals(List.of(first), found.items().stream().map(r -> r.getString("_id")).toList());
        assertTrue(history.search("a", "c", "saluti", null, null).items().isEmpty());
    }

    @Test
    void mixedLegacyAndNewMessageIdsPageWithoutReadBeforeWrite() {
        var repo = messages();
        var history = new ChatHistoryService(repo);
        db.getCollection(CollectionNames.MESSAGES).insertOne(row("1234567", "a", "b").append("group_id", null));
        finds.set(0);
        var ids = IntStream.range(0, 60).mapToObj(i -> repo.insertMessage("a", "b", "item " + i, TIME)).toList();
        assertEquals(0, finds.get());
        assertEquals(60, ids.stream().distinct().count());
        assertTrue(ids.stream().allMatch(id -> id.matches("[a-f0-9]{24}")));
        var first = history.page("a", "b", null, null);
        var cursor = first.items().get(0);
        var previous = history.page("a", "b", TIME, cursor.getString("_id"));
        var actual = java.util.stream.Stream.concat(previous.items().stream(), first.items().stream())
                .map(row -> row.getString("_id")).toList();
        assertEquals(java.util.stream.Stream.concat(ids.stream(), java.util.stream.Stream.of("1234567"))
                .sorted().toList(), actual);
        assertEquals("item 0", history.message("b", "a", ids.get(0)).getString("message"));
        assertTrue(repo.updateContent("1234567", "legacy edit"));
        assertEquals("legacy edit", history.message("a", "b", "1234567").getString("message"));
    }

    @Test
    void historyRetainsSameSecondTiesAcrossEditsAndPages() {
        var repo = messages();
        var history = new ChatHistoryService(repo);
        List<String> ids = IntStream.range(100, 152).mapToObj(Integer::toString).toList();
        db.getCollection(CollectionNames.MESSAGES).insertMany(ids.stream()
                .map(id -> row(id, "a", "b").append("group_id", null)).toList());

        var latest = history.page("a", "b", null, null);
        assertTrue(latest.hasMore());
        assertEquals(ids.subList(2, 52), latest.items().stream().map(d -> d.getString("_id")).toList());
        Document cursor = latest.items().get(0);
        assertTrue(repo.updateContent("101", "edited"));
        var older = history.page("a", "b", cursor.getString("timestamp"), cursor.getString("_id"));
        assertFalse(older.hasMore());
        assertEquals(List.of("100", "101"), older.items().stream().map(d -> d.getString("_id")).toList());
        Document edit = history.message("b", "a", "101");
        assertEquals("edited", edit.getString("message"));
        assertEquals(TIME, edit.getString("timestamp"));
        assertNotNull(edit.getString("edited_at"));
        assertTrue(repo.delete("101"));
        assertTrue(repo.findDirectMessage("a", "b", "101").isEmpty());
    }

    @Test
    void revisionsTrackEveryMutationWithoutBodiesAndNeedOneReadForTypedRows() {
        var repo = messages();
        var history = new ChatHistoryService(repo);
        var ids = IntStream.range(100, 152).mapToObj(Integer::toString).toList();
        db.getCollection(CollectionNames.MESSAGES).insertMany(ids.stream()
                .map(id -> row(id, "a", "b").append("group_id", null)).toList());

        finds.set(0);
        var latest = history.revisions("b", "a", null, null);
        assertEquals(1, finds.get(), "one revision projection, no message bodies or group lookups");
        assertTrue(latest.hasMore());
        assertEquals(ids.subList(2, 52), latest.items().stream().map(d -> d.getString("_id")).toList());
        assertTrue(repo.updateContent("101", "old edit"));
        assertTrue(repo.updateContent("101", "recent edit"));
        assertTrue(repo.appendReply("101", "b", "reply", TIME).isPresent());
        assertTrue(repo.delete("100"));
        var older = history.revisions("b", "a", TIME, "102");
        assertFalse(older.hasMore());
        assertEquals(List.of(new Document("_id", "101").append("timestamp", TIME).append("revision", 3L)),
                older.items());
        assertEquals(3L, history.message("a", "b", "101").getLong("revision").longValue());
        assertTrue(history.revisions("c", "a", null, null).items().isEmpty());
    }

    @Test
    void explicitNullDistinguishesDirectMessagesFromLegacyGroupRows() {
        var repo = messages();
        db.getCollection(CollectionNames.GROUPS).insertOne(new Document("_id", "b"));
        db.getCollection(CollectionNames.MESSAGES).insertMany(List.of(
                row("normal", "a", "b").append("group_id", null),
                row("legacy", "b", "a"), row("ambiguous", "a", "b"),
                row("group", "a", "b").append("group_id", "b"), row("other", "c", "a")));
        var page = new ChatHistoryService(repo).page("a", "b", null, null);
        assertEquals(List.of("legacy", "normal"), page.items().stream().map(d -> d.getString("_id")).toList());
        var revisions = new ChatHistoryService(repo).revisions("a", "b", null, null);
        assertEquals(List.of("legacy", "normal"), revisions.items().stream().map(d -> d.getString("_id")).toList());
        assertTrue(revisions.items().stream().allMatch(row -> row.size() == 2));
        assertTrue(repo.findDirectMessage("a", "b", "ambiguous").isEmpty());
        assertEquals(List.of("group"), repo.groupConversation("b", false).stream().map(d -> d.getString("_id")).toList());
    }

    @Test
    void feedBatchesProfilesAndSlicesCommentsAcrossConcurrentAppends() {
        var posts = new PostRepository(db);
        var users = new UserService(new UserRepository(db), null, null, null);
        var feed = new FeedService(posts, null, users, null, null);
        db.getCollection(CollectionNames.USERS).insertMany(List.of(
                new Document("_id", "a").append("username", "Alice").append("profile_pic", "/a.png"),
                new Document("_id", "b").append("username", "Bob")));
        db.getCollection(PostRepository.COLLECTION).insertMany(List.of(
                new Document("_id", "3").append("author_id", "a").append("created_at", 42L),
                new Document("_id", "2").append("author_id", "a").append("created_at", 42L),
                new Document("_id", "1").append("author_id", "b").append("created_at", 42L)));
        feed.comment("3", "a", "first").orElseThrow();
        feed.comment("3", "a", "second").orElseThrow();
        feed.comment("3", "b", "third").orElseThrow();

        finds.set(0);
        var page = feed.page("a", null, null, null, 3);
        assertEquals(2, finds.get(), "one post read and one batch of authors");
        var items = (List<?>) page.get("items");
        assertEquals(List.of("Alice", "Alice", "Bob"), items.stream().map(i -> ((Map<?, ?>) i).get("author_username")).toList());
        assertEquals(3, ((Map<?, ?>) items.get(0)).get("comment_count"));
        assertEquals(0, ((Map<?, ?>) items.get(1)).get("comment_count"));

        var latest = feed.comments("a", "3", null, 2);
        assertEquals(List.of("third", "second"), latest.items().stream().map(i -> i.get("content")).toList());
        assertEquals("Bob", latest.items().get(0).get("author_username"));
        assertEquals(1, latest.nextBefore());
        feed.comment("3", "b", "fourth").orElseThrow();
        var older = feed.comments("a", "3", latest.nextBefore(), 2);
        assertEquals(4, older.total());
        assertEquals(List.of("first"), older.items().stream().map(i -> i.get("content")).toList());
        assertEquals("/a.png", older.items().get(0).get("author_profile_pic"));
        assertNull(older.nextBefore());
    }
}
