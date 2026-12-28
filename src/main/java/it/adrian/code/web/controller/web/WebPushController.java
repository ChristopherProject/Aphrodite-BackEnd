package it.adrian.code.web.controller.web;

import com.zerodeplibs.webpush.PushSubscription;
import it.adrian.code.service.WebPushService;
import it.adrian.code.service.NativePushService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/web/push")
public class WebPushController {
    private final WebPushService push;
    private final NativePushService mobile;

    @GetMapping("/native")
    public Map<String, Boolean> capabilities(@AuthUser AuthenticatedUser caller) {
        return mobile.capabilities();
    }

    @PostMapping("/native/subscribe")
    public Map<String, Boolean> register(@AuthUser AuthenticatedUser caller, @RequestBody NativePushService.Device device) {
        mobile.subscribe(caller.userId(), caller.sessionId(), device);
        return Map.of("ok", true);
    }

    @PostMapping("/native/unsubscribe")
    public Map<String, Boolean> remove(@AuthUser AuthenticatedUser caller, @RequestBody NativePushService.Device device) {
        mobile.unsubscribe(caller.userId(), caller.sessionId(), device);
        return Map.of("ok", true);
    }

    @GetMapping("/key")
    public Map<String, String> key(@AuthUser AuthenticatedUser caller) {
        return Map.of("key", push.publicKey());
    }

    @PostMapping("/subscribe")
    public Map<String, Boolean> subscribe(@AuthUser AuthenticatedUser caller, @RequestBody PushSubscription device,
                                          @RequestParam(defaultValue = "it") String lang) {
        push.subscribe(caller.userId(), device, lang, caller.sessionId());
        return Map.of("ok", true);
    }

    @PostMapping("/unsubscribe")
    public Map<String, Boolean> unsubscribe(@AuthUser AuthenticatedUser caller, @RequestParam String endpoint) {
        push.unsubscribe(caller.userId(), endpoint);
        return Map.of("ok", true);
    }
}
