package it.adrian.code.web.controller.web;

import it.adrian.code.service.IceService;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class WebIceController {
    private final IceService ice;
    private final it.adrian.code.repository.UserRepository users;

    @GetMapping(value = "/web/call/ice", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<IceService.Configuration> ice(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ice.configuration(caller.userId(), TimeUtil.nowSeconds(),
                        users.getPrivacy(caller.userId()).getBoolean("relay_only", false)));
    }
}
