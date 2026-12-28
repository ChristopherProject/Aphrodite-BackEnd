package it.adrian.code.web.controller.web;

import it.adrian.code.service.DataRetention;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/web/account/retention")
public class WebRetentionController {
    private final DataRetention policy;

    @GetMapping
    public DataRetention.Policy read(@AuthUser AuthenticatedUser caller) {
        return policy.read(caller.userId());
    }

    @PostMapping
    public void save(@AuthUser AuthenticatedUser caller, @RequestParam int texts, @RequestParam int events) {
        policy.save(caller.userId(), texts, events);
    }
}
