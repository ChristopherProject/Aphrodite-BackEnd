package it.adrian.code.web.controller.web;

import it.adrian.code.service.GardenClubs;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/web/garden/clubs")
@RequiredArgsConstructor
public class WebGardenClubsController {
    private final GardenClubs clubs;

    public record Admission(boolean open) {}
    public record Item(String text) {}

    @GetMapping
    public ResponseEntity<List<GardenClubs.Club>> list(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(clubs.list(caller.userId()));
    }

    @PostMapping
    public Map<String,Object> create(@AuthUser AuthenticatedUser caller, @RequestBody GardenClubs.Proposal proposal) {
        return Map.of("ok", true, "id", clubs.create(caller.userId(), proposal));
    }

    @PostMapping("/{id}/join")
    public Map<String,Boolean> join(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        clubs.join(caller.userId(), id);
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/admission")
    public Map<String,Boolean> admission(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                        @RequestBody Admission change) {
        clubs.admission(caller.userId(), id, change.open());
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/projects")
    public Map<String,Boolean> start(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                    @RequestBody GardenClubs.Plan plan) {
        clubs.start(caller.userId(), id, plan);
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/projects/{project}/tasks")
    public Map<String,Boolean> add(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                  @PathVariable String project, @RequestBody Item item) {
        clubs.add(caller.userId(), id, project, item.text());
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/projects/{project}/clear")
    public Map<String,Boolean> clear(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                    @PathVariable String project) {
        clubs.clear(caller.userId(), id, project);
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/tasks/{task}/{action}")
    public Map<String,Boolean> change(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                     @PathVariable String task, @PathVariable String action) {
        clubs.change(caller.userId(), id, task, action);
        return Map.of("ok", true);
    }
}
