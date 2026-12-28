package it.adrian.code.service;

import it.adrian.code.repository.MessageRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MediaAttachmentTest {
    private final StorageService storage = mock(StorageService.class);
    private final MessageRepository messages = mock(MessageRepository.class);
    private final RealtimeNotifier notifier = mock(RealtimeNotifier.class);
    private final PrivacyService privacy = mock(PrivacyService.class);
    private final RestrictionService restrictions = mock(RestrictionService.class);
    private final MediaService media = new MediaService(storage, messages, notifier, privacy, restrictions);
    private final byte[] png = {(byte) 0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10};

    @Test
    void validatedUploadPersistsExactlyOnceAndReturnsItsMessageId() {
        when(privacy.canMessage("a", "b", true)).thenReturn(true);
        when(storage.upload(eq(png), eq("a"), eq("png"), eq("image/png"), eq("photo"))).thenReturn("/media/a.png");
        when(messages.insertMessage(eq("a"), eq("b"), eq("/media/a.png"), anyString())).thenReturn("file-id");
        var result = media.sendAttachment(new ByteArrayInputStream(png), "a", "b", "image/png");
        assertEquals(new MediaService.Attachment("/media/a.png", "file-id"), result);
        verify(restrictions).assertAllowed("a", RestrictionService.RESTRICT_MEDIA);
        verify(restrictions).assertAllowed("a", RestrictionService.RESTRICT_MESSAGE);
        verify(notifier).notifyNewMessage("b", "a", "file-id", null);
        verifyNoMoreInteractions(notifier);
    }

    @Test
    void invalidTypeOrContentAndPrivateConversationsNeverUpload() {
        assertThrows(ApiException.class, () -> media.sendAttachment(new ByteArrayInputStream(png), "a", "b", "image/png"));
        when(privacy.canMessage("a", "b", true)).thenReturn(true);
        for (String invalid : new String[]{"image/svg+xml", "image/png-other", "audio/webm", "video/mp4"}) {
            assertThrows(ApiException.class, () -> media.sendAttachment(new ByteArrayInputStream(png), "a", "b", invalid));
        }
        verifyNoInteractions(storage, messages, notifier);
    }
}
