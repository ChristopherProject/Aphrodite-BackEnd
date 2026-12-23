package it.adrian.code.service;

import it.adrian.code.repository.MessageRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Bounded history and individual updates for the browser's active direct chat. */
@Service
@RequiredArgsConstructor
public class ChatHistoryService {

    private static final int PAGE_SIZE = 50;
    private final MessageRepository messages;

    public record Page(List<Document> items, boolean hasMore) {}

    public Page page(String userId, String peerId, String before, String beforeId) {
        validateCursor(before, beforeId);
        return toPage(messages.directPage(userId, peerId, before, beforeId, PAGE_SIZE + 1));
    }

    public Page revisions(String userId, String peerId, String before, String beforeId) {
        validateCursor(before, beforeId);
        return toPage(messages.directRevisions(userId, peerId, before, beforeId, PAGE_SIZE + 1));
    }

    private void validateCursor(String before, String beforeId) {
        if ((before == null) != (beforeId == null)
                || (before != null && (before.isBlank() || beforeId.isBlank()))) {
            throw ApiException.badRequest("before and beforeId must be supplied together and non-empty");
        }
    }

    private Page toPage(List<Document> rows) {
        List<Document> items = new ArrayList<>(rows.subList(0, Math.min(PAGE_SIZE, rows.size())));
        Collections.reverse(items);
        return new Page(items, rows.size() > PAGE_SIZE);
    }

    public Document message(String userId, String peerId, String messageId) {
        return messages.findDirectMessage(userId, peerId, messageId)
                .orElseThrow(() -> ApiException.notFound("message not found"));
    }
}
