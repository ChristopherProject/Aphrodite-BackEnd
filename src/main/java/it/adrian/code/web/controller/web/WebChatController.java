package it.adrian.code.web.controller.web;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.service.CallService;
import it.adrian.code.service.DirectDeliveryService;
import it.adrian.code.service.DirectDocumentService;
import it.adrian.code.service.ChatHistoryService;
import it.adrian.code.service.ChatService;
import it.adrian.code.service.MediaService;
import it.adrian.code.service.SocialService;
import it.adrian.code.service.UserService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Browser-facing chat endpoints. The {@code /chat} page is server-rendered
 * with the friends list pre-loaded; messages and operations go through
 * {@code /web/chat/...} JSON fragments invoked by chat.js.
 */
@Controller
@RequiredArgsConstructor
public class WebChatController {

    private final CallService calls;
    private final ChatService chat;
    private final ChatHistoryService history;
    private final SocialService social;
    private final UserService users;
    private final MediaService media;
    private final DirectDocumentService documents;
    private final DirectDeliveryService delivery;
    private final DirectStateRepository states;

    /***
     *
     * @param caller authenticated user
     * @param model view model
     * @return the chat view name with the friends list pre-loaded.
     */
    @GetMapping("/chat")
    public String chatView(@AuthUser AuthenticatedUser caller, Model model) {
        model.addAttribute("me", users.me(caller.username()));
        model.addAttribute("friends", social.friendsOf(caller.userId()));
        model.addAttribute("callRingSeconds", calls.ringSeconds());
        return "chat";
    }

    /***
     *
     * @param caller authenticated user
     * @param peerId other-side user id of the conversation
     * @return the conversation as raw JSON nodes for the JS client.
     */
    @GetMapping("/web/chat/{peerId}/messages")
    @ResponseBody
    public List<JsonNode> messages(@AuthUser AuthenticatedUser caller,
                                   @PathVariable String peerId) {
        return chat.conversation(caller.userId(), peerId);
    }

    /** Use the timestamp and _id of the oldest visible item for the next page. */
    @GetMapping("/web/chat/{peerId}/history")
    @ResponseBody
    public ChatHistoryService.Page history(@AuthUser AuthenticatedUser caller,
                                           @PathVariable String peerId,
                                           @RequestParam(required = false) String before,
                                           @RequestParam(required = false) String beforeId) {
        return history.page(caller.userId(), peerId, before, beforeId);
    }

    @GetMapping("/web/chat/search")
    @ResponseBody
    public ChatHistoryService.SearchPage searchAll(@AuthUser AuthenticatedUser caller,
                                                   @RequestParam("q") String query,
                                                   @RequestParam(required = false) String before,
                                                   @RequestParam(required = false) String beforeId) {
        return history.search(query, before, beforeId,
                limit -> states.globalWindow(caller.userId(), before, beforeId, limit));
    }

    @GetMapping("/web/chat/{peerId}/search")
    @ResponseBody
    public ChatHistoryService.SearchPage search(@AuthUser AuthenticatedUser caller,
                                                 @PathVariable String peerId,
                                                 @RequestParam("q") String query,
                                                 @RequestParam(required = false) String before,
                                                 @RequestParam(required = false) String beforeId) {
        return history.search(caller.userId(), peerId, query, before, beforeId);
    }

    @PostMapping("/web/chat/{peerId}/messages/{messageId}/reaction")
    @ResponseBody
    public Map<String, Boolean> react(@AuthUser AuthenticatedUser caller, @PathVariable String peerId,
                                      @PathVariable String messageId, @RequestParam String emoji) {
        chat.react(caller.userId(), peerId, messageId, emoji);
        return Map.of("ok", true);
    }

    @PostMapping("/web/chat/{peerId}/typing")
    @ResponseBody
    public Map<String, Boolean> typing(@AuthUser AuthenticatedUser caller, @PathVariable String peerId,
                                       @RequestParam boolean typing) {
        chat.typing(caller.userId(), peerId, typing);
        return Map.of("ok", true);
    }

    @PostMapping("/web/chat/{peerId}/attachment")
    @ResponseBody
    public Map<String, Object> attachment(@AuthUser AuthenticatedUser caller, @PathVariable String peerId,
                                           @RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) throw ApiException.badRequest("missing file");
        if (DirectDocumentService.supported(file.getOriginalFilename())) {
            return Map.of("ok", true, "message_id", documents.upload(caller.userId(), peerId, file));
        }
        try (var input = file.getInputStream()) {
            var result = media.sendAttachment(input, caller.userId(), peerId, file.getContentType());
            return Map.of("ok", true, "media_url", result.url(), "message_id", result.messageId());
        }
    }

    @GetMapping("/web/chat/document/{messageId}")
    public ResponseEntity<byte[]> download(@AuthUser AuthenticatedUser caller, @PathVariable String messageId) {
        var file = documents.download(caller.userId(), messageId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(file.bytes());
    }

    @GetMapping("/web/chat/{peerId}/revisions")
    @ResponseBody
    public ChatHistoryService.Page revisions(@AuthUser AuthenticatedUser caller,
                                             @PathVariable String peerId,
                                             @RequestParam(required = false) String before,
                                             @RequestParam(required = false) String beforeId) {
        return history.revisions(caller.userId(), peerId, before, beforeId);
    }

    @GetMapping("/web/chat/{peerId}/messages/{messageId}")
    @ResponseBody
    public Document message(@AuthUser AuthenticatedUser caller, @PathVariable String peerId,
                            @PathVariable String messageId) {
        return history.message(caller.userId(), peerId, messageId);
    }

    /***
     *
     * @param caller authenticated user (the sender)
     * @param peerId recipient user id
     * @param message form param with the message body
     * @param replyTo optional id in this same direct conversation
     * @return success/error JSON.
     */
    @PostMapping("/web/chat/{peerId}/send")
    @ResponseBody
    public Object send(@AuthUser AuthenticatedUser caller,
                                    @PathVariable String peerId,
                                    @RequestParam("message") String message,
                                    @RequestParam(required = false) String replyTo,
                                    @RequestParam(required = false) String clientId,
                                    @RequestParam(required = false) String owner,
                                    @RequestParam(required = false) Long sendAt,
                                    @RequestParam(defaultValue = "0") int ttlSeconds) {
        if (clientId != null || sendAt != null || ttlSeconds != 0 || owner != null) {
            if (!caller.userId().equals(owner)) throw ApiException.forbidden("different account");
            return delivery.submit(caller.userId(), peerId, clientId, message, replyTo, sendAt, ttlSeconds);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        chat.send(caller.userId(), peerId, message, replyTo).ifPresentOrElse(
                id -> { response.put("ok", true); response.put("message_id", id); },
                () -> { response.put("ok", false); response.put("error", "cannot send message"); }
        );
        return response;
    }

    /***
     *
     * @param caller authenticated user
     * @param messageId message id to edit
     * @param content new content
     * @return success/error JSON.
     */
    @GetMapping("/web/chat/{peerId}/scheduled")
    @ResponseBody
    public List<DirectDeliveryService.ScheduledText> scheduled(@AuthUser AuthenticatedUser caller,
                                                               @PathVariable String peerId) {
        return delivery.scheduled(caller.userId(), peerId);
    }

    @DeleteMapping("/web/chat/{peerId}/scheduled/{clientId}")
    @ResponseBody
    public Map<String, Boolean> cancel(@AuthUser AuthenticatedUser caller, @PathVariable String peerId,
                                       @PathVariable String clientId) {
        return Map.of("ok", delivery.cancel(caller.userId(), peerId, clientId));
    }

    @PostMapping("/web/chat/message/{messageId}/edit")
    @ResponseBody
    public Map<String, Object> edit(@AuthUser AuthenticatedUser caller,
                                    @PathVariable String messageId,
                                    @RequestParam("content") String content) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", chat.edit(messageId, caller.userId(), content));
        return response;
    }

    /***
     *
     * @param caller authenticated user
     * @param messageId message id to delete
     * @return success/error JSON.
     */
    @DeleteMapping("/web/chat/message/{messageId}")
    @ResponseBody
    public Map<String, Object> delete(@AuthUser AuthenticatedUser caller,
                                      @PathVariable String messageId) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", chat.delete(messageId, caller.userId()));
        return response;
    }

    /***
     *
     * @param caller authenticated user (the forwarder)
     * @param messageId message id to forward
     * @param to destination user id (form param)
     * @return success flag and the new message id.
     */
    @PostMapping("/web/chat/message/{messageId}/forward")
    @ResponseBody
    public Map<String, Object> forward(@AuthUser AuthenticatedUser caller,
                                       @PathVariable String messageId,
                                       @RequestParam("to") String to) {
        Map<String, Object> response = new LinkedHashMap<>();
        chat.forward(messageId, caller.userId(), to).ifPresentOrElse(
                id -> { response.put("ok", true); response.put("message_id", id); },
                () -> response.put("ok", false)
        );
        return response;
    }

    /***
     *
     * @param caller authenticated user (the sender)
     * @param peerId recipient user id
     * @param audio multipart voice clip (typically audio/webm from MediaRecorder)
     * @return success flag and the uploaded media URL (the message body itself
     *         is the URL — the chat.js renderer detects audio URLs and shows
     *         an inline {@code <audio controls>} player).
     */
    @PostMapping("/web/chat/{peerId}/voice")
    @ResponseBody
    public Map<String, Object> voice(@AuthUser AuthenticatedUser caller,
                                     @PathVariable String peerId,
                                     @RequestParam("audio") MultipartFile audio) throws IOException {
        if (audio == null || audio.isEmpty()) throw ApiException.badRequest("missing audio");
        String contentType = audio.getContentType();
        String url = media.sendAudio(audio.getInputStream(), caller.userId(), peerId,
                contentType == null ? "audio/webm" : contentType);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", true);
        response.put("media_url", url);
        return response;
    }
}
