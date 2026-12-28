package it.adrian.code.service;

import it.adrian.code.repository.MessageRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;

/** Bounded history and individual updates for the browser's active direct chat. */
@Service
@RequiredArgsConstructor
public class ChatHistoryService {

    private static final int PAGE_SIZE = 50;
    private static final int SEARCH_SCAN = 200;
    private static final int SEARCH_HITS = 25;
    private final MessageRepository messages;

    public record Page(List<Document> items, boolean hasMore) {}
    public record SearchPage(List<Document> items, boolean hasMore, String before, String beforeId) {}

    /**
     * Search older rows and channels in a bounded, keyset-paged window in memory,
     * with no text index or server-side regular expression on sensitive message bodies.
     * The cursor advances even when this particular window contains zero matches.
     */
    public SearchPage search(String userId, String peerId, String query, String before, String beforeId) {
        return search(query, before, beforeId, limit -> messages.searchWindow(userId, peerId, before, beforeId, limit));
    }

    public SearchPage search(String query, String before, String beforeId, IntFunction<List<Document>> window) {
        validateCursor(before, beforeId);
        if (query == null || query.isBlank() || query.length() > 200) {
            throw ApiException.badRequest("expected 1–200 characters");
        }
        String needle = query.strip().toLowerCase(Locale.ROOT);
        var rows = window.apply(SEARCH_SCAN + 1);
        var hits = new ArrayList<Document>();
        int scanned = 0;
        while (scanned < Math.min(rows.size(), SEARCH_SCAN) && hits.size() < SEARCH_HITS) {
            var row = rows.get(scanned++);
            String text = row.getString("message");
            if (text != null && !ChatEnvelopeService.encrypted(text)
                    && text.toLowerCase(Locale.ROOT).contains(needle)) hits.add(row);
        }
        if (scanned == rows.size()) return new SearchPage(hits, false, null, null);
        Document cursor = rows.get(scanned - 1);
        return new SearchPage(hits, true, cursor.getString("timestamp"), cursor.getString("_id"));
    }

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
