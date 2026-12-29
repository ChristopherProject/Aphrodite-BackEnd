package it.adrian.code.web.controller.web;

import it.adrian.code.service.GardenPresence;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/web/garden")
public class WebGardenPresenceController {
    private final GardenPresence presence;

    private static <T> ResponseEntity<T> privateView(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }

    @GetMapping("/presence")
    public ResponseEntity<GardenPresence.Tonight> tonight(@AuthUser AuthenticatedUser caller) {
        return privateView(presence.tonight(caller.userId(), System.currentTimeMillis()));
    }

    @PostMapping("/presence")
    public ResponseEntity<GardenPresence.Tonight> share(@AuthUser AuthenticatedUser caller,
                                                        @RequestBody GardenPresence.Offer offer) {
        presence.share(caller.userId(), offer, System.currentTimeMillis());
        return tonight(caller);
    }

    @GetMapping("/card/{peer}")
    public ResponseEntity<GardenPresence.Card> card(@AuthUser AuthenticatedUser caller, @PathVariable String peer) {
        return privateView(presence.card(caller.userId(), peer));
    }

    @PostMapping("/card")
    public ResponseEntity<GardenPresence.Card> save(@AuthUser AuthenticatedUser caller,
                                                    @RequestBody GardenPresence.Card card) {
        return privateView(presence.save(caller.userId(), card));
    }
}
