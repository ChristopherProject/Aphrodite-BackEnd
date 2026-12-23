package it.adrian.code.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Messaging operations: send, edit, delete, reply and load conversation
 * history. Sending is gated by mutual friendship and the recipient's blocked
 * list (handled by {@link SocialService}).
 */
@Service
@RequiredArgsConstructor
public class ChatService {

    public static final int MAX_MESSAGE_LENGTH = 4096;

    private final MessageRepository messages;
    private final UserRepository users;
    private final SocialService social;
    private final RestrictionService restrictions;
    private final org.springframework.beans.factory.ObjectProvider<PrivacyService> privacyProvider;
    private final RealtimeNotifier notifier;
    private final ObjectMapper mapper = new ObjectMapper();

    private static String enforceLimit(String body, String fieldName) {
        if (body == null) return "";
        String content = body.replace("%20", " ");
        if (content.length() > MAX_MESSAGE_LENGTH) {
            throw ApiException.badRequest(fieldName + " must be at most "
                    + MAX_MESSAGE_LENGTH + " characters");
        }
        return content;
    }

    /***
     *
     * @param fromId sender user id
     * @param toId recipient user id
     * @param body message text (URL-decoded inside)
     * @return the inserted message id; empty if the recipient is missing,
     *         the sender is blocked or the two users are not mutual friends.
     */
    public Optional<String> send(String fromId, String toId, String body) {
        if (!canSend(fromId, toId)) return Optional.empty();
        String content = enforceLimit(body, "message");
        String messageId = messages.insertMessage(fromId, toId, content, TimeUtil.nowFormatted());
        notifier.notifyNewMessage(toId, fromId, messageId, content);
        return Optional.of(messageId);
    }

    private boolean canSend(String fromId, String toId) {
        restrictions.assertAllowed(fromId, RestrictionService.RESTRICT_MESSAGE);
        if (users.findById(toId).isEmpty() || social.eitherBlocked(fromId, toId)) return false;
        PrivacyService privacy = privacyProvider.getIfAvailable();
        return privacy == null
                ? social.areFriends(fromId, toId)
                : privacy.canSee(toId, fromId, PrivacyService.FIELD_MESSAGES);
    }

    /***
     *
     * @param userA first participant user id (typically the caller)
     * @param userB second participant user id
     * @return the conversation as JSON nodes (each node is the raw Mongo doc).
     */
    public List<JsonNode> conversation(String userA, String userB) {
        List<JsonNode> out = new ArrayList<>();
        for (Document d : messages.conversation(userA, userB)) {
            try {
                out.add(mapper.readTree(d.toJson()));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /***
     *
     * @param messageId message to edit
     * @param callerUserId caller's id (must be the original sender)
     * @param newContent replacement text
     * @return true if the caller is the author and the update succeeded.
     */
    public boolean edit(String messageId, String callerUserId, String newContent) {
        Optional<Document> msg = messages.findById(messageId);
        if (msg.isEmpty()) return false;
        if (!callerUserId.equals(msg.get().getString("from"))) return false;
        boolean direct = isDirect(msg.get(), messageId, callerUserId);
        if (!messages.updateContent(messageId, enforceLimit(newContent, "message_content"))) return false;
        if (direct) notifyChange(msg.get(), messageId);
        return true;
    }

    /***
     *
     * @param messageId message to delete
     * @param callerUserId caller's id (must be the original sender)
     * @return true if the caller is the author and the message was removed.
     */
    public boolean delete(String messageId, String callerUserId) {
        Optional<Document> msg = messages.findById(messageId);
        if (msg.isEmpty()) return false;
        if (!callerUserId.equals(msg.get().getString("from"))) return false;
        boolean direct = isDirect(msg.get(), messageId, callerUserId);
        if (!messages.delete(messageId)) return false;
        if (direct) notifyChange(msg.get(), messageId);
        return true;
    }

    private boolean isDirect(Document doc, String id, String caller) {
        // A legacy recipient can also identify a group. Resolve before deleting.
        return doc.containsKey("group_id") ? doc.get("group_id") == null
                : messages.findDirectForParticipant(id, caller).isPresent();
    }

    private void notifyChange(Document doc, String id) {
        notifier.notifyChange(doc.getString("from"), doc.getString("to"), id);
    }

    /***
     *
     * @param messageId parent message id
     * @param callerUserId caller's id (the reply author)
     * @param content reply text (URL-decoded inside)
     * @return the generated reply id, or empty if the dialog is missing or unavailable.
     */
    public Optional<String> reply(String messageId, String callerUserId, String content) {
        Document parent = messages.findDirectForParticipant(messageId, callerUserId).orElse(null);
        if (parent == null) return Optional.empty();
        String peer = callerUserId.equals(parent.getString("from")) ? parent.getString("to") : parent.getString("from");
        if (!canSend(callerUserId, peer)) return Optional.empty();
        String text = enforceLimit(content, "content");
        var result = messages.appendReply(messageId, callerUserId, text, TimeUtil.nowFormatted());
        if (result.isPresent()) notifyChange(parent, messageId);
        return result;
    }

    /***
     *
     * @param messageId message to forward (must be visible to the caller)
     * @param callerUserId caller's id (who forwards)
     * @param targetUserId destination user id
     * @return the new message id of the forwarded copy. Empty when the message
     *         is missing, the caller cannot see it, or the social gate (block /
     *         friendship) prevents delivery to the target.
     */
    public Optional<String> forward(String messageId, String callerUserId, String targetUserId) {
        Optional<Document> orig = messages.findDirectForParticipant(messageId, callerUserId);
        if (orig.isEmpty()) return Optional.empty();
        Document doc = orig.get();
        String origFrom = doc.getString("from");
        if (!canSend(callerUserId, targetUserId) || !social.areFriends(callerUserId, targetUserId)) {
            return Optional.empty();
        }
        Map<String, Object> attribution = new LinkedHashMap<>();
        attribution.put("user_id", origFrom);
        users.findById(origFrom).ifPresent(u -> attribution.put("username", u.getString("username")));
        attribution.put("message_id", messageId);
        Document origin = new Document(attribution);
        String content = doc.getString("message");
        String id = messages.insertForwarded(callerUserId, targetUserId, content, TimeUtil.nowFormatted(), origin);
        notifier.notifyNewMessage(targetUserId, callerUserId, id, null);
        return Optional.of(id);
    }
}
