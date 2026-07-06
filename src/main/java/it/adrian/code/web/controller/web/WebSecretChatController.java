package it.adrian.code.web.controller.web;

import it.adrian.code.service.SecretChatService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Browser endpoints for secret-chat key exchange. No message content is ever
 * accepted here — ciphertext travels only over the WebSocket relay.
 */
@RestController
@RequiredArgsConstructor
public class WebSecretChatController {

    private final SecretChatService secretChat;

    /***
     * @param caller authenticated user
     * @param body   {@code {publicKey}} SPKI Base64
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
}
