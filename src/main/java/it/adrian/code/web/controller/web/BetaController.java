package it.adrian.code.web.controller.web;

import it.adrian.code.service.BetaPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
@RequiredArgsConstructor
public class BetaController {
    private final BetaPolicy policy;

    @GetMapping("/beta")
    public String home(Model model) {
        model.addAttribute("beta",policy.notice());
        return "beta";
    }

    @GetMapping("/web/beta")
    @ResponseBody
    public BetaPolicy.Notice notice() { return policy.notice(); }

    @GetMapping("/privacy")
    public String privacy() { return "redirect:/beta#privacy"; }

    @GetMapping("/terms")
    public String terms() { return "redirect:/beta#terms"; }

    @GetMapping("/rules")
    public String rules() { return "redirect:/beta#rules"; }

    @GetMapping("/delete-account")
    public String deletion() { return "redirect:/beta#delete"; }
}
