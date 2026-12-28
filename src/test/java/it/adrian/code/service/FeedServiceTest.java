package it.adrian.code.service;

import it.adrian.code.repository.PostRepository;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
        verify(users).authorProfiles("viewer", Set.of("a"));
        verifyNoMoreInteractions(users);

        var last = feed.page("viewer", null, (Long) page.get("nextCursor"), (String) page.get("nextCursorId"), 1);
        var items = (List<?>) last.get("items");
        assertEquals("2000001", ((Map<?, ?>) items.get(0)).get("post_id"));
        assertNull(last.get("nextCursor"));
        assertNull(last.get("nextCursorId"));
    }

    @Test
    void fetchesDistinctAuthorsOnceAndKeepsPostsFromMissingAuthors() {
        Document first = new Document("_id", "3").append("author_id", "a").append("comment_count", 17);
        Document second = new Document("_id", "2").append("author_id", "a");
        Document third = new Document("_id", "1").append("author_id", "deleted");
        when(posts.page(null, null, null, 21)).thenReturn(List.of(first, second, third));
        Set<String> ids = Set.of("a", "deleted");
        when(users.authorProfiles("viewer", ids)).thenReturn(Map.of("a", new UserService.AuthorProfile("Alice", "/alice.png")));

        var items = (List<?>) feed.page("viewer", null, null, null, null).get("items");
        assertEquals(3, items.size());
        assertEquals(17, ((Map<?, ?>) items.get(0)).get("comment_count"));
        assertEquals("Alice", ((Map<?, ?>) items.get(0)).get("author_username"));
        assertEquals("/alice.png", ((Map<?, ?>) items.get(1)).get("author_profile_pic"));
        assertEquals("deleted", ((Map<?, ?>) items.get(2)).get("author_id"));
        assertFalse(((Map<?, ?>) items.get(2)).containsKey("author_username"));
        verify(users).authorProfiles("viewer", ids);
        verifyNoMoreInteractions(users);
    }

    @Test
    void olderCommentsStayStableWhenNewOnesAreAppendedBetweenPages() {
        Document c3 = new Document("comment_id", "3").append("author_id", "a").append("content", "Latest");
        Document c2 = new Document("comment_id", "2").append("author_id", "a");
        Document c1 = new Document("comment_id", "1").append("author_id", "b");
        when(posts.comments("p", null, 2)).thenReturn(Optional.of(new PostRepository.CommentSlice(List.of(c3, c2), 3)));
        when(posts.comments("p", 1, 2)).thenReturn(Optional.of(new PostRepository.CommentSlice(List.of(c1), 4)));
        when(users.authorProfiles("viewer", Set.of("a"))).thenReturn(Map.of("a", new UserService.AuthorProfile("Alice", null)));

        var first = feed.comments("viewer", "p", null, 2);
        assertEquals(1, first.nextBefore());
        assertEquals(3, first.total());
        assertEquals("Alice", first.items().get(0).get("author_username"));
        assertEquals("Latest", first.items().get(0).get("content"));
        assertEquals("2", first.items().get(1).get("comment_id"));
        var last = feed.comments("viewer", "p", first.nextBefore(), 2);
        assertEquals(4, last.total());
        assertEquals("1", last.items().get(0).get("comment_id"));
        assertNull(last.nextBefore());
        verify(users).authorProfiles("viewer", Set.of("a"));
        verify(users).authorProfiles("viewer", Set.of("b"));
        verifyNoMoreInteractions(users);
    }

    @Test
    void boundsPageSizeAndDistinguishesEmptyCommentsFromMissingPost() {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () -> feed.comments("viewer", "p", 0, 3)).getStatus());
        verifyNoInteractions(posts);
        when(posts.comments("p", null, 50)).thenReturn(Optional.of(new PostRepository.CommentSlice(List.of(), 0)));
        var empty = feed.comments("viewer", "p", null, 500);
        assertTrue(empty.items().isEmpty());
        assertNull(empty.nextBefore());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class, () -> feed.comments("viewer", "gone", null, null)).getStatus());
        verify(posts).comments("gone", null, 20);
        verifyNoInteractions(users);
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
