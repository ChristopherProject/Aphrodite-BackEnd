package it.adrian.code.web.controller.web;

import it.adrian.code.service.IceService;
import it.adrian.code.service.PrivacyService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/web/settings/privacy")
public class WebPrivacyController {
    private final PrivacyService privacy;
    private final IceService ice;

    @GetMapping
    public ResponseEntity<PrivacyService.Options> options(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(privacy.options(caller.userId(), ice.available(), ice.required()));
    }

    @PutMapping
    public ResponseEntity<Void> save(@AuthUser AuthenticatedUser caller,
                                     @RequestBody PrivacyService.Preferences preferences) {
        privacy.replace(caller.userId(), preferences, ice.available());
        return ResponseEntity.noContent().build();
    }
}
