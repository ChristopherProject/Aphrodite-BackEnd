package it.adrian.code.web.controller.api;

import it.adrian.code.service.SecretChatService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** REST mirror of {@link it.adrian.code.web.controller.web.WebSecretChatController}. */
@RestController
@RequestMapping("/api/secret-chat")
@RequiredArgsConstructor
public class SecretChatController {

    private final SecretChatService secretChat;

    @PostMapping("/keys")
    public ResponseEntity<Map<String, Object>> registerKey(@AuthUser AuthenticatedUser caller,
                                                             @RequestBody Map<String, String> body) {
        secretChat.registerPublicKey(caller.userId(), body.get("publicKey"));
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @GetMapping("/keys/me")
    public ResponseEntity<Map<String, Object>> ownKey(@AuthUser AuthenticatedUser caller) {
        return secretChat.ownPublicKey(caller.userId())
                .map(m -> {
                    Map<String, Object> out = new LinkedHashMap<>(m);
                    out.put("ok", true);
                    return ResponseEntity.ok(out);
                })
                .orElse(ResponseEntity.ok(Map.of("ok", false)));
    }

    @GetMapping("/keys/{peerId}")
    public ResponseEntity<Map<String, Object>> peerKey(@AuthUser AuthenticatedUser caller,
                                                          @PathVariable String peerId) {
        Map<String, Object> out = new LinkedHashMap<>(secretChat.peerPublicKey(caller.userId(), peerId));
        out.put("ok", true);
        return ResponseEntity.ok(out);
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/backup")
    public Map<String, Object> delete(@AuthUser AuthenticatedUser caller, @RequestParam long version) {
        secretChat.deleteBackup(caller.userId(), version);
        return Map.of("ok", true);
    }

    @PutMapping("/backup")
    public ResponseEntity<Map<String, Object>> saveBackup(@AuthUser AuthenticatedUser caller,
                                                            @RequestBody Map<String, Object> body) {
        secretChat.saveBackup(caller.userId(),
                str(body, "iv"), str(body, "ciphertext"), num(body, "version"),
                num(body, "expected"), num(body, "format"));
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @GetMapping("/backup")
    public ResponseEntity<Map<String, Object>> loadBackup(@AuthUser AuthenticatedUser caller) {
        return secretChat.loadBackup(caller.userId())
                .map(m -> {
                    Map<String, Object> out = new LinkedHashMap<>(m);
                    out.put("ok", true);
                    return ResponseEntity.ok(out);
                })
                .orElse(ResponseEntity.ok(Map.of("ok", false)));
    }

    @PostMapping("/media")
    public ResponseEntity<Map<String, Object>> uploadMedia(@AuthUser AuthenticatedUser caller,
                                                             @org.springframework.web.bind.annotation.RequestParam(value = "peerId", required = false) String peerId,
                                           @org.springframework.web.bind.annotation.RequestParam("file") MultipartFile file)
            throws IOException {
        String url = secretChat.uploadEncryptedMedia(file.getInputStream(), caller.userId(), peerId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("url", url);
        return ResponseEntity.ok(out);
    }

    private static String str(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private static long num(Map<String, Object> body, String key) {
        Object v = body.get(key);
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) return Long.parseLong(s);
        return 0L;
    }
}
