package it.adrian.code.web.controller.web;

import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.StoryService;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/web/stories", "/api/stories"})
@RequiredArgsConstructor
public class WebStoryController {
    private final StoryService stories;
    private final ChatEnvelopeService envelopes;
    private final it.adrian.code.service.DirectDeliveryService delivery;
    private final it.adrian.code.service.ReportService reports;

    @GetMapping("/{id}/media")
    public org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> media(
            @AuthUser AuthenticatedUser caller, @PathVariable String id, @RequestParam(required=false) String review) {
        String viewer = caller.userId();
        if (review != null) {
            var subject = reports.inspect(caller, review);
            if (!(StoryService.path(id) + "?review=" + review).equals(subject.media()))
                throw ApiException.notFound("story missing");
            viewer = subject.author();
        }
        var row = stories.visible(id, viewer);
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .contentType(org.springframework.http.MediaType.parseMediaType(row.getString("media_type")))
                .body(stories.resource(row));
    }

    @PostMapping("/{id}/seen")
    public Map<String,Boolean> seen(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        stories.seen(id, caller.userId());
        return Map.of("ok", true);
    }

    @GetMapping("/{id}/viewers")
    public List<String> viewers(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        return stories.viewers(id, caller.userId());
    }

    @PostMapping("/{id}/reply")
    public Map<String, Boolean> reply(@AuthUser AuthenticatedUser caller, @PathVariable String id,
            @RequestParam String message, @RequestParam String clientId) {
        String author = stories.visible(id, caller.userId()).getString("user_id");
        if (author.equals(caller.userId())) throw ApiException.badRequest("invalid story reply");
        envelopes.requireDirect(caller.userId(), author, message);
        // The client includes the photo marker inside the direct message. Do not copy the slide.
        var sent = delivery.submit(caller.userId(), author, clientId, message, null, null, 0);
        return Map.of("ok", sent.ok());
    }

    public record Shelf(long now, List<StoryService.Slide> items) {}

    @GetMapping
    public Shelf list(@AuthUser AuthenticatedUser caller) {
        return new Shelf(TimeUtil.nowSeconds(), stories.shelf(caller.userId()));
    }

    @PostMapping
    public Map<String, String> create(@AuthUser AuthenticatedUser caller, @RequestParam MultipartFile media,
                                      @RequestParam(defaultValue = "") String caption) throws IOException {
        if (media.isEmpty()) throw ApiException.badRequest("missing media");
        try (var input = media.getInputStream()) {
            return Map.of("id", stories.create(input, caller.userId(), media.getContentType(), caption.strip()));
        }
    }

    @DeleteMapping("/{id}")
    public Map<String, Boolean> remove(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        if (!stories.delete(id, caller.userId())) throw ApiException.notFound("story not found");
        return Map.of("ok", true);
    }
}
