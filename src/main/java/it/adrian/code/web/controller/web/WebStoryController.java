package it.adrian.code.web.controller.web;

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
@RequestMapping("/web/stories")
@RequiredArgsConstructor
public class WebStoryController {
    private final StoryService stories;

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
