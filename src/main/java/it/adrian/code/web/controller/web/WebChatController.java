package it.adrian.code.web.controller.web;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.service.ChatService;
import it.adrian.code.service.SocialService;
import it.adrian.code.service.UserService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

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

    private final ChatService chat;
    private final SocialService social;
    private final UserService users;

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

    /***
     *
     * @param caller authenticated user (the sender)
     * @param peerId recipient user id
     * @param message form param with the message body
     * @return success/error JSON.
     */
    @PostMapping("/web/chat/{peerId}/send")
    @ResponseBody
    public Map<String, Object> send(@AuthUser AuthenticatedUser caller,
                                    @PathVariable String peerId,
                                    @RequestParam("message") String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        chat.send(caller.userId(), peerId, message).ifPresentOrElse(
                id -> {
                    response.put("ok", true);
                    response.put("message_id", id);
                },
                () -> {
                    response.put("ok", false);
                    response.put("error", "cannot send message");
                }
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
}
