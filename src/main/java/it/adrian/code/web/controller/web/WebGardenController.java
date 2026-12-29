package it.adrian.code.web.controller.web;

import it.adrian.code.service.AdminService;
import it.adrian.code.service.GardenService;
import it.adrian.code.service.GardenSurvey;
import it.adrian.code.service.GardenInvitations;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Controller
@RequiredArgsConstructor
public class WebGardenController {
    private final GardenService garden;
    private final GardenSurvey surveys;
    private final AdminService admin;
    private final GardenInvitations invites;

    @GetMapping("/web/admin/garden/invitations")
    public ResponseEntity<GardenInvitations.Status> tickets(@AuthUser AuthenticatedUser caller) {
        admin.requireAdmin(caller);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(invites.status());
    }

    @PostMapping("/web/admin/garden/invitations")
    public ResponseEntity<GardenInvitations.Ticket> issue(@AuthUser AuthenticatedUser caller) {
        admin.requireAdmin(caller);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(invites.issue());
    }

    @PostMapping("/web/admin/garden/invitations/{ref}/revoke")
    @ResponseBody
    public Map<String,Boolean> revoke(@AuthUser AuthenticatedUser caller, @PathVariable String ref) {
        admin.requireAdmin(caller);
        invites.revoke(ref);
        return Map.of("ok",true);
    }

    @GetMapping("/garden")
    public String view(@AuthUser AuthenticatedUser caller) { return "garden"; }

    @GetMapping("/web/garden")
    public ResponseEntity<GardenService.Overview> overview(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(garden.overview(caller.userId()));
    }

    @GetMapping("/web/garden/profile/{id}")
    public ResponseEntity<GardenService.Profile> profile(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(garden.profile(caller.userId(), id));
    }

    @PostMapping("/web/garden/profile")
    @ResponseBody
    public Map<String,Boolean> save(@AuthUser AuthenticatedUser caller, @RequestBody GardenService.Profile profile) {
        garden.preferences(caller.userId(), profile);
        return Map.of("ok", true);
    }

    @PostMapping("/web/garden/events")
    @ResponseBody
    public Map<String,Object> create(@AuthUser AuthenticatedUser caller, @RequestBody GardenService.Plan plan) {
        return Map.of("ok",true,"id",garden.create(caller.userId(), plan));
    }

    @PostMapping("/web/garden/events/{id}/again")
    @ResponseBody
    public Map<String,Object> again(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                    @RequestBody GardenService.Plan plan) {
        return Map.of("ok",true,"id",garden.propose(caller.userId(),id,plan));
    }

    public record Watch(boolean enabled, boolean solo) {}

    @PostMapping("/web/garden/tonight")
    @ResponseBody
    public Map<String,Boolean> tonight(@AuthUser AuthenticatedUser caller, @RequestBody GardenService.Tonight change) {
        garden.tonight(caller.userId(),change);
        return Map.of("ok",true);
    }

    @PostMapping("/web/garden/events/{id}/waitlist")
    @ResponseBody
    public Map<String,Boolean> waitlist(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                        @RequestBody Watch change) {
        garden.waitlist(caller.userId(),id,change.enabled(),change.solo());
        return Map.of("ok",true);
    }

    public record Booking(boolean solo) {}

    @PostMapping("/web/garden/events/{id}/join")
    @ResponseBody
    public Map<String,Boolean> join(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                    @RequestBody(required = false) Booking booking) {
        garden.join(caller.userId(), id, booking != null && booking.solo());
        return Map.of("ok", true);
    }

    @PostMapping("/web/garden/events/{id}/{action:leave|attend|cancel}")
    @ResponseBody
    public Map<String,Boolean> change(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                      @PathVariable String action) {
        String me = caller.userId();
        switch (action) {
            case "leave" -> garden.leave(me,id);
            case "attend" -> garden.attend(me,id);
            case "cancel" -> garden.cancel(me,id);
            default -> throw ApiException.badRequest("unknown action");
        }
        return Map.of("ok",true);
    }

    public record Reminder(boolean enabled) {}
    public record Contact(String peer) {}

    @PostMapping("/web/garden/events/{id}/reminder")
    @ResponseBody
    public Map<String,Boolean> reminder(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                        @RequestBody Reminder change) {
        garden.reminder(caller.userId(), id, change.enabled());
        return Map.of("ok",true);
    }

    @PostMapping("/web/garden/events/{id}/contact")
    @ResponseBody
    public Map<String,Boolean> contact(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                       @RequestBody Contact contact) {
        garden.contact(caller.userId(), id, contact.peer());
        return Map.of("ok",true);
    }

    @PostMapping("/web/garden/survey")
    @ResponseBody
    public Map<String,Boolean> answer(@AuthUser AuthenticatedUser caller, @RequestBody GardenSurvey.Answer answer) {
        surveys.answer(caller.userId(), answer, System.currentTimeMillis());
        return Map.of("ok",true);
    }

    @GetMapping("/web/admin/garden")
    public ResponseEntity<GardenSurvey.Totals> results(@AuthUser AuthenticatedUser caller) {
        admin.requireAdmin(caller);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(surveys.totals());
    }
}
