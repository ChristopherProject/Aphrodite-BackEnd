package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.repository.GroupRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoomFanoutTest {
    private final GroupRepository groups = mock(GroupRepository.class);
    private final SseSignalingHub hub = mock(SseSignalingHub.class);
    private final RoomFanout rooms = new RoomFanout(groups, hub);

    @AfterEach
    void shutdown() {
        rooms.close();
    }

    @Test
    void metadataGoesOnlyToCurrentOnlineMembersAndDepartingUserOnRemoval() {
        when(groups.memberIds("chat")).thenReturn(List.of("a", "b"));
        when(hub.isOnline("a")).thenReturn(true);
        var frame = ArgumentCaptor.forClass(ObjectNode.class);
        rooms.dispatch(new RoomFanout.Change("chat", true, "c"));
        verify(hub, timeout(3000)).pushToAll(eq("c"), frame.capture());
        verify(hub).pushToAll("a", frame.getValue());
        verify(hub, never()).pushToAll(eq("b"), any());
        assertEquals(3, frame.getValue().size());
        assertTrue(frame.getValue().path("roster").asBoolean());
        assertEquals("chat", frame.getValue().path("room_id").textValue());
        assertFalse(frame.getValue().has("removed"));
        rooms.dispatch(new RoomFanout.Change("chat", false, null));
        verify(hub, timeout(3000).times(2)).pushToAll(eq("a"), any());
        verify(hub, times(1)).pushToAll(eq("c"), any());
        verify(groups, times(2)).memberIds("chat");
    }
}
