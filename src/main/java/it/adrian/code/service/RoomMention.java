package it.adrian.code.service;

/** Metadata only. Notification handlers must check current membership before displaying content. */
public record RoomMention(String recipient, String sender, String roomId, String messageId, boolean channel) {}
