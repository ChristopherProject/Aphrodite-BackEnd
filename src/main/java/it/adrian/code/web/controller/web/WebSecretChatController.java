package it.adrian.code.web.controller.web;

import it.adrian.code.service.SecretChatService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Browser endpoints for secret-chat key exchange. No message content is ever
 * accepted here — ciphertext travels only over the signaling relay.
 */
@RestController
@RequiredArgsConstructor
public class WebSecretChatController {

    private final SecretChatService secretChat;

    /***
     * @param caller authenticated user
     * @param body   {@code {publicKey}} versioned public key
     * @return success ack.
     */
    @PostMapping("/web/secret-chat/keys")
    @ResponseBody
    public Map<String, Object> registerKey(@AuthUser AuthenticatedUser caller,
                                           @RequestBody Map<String, String> body) {
        secretChat.registerPublicKey(caller.userId(), body.get("publicKey"));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", true);
        return response;
    }

    /***
     * @param caller authenticated user
     * @return own registered public key, if present.
     */
    @GetMapping("/web/secret-chat/keys/me")
    @ResponseBody
    public Map<String, Object> ownKey(@AuthUser AuthenticatedUser caller) {
        return secretChat.ownPublicKey(caller.userId())
                .map(m -> {
                    Map<String, Object> out = new LinkedHashMap<>(m);
                    out.put("ok", true);
                    return out;
                })
                .orElseGet(() -> Map.of("ok", false));
    }

    /***
     * @param caller authenticated user
     * @param peerId friend whose public key is needed for E2E
     * @return peer public key bundle.
     */
    @GetMapping("/web/secret-chat/keys/{peerId}")
    @ResponseBody
    public Map<String, Object> peerKey(@AuthUser AuthenticatedUser caller,
                                       @PathVariable String peerId) {
        Map<String, Object> out = new LinkedHashMap<>(secretChat.peerPublicKey(caller.userId(), peerId));
        out.put("ok", true);
        return out;
    }

    @PostMapping("/web/secret-chat/legacy-recovery")
    public Map<String, Object> legacy(@AuthUser AuthenticatedUser caller) {
        return secretChat.legacyRecovery(caller.userId());
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/web/secret-chat/backup")
    public Map<String, Object> delete(@AuthUser AuthenticatedUser caller,
            @org.springframework.web.bind.annotation.RequestParam long version) {
        secretChat.deleteBackup(caller.userId(), version);
        return Map.of("ok", true);
    }

    /***
     * @param caller authenticated user
     * @param body   {@code {iv, ciphertext, version}}
     * @return success ack.
     */
    @PutMapping("/web/secret-chat/backup")
    @ResponseBody
    public Map<String, Object> saveBackup(@AuthUser AuthenticatedUser caller,
                                            @RequestBody Map<String, Object> body) {
        String iv = stringField(body, "iv");
        String ciphertext = stringField(body, "ciphertext");
        long version = longField(body, "version");
        secretChat.saveBackup(caller.userId(), iv, ciphertext, version,
                longField(body, "expected"), longField(body, "format"));
        return Map.of("ok", true);
    }

    /***
     * @param caller authenticated user
     * @return encrypted backup blob or {@code {ok:false}} when absent.
     */
    @GetMapping("/web/secret-chat/backup")
    @ResponseBody
    public Map<String, Object> loadBackup(@AuthUser AuthenticatedUser caller) {
        return secretChat.loadBackup(caller.userId())
                .map(m -> {
                    Map<String, Object> out = new LinkedHashMap<>(m);
                    out.put("ok", true);
                    return out;
                })
                .orElseGet(() -> Map.of("ok", false));
    }

    /***
     * @param caller authenticated user
     * @param file   client-encrypted media bytes ({@code .enc})
     * @return public URL of the opaque object.
     */
    @PostMapping("/web/secret-chat/media")
    @ResponseBody
    public Map<String, Object> uploadMedia(@AuthUser AuthenticatedUser caller,
                                           @org.springframework.web.bind.annotation.RequestParam(value = "peerId", required = false) String peerId,
                                           @org.springframework.web.bind.annotation.RequestParam("file") MultipartFile file)
            throws IOException {
        if (file == null || file.isEmpty()) {
            throw it.adrian.code.web.exception.ApiException.badRequest("missing file");
        }
        String url = secretChat.uploadEncryptedMedia(file.getInputStream(), caller.userId(), peerId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("url", url);
        return out;
    }

    private static String stringField(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private static long longField(Map<String, Object> body, String key) {
        Object v = body.get(key);
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) return Long.parseLong(s);
        return 0L;
    }
}
