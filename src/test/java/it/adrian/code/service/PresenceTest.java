package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.controller.api.UserController;
import it.adrian.code.web.controller.web.WebPresenceController;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PresenceTest {
    private final AuthenticatedUser caller = new AuthenticatedUser("me", "name", "user");

    @Test
    void bothSingleStatusRoutesSupplyTheRequesterId() {
        var users = mock(UserService.class);
        Map<String, Object> status = Map.of("is_online", false, "last_seen", "private");
        when(users.getStatus("peer", "me")).thenReturn(Optional.of(status));
        assertEquals(status, new WebPresenceController(users).status(caller, "peer"));
        assertEquals(status, new UserController(users, null).getStatus(caller, "peer").getBody());
        verify(users, times(2)).getStatus("peer", "me");
    }

    @Test
    void contactListAndPresenceTakeTwoReadsIncludingMutualAndDefaultPolicies() {
        var repo = mock(UserRepository.class);
        var props = new AphroditeProperties();
        props.setOnlineThresholdSeconds(300);
        var users = new UserService(repo, null, props, null);
        var ids = List.of("one", "both", "none", "everyone", "never", "gone", "me");
        long now = TimeUtil.nowSeconds();
        when(repo.getFriends("me")).thenReturn(ids);
        when(repo.findContactStatuses("me", Set.copyOf(ids))).thenReturn(List.of(
                new Document("_id", "one").append("last_seen", now).append("mutual", false),
                new Document("_id", "both").append("last_seen", now).append("mutual", true),
                new Document("_id", "none").append("last_seen", now).append("mutual", true).append("policy", "nobody"),
                new Document("_id", "everyone").append("last_seen", 1L).append("policy", "everyone"),
                new Document("_id", "never").append("mutual", true).append("policy", "friends"),
                new Document("_id", "me").append("last_seen", now).append("policy", "nobody")));
        var batch = new WebPresenceController(users).statuses(caller);
        assertEquals(Map.of("is_online", false, "last_seen", "private"), batch.get("one"));
        assertEquals(batch.get("one"), batch.get("none"));
        assertEquals(Map.of("is_online", true, "last_seen", now), batch.get("both"));
        assertEquals(batch.get("both"), batch.get("me"));
        assertEquals(Map.of("is_online", false, "last_seen", 1L), batch.get("everyone"));
        assertEquals(Map.of("is_online", false, "last_seen", "never"), batch.get("never"));
        assertFalse(batch.containsKey("gone"));
        verify(repo).getFriends("me");
        verify(repo).findContactStatuses("me", Set.copyOf(ids));
        verifyNoMoreInteractions(repo);
    }

    @Test
    void emptyContactsAvoidSecondRead() {
        var repo = mock(UserRepository.class);
        assertTrue(new UserService(repo, null, null, null).contactStatuses("me").isEmpty());
        verify(repo).getFriends("me");
        verifyNoMoreInteractions(repo);
    }
}
