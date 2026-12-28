package it.adrian.code.web.controller;

import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.GroupService;
import it.adrian.code.service.RoomContentService;
import it.adrian.code.service.RoomInvitationService;
import it.adrian.code.web.controller.api.GroupController;
import it.adrian.code.web.controller.web.WebGroupController;
import it.adrian.code.web.controller.web.WebRoomActionsController;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class GroupEnvelopeTest {
    private final GroupService groups = mock(GroupService.class);
    private final RoomContentService content = mock(RoomContentService.class);
    private final ChatEnvelopeService envelopes = mock(ChatEnvelopeService.class);
    private final AuthenticatedUser actor = new AuthenticatedUser("a", "Alice", "user");
    private final WebRoomActionsController actions =
            new WebRoomActionsController(content, mock(RoomInvitationService.class), envelopes);

    @Test
    void rejectedEnvelopesNeverReachGroupPersistence() {
        doThrow(ApiException.badRequest("group envelope required"))
                .when(envelopes).requireGroup(eq("a"), eq("room"), nullable(String.class));
        var web = new WebGroupController(groups, content, envelopes);
        var api = new GroupController(groups, envelopes);
        var poll = new WebRoomActionsController.Poll("question", List.of("0", "1"));
        var file = new MockMultipartFile("file", "file.bin", "application/octet-stream", new byte[64]);
        assertThrows(ApiException.class, () -> web.send(actor, "room", "text", null, List.of()));
        assertThrows(ApiException.class, () -> api.send(actor, "room", "text"));
        assertThrows(ApiException.class, () -> actions.edit(actor, "room", "id", "text", null));
        assertThrows(ApiException.class, () -> actions.poll(actor, "room", poll));
        assertThrows(ApiException.class, () -> actions.upload(actor, "room", file, null));
        verifyNoInteractions(groups, content);
    }

    @Test
    void channelUploadsKeepTheirExistingFormat() throws Exception {
        var file = new MockMultipartFile("file", "info.txt", "text/plain", new byte[]{65});
        when(envelopes.channel("news")).thenReturn(true);
        when(content.upload("a", "news", file)).thenReturn("published");
        assertEquals("published", actions.upload(actor, "news", file, null).get("message_id"));
        verify(content).upload("a", "news", file);
    }
}
