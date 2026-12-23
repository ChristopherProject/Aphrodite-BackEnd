package it.adrian.code.service;

import it.adrian.code.repository.PostRepository;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FeedServiceTest {

    private final PostRepository posts = mock(PostRepository.class);
    private final UserService users = mock(UserService.class);
    private final FeedService feed = new FeedService(posts, mock(MediaService.class), users,
            mock(SocialService.class), mock(RestrictionService.class));

    @Test
    void cursorUsesLastVisiblePostAndStopsOnAnExactlyFullFinalPage() {
        Document first = new Document("_id", "2000002").append("author_id", "a").append("created_at", 42L);
        Document second = new Document("_id", "2000001").append("author_id", "b").append("created_at", 42L);
        when(posts.page(null, null, null, 2)).thenReturn(List.of(first, second));
        when(posts.page(null, 42L, "2000002", 2)).thenReturn(List.of(second));

        var page = feed.page("viewer", null, null, null, 1);
        assertEquals(1, ((List<?>) page.get("items")).size());
        assertEquals(42L, page.get("nextCursor"));
        assertEquals("2000002", page.get("nextCursorId"));
        verify(users, never()).findById("b");

        var last = feed.page("viewer", null, (Long) page.get("nextCursor"), (String) page.get("nextCursorId"), 1);
        var items = (List<?>) last.get("items");
        assertEquals("2000001", ((Map<?, ?>) items.get(0)).get("post_id"));
        assertNull(last.get("nextCursor"));
        assertNull(last.get("nextCursorId"));
    }

    @Test
    void rejectsCursorIdWithoutTimestamp() {
        assertThrows(ApiException.class, () -> feed.page("viewer", null, null, "2000002", 1));
        verifyNoInteractions(posts);
    }

    @Test
    void repostOfARepostKeepsOriginalTextMediaAndAttribution() {
        Document original = new Document("post_id", "original").append("author_id", "a")
                .append("author_username", "Alice").append("content", "Sunset")
                .append("media_url", "/sunset.png").append("media_type", "image/png");
        Document repost = new Document("_id", "share").append("author_id", "b")
                .append("content", "").append("reposted_from", original);
        when(posts.findById("share")).thenReturn(Optional.of(repost));
        when(posts.createRepost("c", original)).thenReturn("next");

        assertEquals(Optional.of("next"), feed.repost("c", "share"));
        verify(posts).createRepost("c", original);
    }
}
