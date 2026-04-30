package it.adrian.code.web.controller.api;

import it.adrian.code.service.MediaService;
import it.adrian.code.service.UserService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sending media (photo, video, audio) as chat messages. The HTTP request body
 * carries the raw binary; the {@code chat_id} query parameter selects the
 * recipient.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class MediaController {

    private final MediaService media;
    private final UserService users;

    /***
     *
     * @param caller authenticated user (the sender)
     * @param chatId recipient user id
     * @param contentType HTTP Content-Type (image/jpg, image/jpeg or image/png)
     * @param request incoming request whose body is the image binary
     * @return success payload with recipient username and the uploaded URL.
     */
    @PostMapping("/sendPhoto")
    public ResponseEntity<Map<String, Object>> sendPhoto(@AuthUser AuthenticatedUser caller,
                                                         @RequestParam("chat_id") String chatId,
                                                         @RequestHeader("Content-Type") String contentType,
                                                         HttpServletRequest request) throws IOException {
        validateRecipient(chatId);
        String url = media.sendPhoto(request.getInputStream(), caller.userId(), chatId, contentType);
        return ResponseEntity.ok(success("photo", chatId, url));
    }

    /***
     *
     * @param caller authenticated user (the sender)
     * @param chatId recipient user id
     * @param contentType HTTP Content-Type (must start with video/mp4)
     * @param request incoming request whose body is the video binary
     * @return success payload with recipient username and the uploaded URL.
     */
    @PostMapping("/sendVideo")
    public ResponseEntity<Map<String, Object>> sendVideo(@AuthUser AuthenticatedUser caller,
                                                         @RequestParam("chat_id") String chatId,
                                                         @RequestHeader("Content-Type") String contentType,
                                                         HttpServletRequest request) throws IOException {
        validateRecipient(chatId);
        String url = media.sendVideo(request.getInputStream(), caller.userId(), chatId, contentType);
        return ResponseEntity.ok(success("video", chatId, url));
    }

    /***
     *
     * @param caller authenticated user (the sender)
     * @param chatId recipient user id
     * @param contentType HTTP Content-Type (audio/mpeg or audio/mp4)
     * @param request incoming request whose body is the audio binary
     * @return success payload with recipient username and the uploaded URL.
     */
    @PostMapping("/sendAudio")
    public ResponseEntity<Map<String, Object>> sendAudio(@AuthUser AuthenticatedUser caller,
                                                         @RequestParam("chat_id") String chatId,
                                                         @RequestHeader("Content-Type") String contentType,
                                                         HttpServletRequest request) throws IOException {
        validateRecipient(chatId);
        String url = media.sendAudio(request.getInputStream(), caller.userId(), chatId, contentType);
        return ResponseEntity.ok(success("audio", chatId, url));
    }

    private void validateRecipient(String chatId) {
        if (users.findById(chatId).isEmpty()) {
            throw ApiException.badRequest("Recipient user not found.");
        }
    }

    private Map<String, Object> success(String mediaKind, String chatId, String url) {
        String recipient = users.findById(chatId).map(u -> (String) u.get("username")).orElse(chatId);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", mediaKind + " sent to " + recipient);
        response.put("media_url", url);
        return response;
    }
}
