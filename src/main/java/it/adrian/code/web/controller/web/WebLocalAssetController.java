package it.adrian.code.web.controller.web;

import it.adrian.code.service.LocalAssets;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class WebLocalAssetController {
    private final LocalAssets assets;

    @GetMapping(LocalAssets.PREFIX + "{name}")
    public ResponseEntity<Resource> read(@AuthUser AuthenticatedUser actor, @PathVariable String name) {
        var media = assets.read(actor.userId(), name);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .contentType(MediaType.parseMediaType(media.type())).body(media.bytes());
    }
}
