package it.adrian.code.web.controller.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.service.ChatHistoryService;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** Authenticated web conversation state. The browser never supplies its own identity or a timestamp. */
@RestController
@RequestMapping("/web/chat")
@RequiredArgsConstructor
public class WebInboxController {
    private static final int MAX_BATCH = 250;
    private static final int MAX_ID = 128;
    private final DirectStateRepository states;
    private final RealtimeNotifier notifier;
    private final ObjectMapper mapper;
    private final it.adrian.code.service.PrivacyService privacy;

    @GetMapping("/folders")
    public DirectStateRepository.FolderList folders(@AuthUser AuthenticatedUser caller) {
        return states.folders(caller.userId());
    }

    @PutMapping("/folders")
    public DirectStateRepository.FolderList folders(@AuthUser AuthenticatedUser caller,
                                                    @RequestBody DirectStateRepository.FolderList list) {
        var saved = states.saveFolders(caller.userId(), list);
        notifier.notifyChatState(caller.userId(), caller.userId(), false);
        return saved;
    }

    @GetMapping("/inbox")
    public Map<String, Document> inbox(@AuthUser AuthenticatedUser caller,
                                       @RequestParam(required = false) String peerId) {
        return states.inbox(caller.userId(), peerId);
    }

    /** A bounded, newest-first window for local search. Only the cursor crosses the network. */
    @GetMapping("/window")
    public ChatHistoryService.SearchPage window(@AuthUser AuthenticatedUser caller,
                                               @RequestParam(required = false) String before,
                                               @RequestParam(required = false) String beforeId) {
        if ((before == null) != (beforeId == null)
                || before != null && (before.isBlank() || beforeId.isBlank()
                    || before.length() > MAX_ID || beforeId.length() > MAX_ID)) {
            throw ApiException.badRequest("invalid search cursor");
        }
        int size = 50;
        var rows = states.globalWindow(caller.userId(), before, beforeId, size + 1);
        if (rows.size() <= size) return new ChatHistoryService.SearchPage(rows, false, null, null);
        Document cursor = rows.get(size - 1);
        return new ChatHistoryService.SearchPage(rows.subList(0, size), true,
                cursor.getString("timestamp"), cursor.getString("_id"));
    }

    @PostMapping("/{peerId}/preferences")
    public Map<String, Boolean> preferences(@AuthUser AuthenticatedUser caller, @PathVariable String peerId,
                                           @RequestParam(required = false) Boolean pinned,
                                           @RequestParam(required = false) Boolean archived,
                                           @RequestParam(required = false) Boolean muted) {
        if (pinned == null && archived == null && muted == null) {
            throw ApiException.badRequest("missing preference");
        }
        if (!states.preferences(caller.userId(), peerId, pinned, archived, muted)) {
            throw ApiException.notFound("contact not found");
        }
        notifier.notifyChatState(caller.userId(), peerId, false);
        return Map.of("ok", true);
    }

    @PostMapping("/{peerId}/receipt")
    public Map<String, Boolean> receipt(@AuthUser AuthenticatedUser caller, @PathVariable String peerId,
                                        @RequestParam String messageId, @RequestParam(defaultValue = "false") boolean read) {
        return acknowledge(caller.userId(), Map.of(checked(peerId), checked(messageId)), read);
    }

    /** The form field is a JSON object mapping peer ids to incoming message ids. */
    @PostMapping("/delivered")
    public Map<String, Boolean> delivered(@AuthUser AuthenticatedUser caller, @RequestParam String batch) {
        if (batch.length() > MAX_BATCH * (2 * MAX_ID + 8)) throw ApiException.badRequest("delivery batch too large");
        JsonNode node;
        try {
            node = mapper.readTree(batch);
        } catch (JsonProcessingException e) {
            throw ApiException.badRequest("invalid delivery batch");
        }
        if (node == null || !node.isObject() || node.size() > MAX_BATCH) {
            throw ApiException.badRequest("expected at most " + MAX_BATCH + " deliveries");
        }
        Map<String, String> pairs = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> pairs.put(checked(entry.getKey()), checked(entry.getValue().textValue())));
        return acknowledge(caller.userId(), pairs, false);
    }

    private Map<String, Boolean> acknowledge(String user, Map<String, String> pairs, boolean read) {
        // A stale event, duplicate receipt or message deleted in flight is an idempotent no-op.
        // A read receipt is always for one peer. Delivery-only acknowledgements may be batched.
        String peer = read ? pairs.keySet().iterator().next() : null;
        if (read && !privacy.canSee(user, peer, "read_receipts")) {
            if (!states.acknowledge(user, pairs, true, true).isEmpty()) notifier.notifyChatState(user, peer, false);
        } else {
            var changed = states.acknowledge(user, pairs, read);
            if (!changed.isEmpty()) notifier.notifyReceipts(user, changed);
        }
        return Map.of("ok", true);
    }

    private static String checked(String id) {
        if (id == null || id.isBlank() || id.length() > MAX_ID) throw ApiException.badRequest("invalid receipt id");
        return id;
    }
}
