package it.adrian.code.web.controller.api;

import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.DirectDocumentService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Authenticated clients supply the encrypted file and a separately sealed description. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class MediaController {
    private final ChatEnvelopeService envelopes;
    private final DirectDocumentService documents;

    public record EncryptedUpload(String message, byte[] data) {}

    @PostMapping(value = {"/sendPhoto", "/sendVideo", "/sendAudio"}, consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> send(@AuthUser AuthenticatedUser caller, @RequestParam("chat_id") String peer,
                                    @RequestBody EncryptedUpload upload) {
        envelopes.requireDirect(caller.userId(), peer, upload.message());
        String id = documents.uploadSealed(caller.userId(), peer, upload.message(), upload.data());
        return Map.of("success", true, "message_id", id, "media_url", "/web/chat/document/" + id);
    }
}
