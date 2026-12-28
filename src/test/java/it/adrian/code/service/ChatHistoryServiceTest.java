package it.adrian.code.service;

import it.adrian.code.repository.MessageRepository;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChatHistoryServiceTest {
    private final MessageRepository messages = mock(MessageRepository.class);
    private final ChatHistoryService history = new ChatHistoryService(messages);

    @Test
    void legacySearchSkipsEncryptedRecordsEvenWhenTheirHeadersMatch() {
        var old = new Document("message", "Meet in our group");
        var encrypted = new Document("message", "e2e1:{\"kind\":\"group\"}");
        var page = history.search("group", null, null, limit -> List.of(encrypted, old));
        assertEquals(List.of(old), page.items());
        assertFalse(page.hasMore());
    }

    @Test
    void searchIsLiteralAndAdvancesAcrossAWindowWithoutMatches() {
        var rows = IntStream.rangeClosed(0, 200).mapToObj(i ->
                new Document("_id", "m" + i).append("timestamp", "t")
                        .append("message", i == 200 ? "X.Y" : "xzy")).toList();
        when(messages.searchWindow("a", "b", null, null, 201)).thenReturn(rows);
        when(messages.searchWindow("a", "b", "t", "m199", 201)).thenReturn(List.of(rows.get(200)));
        var page = history.search("a", "b", "x.y", null, null);
        assertTrue(page.items().isEmpty());
        assertTrue(page.hasMore());
        assertEquals("m199", page.beforeId());
        var last = history.search("a", "b", "x.y", page.before(), page.beforeId());
        assertEquals(List.of(rows.get(200)), last.items());
        assertFalse(last.hasMore());
        assertNull(last.before());
        assertThrows(ApiException.class, () -> history.search("a", "b", " ", null, null));
        assertThrows(ApiException.class, () -> history.search("a", "b", "x".repeat(201), null, null));
        assertThrows(ApiException.class, () -> history.search("a", "b", "x", "t", null));
    }

    @Test
    void denseSearchStopsAtTheLastReturnedMatch() {
        var rows = IntStream.rangeClosed(1, 26).mapToObj(i ->
                new Document("_id", "m" + i).append("timestamp", "t").append("message", "same")).toList();
        when(messages.searchWindow("a", "b", null, null, 201)).thenReturn(rows);
        var page = history.search("a", "b", "same", null, null);
        assertEquals(25, page.items().size());
        assertTrue(page.hasMore());
        assertEquals("m25", page.beforeId());
    }

    @Test
    void cursorIsTheOldestVisibleMessageAndAnExactlyFullFinalPageStops() {
        String timestamp = "2026-12-23 09:00:00";
        List<Document> rows = IntStream.range(0, 100)
                .mapToObj(i -> new Document("_id", String.valueOf(199 - i)).append("timestamp", timestamp))
                .toList();
        when(messages.directPage("a", "b", null, null, 51)).thenReturn(rows.subList(0, 51));
        when(messages.directPage("a", "b", timestamp, "150", 51)).thenReturn(rows.subList(50, 100));

        var first = history.page("a", "b", null, null);
        assertTrue(first.hasMore());
        assertEquals(50, first.items().size());
        Document oldest = first.items().get(0);
        assertEquals("150", oldest.getString("_id"));
        assertEquals("199", first.items().get(49).getString("_id"));

        var last = history.page("a", "b", oldest.getString("timestamp"), oldest.getString("_id"));
        assertFalse(last.hasMore());
        assertEquals(50, last.items().size());
        assertEquals("100", last.items().get(0).getString("_id"));
        assertEquals("149", last.items().get(49).getString("_id"));
    }

    @Test
    void incompleteOrBlankCursorsAreRejectedBeforeQuerying() {
        assertThrows(ApiException.class, () -> history.page("a", "b", "time", null));
        assertThrows(ApiException.class, () -> history.page("a", "b", null, "id"));
        assertThrows(ApiException.class, () -> history.page("a", "b", "time", " "));
        assertThrows(ApiException.class, () -> history.page("a", "b", "", "id"));
        assertThrows(ApiException.class, () -> history.revisions("a", "b", null, "id"));
        assertThrows(ApiException.class, () -> history.revisions("a", "b", "time", " "));
        verifyNoInteractions(messages);
    }

    @Test
    void missingIndividualMessageMapsToNotFound() {
        ApiException error = assertThrows(ApiException.class, () -> history.message("a", "b", "m"));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(messages).findDirectMessage("a", "b", "m");
    }
}
