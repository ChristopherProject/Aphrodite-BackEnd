package it.adrian.code.web.controller.api;

import it.adrian.code.service.SecretChatService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
}
