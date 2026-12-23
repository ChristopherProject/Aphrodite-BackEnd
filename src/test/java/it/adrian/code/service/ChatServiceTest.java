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
import it.adrian.code.repository.UserRepository.MessageRelationship;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {
    @Mock MessageRepository messages;
    @Mock UserRepository users;
    @Mock RestrictionService restrictions;
    @Mock SocialService social;
    @Mock RealtimeNotifier notifier;
    private ChatService chat;

    @BeforeEach
    void setUp() {
        chat = new ChatService(messages, users, restrictions, new PrivacyService(users, social), notifier);
    }

    @Test
    void directMessagesRespectReciprocityAndTheChosenAudience() {
        var policy = new PrivacyService(users, social);
        when(users.messageRelationship("a", "b"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new MessageRelationship(false, false, null)))
                .thenReturn(Optional.of(new MessageRelationship(false, false, "everyone")))
                .thenReturn(Optional.of(new MessageRelationship(false, true, "nobody")))
                .thenReturn(Optional.of(new MessageRelationship(true, true, "everyone")))
                .thenReturn(Optional.of(new MessageRelationship(false, true, "friends")));
        assertFalse(policy.canMessage("a", "b", false));
        assertFalse(policy.canMessage("a", "b", false));
        assertTrue(policy.canMessage("a", "b", false));
        assertFalse(policy.canMessage("a", "b", false));
        assertFalse(policy.canMessage("a", "b", false));
        assertTrue(policy.canMessage("a", "b", true));
        verifyNoInteractions(social);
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
        when(users.messageRelationship("b", "a"))
                .thenReturn(Optional.of(new MessageRelationship(false, true, null)))
                .thenReturn(Optional.of(new MessageRelationship(true, true, null)));
        when(messages.appendReply(eq("m"), eq("b"), eq("text"), anyString())).thenReturn(Optional.of("r"));
        assertEquals(Optional.of("r"), chat.reply("m", "b", "text"));

        assertTrue(chat.reply("m", "b", "text").isEmpty());
        assertTrue(chat.reply("m", "c", "text").isEmpty());
        verify(messages).appendReply(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void publicMessagePolicyDoesNotRemoveFriendRequirementForForwarding() {
        Document parent = new Document("from", "a").append("to", "b");
        when(messages.findDirectForParticipant("m", "b")).thenReturn(Optional.of(parent));
        when(users.messageRelationship("b", "c"))
                .thenReturn(Optional.of(new MessageRelationship(false, false, "everyone")));
        assertTrue(chat.forward("m", "b", "c").isEmpty());
        verify(messages, never()).insertForwarded(any(), any(), any(), any(), any());
    }
}
