package it.adrian.code.service;

import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {
    @Mock MessageRepository messages;
    @Mock UserRepository users;
    @Mock RestrictionService restrictions;
    @Mock SocialService social;
    @Mock ObjectProvider<PrivacyService> privacyProvider;
    @Mock RealtimeNotifier notifier;
    private ChatService chat;

    @BeforeEach
    void setUp() {
        chat = new ChatService(messages, users, social, restrictions, privacyProvider, notifier);
    }

    @Test
    void onlySuccessfulDirectMutationsNotifyThePair() {
        Document dm = new Document("from", "a").append("to", "b").append("group_id", null);
        when(messages.findById("m")).thenReturn(Optional.of(dm));
        when(messages.updateContent("m", "ok")).thenReturn(true);
        assertTrue(chat.edit("m", "a", "ok"));
        verify(notifier).notifyChange("a", "b", "m");
        chat.delete("m", "a"); // No matching row at write time.

        when(messages.findById("g")).thenReturn(Optional.of(new Document(dm).append("group_id", "b")));
        when(messages.delete("g")).thenReturn(true);
        assertTrue(chat.delete("g", "a"));
        verifyNoMoreInteractions(notifier);
    }

    @Test
    void participantCanReplyOnlyWhileTheOtherSideAllowsMessages() {
        Document parent = new Document("from", "a").append("to", "b");
        when(messages.findDirectForParticipant("m", "b")).thenReturn(Optional.of(parent));
        when(users.findById("a")).thenReturn(Optional.of(new Document()));
        when(social.areFriends("b", "a")).thenReturn(true);
        when(messages.appendReply(eq("m"), eq("b"), eq("text"), anyString())).thenReturn(Optional.of("r"));
        assertEquals(Optional.of("r"), chat.reply("m", "b", "text"));

        when(social.eitherBlocked("b", "a")).thenReturn(true);
        assertTrue(chat.reply("m", "b", "text").isEmpty());
        assertTrue(chat.reply("m", "c", "text").isEmpty());
        verify(messages).appendReply(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void publicMessagePolicyDoesNotRemoveFriendRequirementForForwarding() {
        Document parent = new Document("from", "a").append("to", "b");
        when(messages.findDirectForParticipant("m", "b")).thenReturn(Optional.of(parent));
        when(users.findById("c")).thenReturn(Optional.of(new Document()));
        PrivacyService privacy = mock(PrivacyService.class);
        when(privacyProvider.getIfAvailable()).thenReturn(privacy);
        when(privacy.canSee("c", "b", PrivacyService.FIELD_MESSAGES)).thenReturn(true);
        assertTrue(chat.forward("m", "b", "c").isEmpty());
        verify(messages, never()).insertForwarded(any(), any(), any(), any(), any());
    }
}
