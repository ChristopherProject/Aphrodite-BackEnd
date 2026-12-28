package it.adrian.code.service;

import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminPrivacyTest {
    @Test
    void reportModerationDoesNotEnableBrowsingPrivateHistory() {
        var users = mock(UserRepository.class);
        var chats = mock(ChatService.class);
        var admin = new AdminService(users, chats, mock(SocialService.class));
        var moderator = new AuthenticatedUser("moderator", "moderator", "admin");
        admin.requireAdmin(moderator);
        assertFalse(admin.inspectionEnabled());
        assertThrows(ApiException.class, () -> admin.ghostInspect(moderator, "a"));
        assertThrows(ApiException.class, () -> admin.ghostConversation(moderator, "a", "b"));
        verifyNoInteractions(users, chats);
    }
}
