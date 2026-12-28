package it.adrian.code.web.controller.api;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.service.ChatService;
import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.UserService;
import it.adrian.code.web.dto.EditMessageRequest;
import it.adrian.code.web.dto.SendMessageRequest;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Chat messaging endpoints (send / edit / delete / reply / fetch updates).
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chat;
    private final ChatEnvelopeService envelopes;
    private final UserService users;

    /***
     *
     * @param caller authenticated user (the sender)
     * @param chatId recipient user id (passed via {@code chat_id} query param)
     * @param body the message body to send
     * @return success message including recipient's username, or an error.
     */
    @PostMapping("/sendMessage")
    public ResponseEntity<Map<String, Object>> sendMessage(@AuthUser AuthenticatedUser caller,
                                                           @RequestParam("chat_id") String chatId,
                                                           @Valid @RequestBody SendMessageRequest body) {
        Map<String, Object> response = new LinkedHashMap<>();
        envelopes.requireDirect(caller.userId(), chatId, body.message());
        if (chat.send(caller.userId(), chatId, body.message()).isPresent()) {
            String recipient = users.findById(chatId).map(u -> (String) u.get("username")).orElse(chatId);
            response.put("success", "message sent to " + recipient);
        } else {
            response.put("error", "cannot sent message to this user please check your request data");
        }
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (must be the message author)
     * @param messageId message id to edit (query param)
     * @param body new message content
     * @return success/error status.
     */
    @PostMapping("/editMessage")
    public ResponseEntity<Map<String, Object>> editMessage(@AuthUser AuthenticatedUser caller,
                                                           @RequestParam("message_id") String messageId,
                                                           @Valid @RequestBody EditMessageRequest body) {
        Map<String, Object> response = new LinkedHashMap<>();
        envelopes.requireDirect(caller.userId(), chat.directPeer(caller.userId(), messageId), body.message_content());
        if (chat.edit(messageId, caller.userId(), body.message_content())) {
            response.put("success", "message updated correctly");
        } else {
            response.put("error", "cannot edit message invalid request");
        }
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (must be the message author)
     * @param messageId message id to delete (query param)
     * @return success/error status.
     */
    @GetMapping("/deleteMessage")
    public ResponseEntity<Map<String, Object>> deleteMessage(@AuthUser AuthenticatedUser caller,
                                                             @RequestParam("message_id") String messageId) {
        Map<String, Object> response = new LinkedHashMap<>();
        if (chat.delete(messageId, caller.userId())) {
            response.put("success", "message deleted correctly");
        } else {
            response.put("error", "cannot deleted message invalid request");
        }
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user
     * @param chatId other-side user id of the conversation (query param)
     * @return the conversation as an array of message JSON nodes.
     */
    @io.swagger.v3.oas.annotations.Operation(summary = "Read the full direct conversation with one peer")
    @GetMapping("/getUpdate")
    public ResponseEntity<List<JsonNode>> getUpdate(@AuthUser AuthenticatedUser caller,
                                                    @RequestParam("chat_id") String chatId) {
        return ResponseEntity.ok(chat.conversation(caller.userId(), chatId));
    }

    /***
     *
     * @param caller authenticated user (the forwarder)
     * @param messageId message to forward (query param)
     * @param chatId destination user id (query param)
     * @return success payload with the new message id, or error.
     */
    @PostMapping("/forwardMessage")
    public ResponseEntity<Map<String, Object>> forward(@AuthUser AuthenticatedUser caller,
                                                       @RequestParam("message_id") String messageId,
                                                       @RequestParam("chat_id") String chatId,
                                                       @Valid @RequestBody SendMessageRequest body) {
        envelopes.requireDirect(caller.userId(), chatId, body.message());
        Map<String, Object> response = new LinkedHashMap<>();
        chat.forward(messageId, caller.userId(), chatId, body.message()).ifPresentOrElse(
                id -> {
                    response.put("success", "message forwarded");
                    response.put("message_id", id);
                },
                () -> response.put("error", "cannot forward message")
        );
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (the reply author)
     * @param messageId parent message id (query param)
     * @param content reply text (query param, URL-encoded spaces handled)
     * @return success payload with reply id and content, or error.
     */
    @GetMapping("/replyMessage")
    public ResponseEntity<Map<String, Object>> replyMessage(@AuthUser AuthenticatedUser caller,
                                                            @RequestParam("message_id") String messageId,
                                                            @RequestParam("content") String content) {
        Map<String, Object> response = new LinkedHashMap<>();
        envelopes.requireDirect(caller.userId(), chat.directPeer(caller.userId(), messageId), content);
        chat.reply(messageId, caller.userId(), content).ifPresentOrElse(
                replyId -> {
                    response.put("state", "success");
                    response.put("reply_id", replyId);
                    response.put("reply_content", content.replace("%20", " "));
                },
                () -> {
                    response.put("state", "failed");
                    response.put("error", "invalid request, check your parameters");
                }
        );
        return ResponseEntity.ok(response);
    }
}
