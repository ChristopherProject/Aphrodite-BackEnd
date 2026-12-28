package it.adrian.code.web.controller.web;

import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/web/chat-keys", "/api/chat-keys"})
@RequiredArgsConstructor
public class WebChatKeysController {
    private final ChatEnvelopeService keys;

    public record Registration(String publicKey) {}

    @PostMapping
    public Map<String, Boolean> publish(@AuthUser AuthenticatedUser caller, @RequestBody Registration registration) {
        keys.publish(caller.userId(), caller.sessionId(), registration.publicKey());
        return Map.of("ok", true);
    }

    @GetMapping("/{kind}/{target}")
    public ResponseEntity<List<ChatEnvelopeService.Device>> directory(@AuthUser AuthenticatedUser caller,
            @PathVariable String kind, @PathVariable String target) {
        var recipients = keys.recipients(caller.userId(), kind, target);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Aphrodite-Unavailable-Members", String.valueOf(recipients.unavailable()))
                .body(recipients.devices());
    }
}
