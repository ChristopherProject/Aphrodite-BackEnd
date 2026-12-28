package it.adrian.code.web.controller.web;

import it.adrian.code.service.ReportService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class WebReportController {
    private final ReportService reports;

    @PostMapping("/web/reports")
    public Map<String, Boolean> submit(@AuthUser AuthenticatedUser caller, @RequestParam String kind,
            @RequestParam String target, @RequestParam(defaultValue = "") String context,
            @RequestParam String reason, @RequestParam(defaultValue = "") String detail,
            @RequestParam(defaultValue = "false") boolean consent, @RequestParam(defaultValue = "") String excerpt) {
        reports.submit(caller.userId(), kind, target, context, reason, detail, consent, excerpt);
        return Map.of("ok", true);
    }

    @GetMapping("/web/admin/reports")
    public List<Document> queue(@AuthUser AuthenticatedUser caller) {
        return reports.queue(caller);
    }

    @GetMapping("/web/admin/reports/{id}")
    public ReportService.Subject inspect(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        return reports.inspect(caller, id);
    }

    @PostMapping("/web/admin/reports/{id}")
    public Map<String, Boolean> close(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                      @RequestParam String decision) {
        reports.close(caller, id, decision);
        return Map.of("ok", true);
    }
}
