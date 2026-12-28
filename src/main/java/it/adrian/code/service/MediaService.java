package it.adrian.code.service;

import it.adrian.code.repository.MessageRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.util.MediaMagicValidator;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/**
 * Sending media (photo / video / audio) as chat messages: uploads the binary
 * to {@link StorageService} and writes the resulting URL as the message body.
 */
@Service
@RequiredArgsConstructor
public class MediaService {

    private final StorageService storage;
    private final MessageRepository messages;
    private final RealtimeNotifier notifier;
    private final PrivacyService privacy;
    private final RestrictionService restrictions;

    /***
     *
     * @param input raw HTTP request body
     * @param fromId sender user id
     * @param chatId recipient user id
     * @param contentType HTTP Content-Type (image/jpg, image/png, video/mp4,
     *                    audio/mpeg, audio/mp4)
     * @return the uploaded media's public URL.
     * @throws ApiException 400 on invalid type, 403-equivalent when the
     *         sender/recipient are not mutual friends or the sender is blocked.
     */
    public String sendPhoto(InputStream input, String fromId, String chatId, String contentType) {
        validateImage(contentType);
        return sendAttachment(input, fromId, chatId, contentType).url();
    }

    /***
     *
     * @param input raw HTTP request body
     * @param fromId sender user id
     * @param chatId recipient user id
     * @param contentType HTTP Content-Type (must start with video/mp4)
     * @return the uploaded media's public URL.
     */
    public String sendVideo(InputStream input, String fromId, String chatId, String contentType) {
        if (contentType == null || !contentType.startsWith("video/mp4")) {
            throw ApiException.badRequest("Invalid Content-Type. Expected video/mp4.");
        }
        return sendAttachment(input, fromId, chatId, contentType).url();
    }

    /***
     *
     * @param input raw HTTP request body
     * @param fromId sender user id
     * @param chatId recipient user id
     * @param contentType HTTP Content-Type (audio/mpeg, audio/mp4, audio/webm,
     *                    audio/ogg) — webm/ogg are produced by the browser
     *                    MediaRecorder for voice messages.
     * @return the uploaded media's public URL.
     */
    public String sendAudio(InputStream input, String fromId, String chatId, String contentType) {
        if (contentType == null || !isSupportedAudio(contentType)) {
            throw ApiException.badRequest(
                    "Invalid Content-Type. Expected audio/mpeg, audio/mp4, audio/webm or audio/ogg.");
        }
        return sendAttachment(input, fromId, chatId, contentType).url();
    }

    public record Attachment(String url, String messageId) {}

    /** Share the existing media store and magic-byte checks with the browser composer. */
    public Attachment sendAttachment(InputStream input, String from, String to, String contentType) {
        String mime = contentType == null ? "" : contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        mime = switch (mime) {
            case "image/jpg" -> "image/jpeg";
            case "audio/mp3" -> "audio/mpeg";
            case "audio/x-m4a" -> "audio/mp4";
            default -> mime;
        };
        String extension = switch (mime) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "video/mp4" -> "mp4";
            case "audio/mpeg", "audio/mp4", "audio/webm", "audio/ogg" -> audioExtension(mime);
            default -> throw ApiException.badRequest("unsupported attachment type");
        };
        guardMessageGate(from, to);
        byte[] bytes = readBytes(input);
        MediaMagicValidator.assertMatches(bytes, mime);
        String folder = mime.startsWith("image/") ? "photo" : mime.startsWith("video/") ? "video" : "audio";
        String url = storage.upload(bytes, from, extension, mime, folder);
        String id = storage.isLocal()
                ? messages.insertAsset(from, to, url, TimeUtil.nowFormatted())
                : messages.insertMessage(from, to, url, TimeUtil.nowFormatted());
        notifier.notifyNewMessage(to, from, id, null);
        return new Attachment(url, id);
    }

    private boolean isSupportedAudio(String contentType) {
        return contentType.startsWith("audio/mpeg")
                || contentType.startsWith("audio/mp4")
                || contentType.startsWith("audio/webm")
                || contentType.startsWith("audio/ogg");
    }

    private String audioExtension(String contentType) {
        if (contentType.startsWith("audio/mpeg")) return "mp3";
        if (contentType.startsWith("audio/mp4")) return "m4a";
        if (contentType.startsWith("audio/ogg")) return "ogg";
        return "webm";
    }

    /***
     *
     * @param input raw HTTP request body
     * @param userId caller's user id
     * @param contentType HTTP Content-Type (image/jpg or image/png)
     * @return the uploaded image URL (caller writes it to the user document).
     */
    public String uploadProfilePhoto(InputStream input, String userId, String contentType) {
        validateImage(contentType);
        byte[] bytes = readBytes(input);
        MediaMagicValidator.assertMatches(bytes, contentType);
        String ext = contentType.contains("png") ? "png" : "jpg";
        return storage.upload(bytes, userId, ext, contentType, "profile_pic");
    }

    /***
     *
     * @param input raw HTTP request body
     * @param userId caller's user id
     * @param contentType HTTP Content-Type (image/* or video/mp4)
     * @return the uploaded media URL (caller persists it on the story doc).
     */
    public StoryUpload uploadStoryMedia(InputStream input, String userId, String contentType) {
        if (contentType == null) throw ApiException.badRequest("missing Content-Type");
        String ext;
        String folder = "story";
        if (contentType.startsWith("image/png")) ext = "png";
        else if (contentType.startsWith("image/jpg") || contentType.startsWith("image/jpeg")) ext = "jpg";
        else if (contentType.startsWith("video/mp4")) ext = "mp4";
        else throw ApiException.badRequest("Invalid Content-Type for story.");
        byte[] bytes = readBytes(input);
        MediaMagicValidator.assertMatches(bytes, contentType);
        String url = storage.upload(bytes, userId, ext, contentType, folder);
        return new StoryUpload(url, contentType);
    }

    private void validateImage(String contentType) {
        if (contentType == null
                || !(contentType.startsWith("image/jpg")
                || contentType.startsWith("image/jpeg")
                || contentType.startsWith("image/png"))) {
            throw ApiException.badRequest("Invalid Content-Type. Expected image/jpg or image/png.");
        }
    }

    void guardMessageGate(String fromId, String toId) {
        restrictions.assertAllowed(fromId, RestrictionService.RESTRICT_MEDIA);
        restrictions.assertAllowed(fromId, RestrictionService.RESTRICT_MESSAGE);
        // Attachments, like forwarded messages, require a mutual relationship and message permission.
        if (!privacy.canMessage(fromId, toId, true)) {
            throw ApiException.badRequest("cannot send media. Check you are friends with this user.");
        }
    }

    private byte[] readBytes(InputStream input) {
        try {
            int limit = 50 * 1024 * 1024;
            byte[] data = input.readNBytes(limit + 1);
            if (data.length > limit) throw ApiException.badRequest("attachment too large");
            return data;
        } catch (IOException e) {
            throw ApiException.badRequest("failed to read upload body");
        }
    }

    public record StoryUpload(String mediaUrl, String mediaType) {}
}
