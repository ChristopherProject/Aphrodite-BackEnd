package it.adrian.code.web.controller.web;

import it.adrian.code.service.AdminService;
import it.adrian.code.service.SupportService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Controller
@RequiredArgsConstructor
public class WebSupportController {
    private final SupportService support;
    private final AdminService admin;

    @ModelAttribute
    public void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
    }

    @GetMapping("/support")
    public String view(@AuthUser AuthenticatedUser caller) {
        return "support";
    }

    @GetMapping("/admin/support")
    public String staff(@AuthUser AuthenticatedUser caller, Model model) {
        admin.requireAdmin(caller);
        model.addAttribute("supportStaff", true);
        return "support";
    }

    @GetMapping("/web/support")
    @ResponseBody
    public SupportService.Page mine(@AuthUser AuthenticatedUser caller, @RequestParam(defaultValue = "") String cursor) {
        return support.mine(caller.userId(), cursor);
    }

    @PostMapping("/web/support")
    @ResponseBody
    public SupportService.Summary submit(@AuthUser AuthenticatedUser caller,
                                         @RequestParam String category, @RequestParam String text) {
        return support.submit(caller.userId(), category, text);
    }

    @GetMapping("/web/support/{id}")
    @ResponseBody
    public SupportService.Ticket detail(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        return support.read(caller.userId(), id);
    }

    @PostMapping("/web/support/{id}/close")
    @ResponseBody
    public Map<String, Boolean> close(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        support.close(caller.userId(), id);
        return Map.of("ok", true);
    }

    @PostMapping("/web/support/{id}/delete")
    @ResponseBody
    public Map<String, Boolean> delete(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        support.delete(caller.userId(), id);
        return Map.of("ok", true);
    }

    @GetMapping("/web/admin/support")
    @ResponseBody
    public SupportService.Page queue(@AuthUser AuthenticatedUser caller, @RequestParam(defaultValue = "") String cursor) {
        return support.queue(caller, cursor);
    }

    @GetMapping("/web/admin/support/{id}")
    @ResponseBody
    public SupportService.Ticket inspect(@AuthUser AuthenticatedUser caller, @PathVariable String id) {
        return support.inspect(caller, id);
    }

    @PostMapping("/web/admin/support/{id}/reply")
    @ResponseBody
    public Map<String, Boolean> answer(@AuthUser AuthenticatedUser caller, @PathVariable String id,
                                        @RequestParam String reply) {
        support.answer(caller, id, reply);
        return Map.of("ok", true);
    }
}
