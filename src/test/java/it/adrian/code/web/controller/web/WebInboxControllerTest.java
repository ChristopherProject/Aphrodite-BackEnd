package it.adrian.code.web.controller.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebInboxControllerTest {
    private final DirectStateRepository states = mock(DirectStateRepository.class);
    private final RealtimeNotifier notifier = mock(RealtimeNotifier.class);
    private final it.adrian.code.service.PrivacyService privacy = mock(it.adrian.code.service.PrivacyService.class);
    private final WebInboxController controller = new WebInboxController(states, notifier, new ObjectMapper(), privacy);
    private final AuthenticatedUser caller = new AuthenticatedUser("a", "Alice", "user");

    @Test
    void localSearchReceivesOnlyTheCallersBoundedWindowWithAnExactCursor() {
        var rows = java.util.stream.IntStream.range(0, 51)
                .mapToObj(i -> new Document("_id", "m" + i).append("timestamp", "t").append("message", "e2e1:opaque"))
                .toList();
        when(states.globalWindow("a", null, null, 51)).thenReturn(rows);
        when(states.globalWindow("a", "t", "m49", 51)).thenReturn(rows.subList(50, 51));
        var first = controller.window(caller, null, null);
        assertEquals(rows.subList(0, 50), first.items());
        assertTrue(first.hasMore());
        var last = controller.window(caller, first.before(), first.beforeId());
        assertEquals(rows.subList(50, 51), last.items());
        assertFalse(last.hasMore());
        assertThrows(ApiException.class, () -> controller.window(caller, null, "id"));
    }

    @Test
    void deliveryBatchIsBoundToCallerAndDoesNotAdvanceReadState() {
        var pairs = Map.of("b", "m1", "c", "m2");
        when(states.acknowledge("a", pairs, false)).thenReturn(Set.of("b", "c"), Set.of());
        for (int i = 0; i < 2; i++) {
            assertTrue(controller.delivered(caller, "{\"b\":\"m1\",\"c\":\"m2\"}").get("ok"));
        }
        verify(states, times(2)).acknowledge("a", pairs, false);
        verify(notifier).notifyReceipts("a", Set.of("b", "c"));
        verifyNoMoreInteractions(states, notifier);
    }

    @Test
    void hiddenReadNotifiesOnlyOwnSessions() {
        when(states.acknowledge("a", Map.of("b", "m"), true, true)).thenReturn(Set.of("b"));
        controller.receipt(caller, "b", "m", true);
        verify(notifier).notifyChatState("a", "b", false);
        verifyNoMoreInteractions(notifier);
    }

    @Test
    void invalidReceiptsAndMissingPreferencesRejectBeforeReadingState() {
        for (String invalid : new String[]{"[1]", "{", "{\"b\":\"\"}", "{\"b\":42}", "x".repeat(70000)}) {
            assertThrows(ApiException.class, () -> controller.delivered(caller, invalid));
        }
        assertThrows(ApiException.class, () -> controller.receipt(caller, "b", "", true));
        assertThrows(ApiException.class, () -> controller.preferences(caller, "b", null, null, null));
        verifyNoInteractions(states, notifier);
    }
}
