package it.adrian.code.web.controller.web;

import it.adrian.code.service.PersonalService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/web/personal")
@RequiredArgsConstructor
public class WebPersonalController {
    private final PersonalService service;

    @GetMapping("/saved")
    public PersonalService.Saved saved(@AuthUser AuthenticatedUser user, @RequestParam(required=false) String before) {
        return service.saved(user.userId(), before);
    }

    @PostMapping("/notes")
    public void note(@AuthUser AuthenticatedUser user, @RequestParam String text) {
        service.note(user.userId(), text);
    }

    @PostMapping("/saved/{id}")
    public void save(@AuthUser AuthenticatedUser user, @PathVariable String id, @RequestParam boolean enabled) {
        service.save(user.userId(), id, enabled);
    }

    @GetMapping("/pin/{peer}")
    public List<PersonalService.Item> pin(@AuthUser AuthenticatedUser user, @PathVariable String peer) {
        return service.pinned(user.userId(), peer);
    }

    @PostMapping("/pin/{id}")
    public void pin(@AuthUser AuthenticatedUser user, @PathVariable String id, @RequestParam boolean enabled) {
        service.pin(user.userId(), id, enabled);
    }

    @GetMapping("/activity")
    public List<PersonalService.Alert> alerts(@AuthUser AuthenticatedUser user) {
        return service.alerts(user.userId());
    }

    @PostMapping("/seen")
    public void seen(@AuthUser AuthenticatedUser user, @RequestParam List<String> ids) {
        service.seen(user.userId(), ids);
    }
}
