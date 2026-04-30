package it.adrian.code.web.security;

import it.adrian.code.service.SystemIconService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.Map;

/**
 * Exposes the current admin-defined system-icon overrides to every JSP via
 * the {@code icons} model attribute. JSPs use {@code ${icons.chat != null ?
 * '<img src=...>' : '💬'}} to fall back to the default emoji when no override
 * is in place.
 */
@ControllerAdvice(basePackages = "it.adrian.code.web.controller.web")
@RequiredArgsConstructor
public class SystemIconsAdvice {

    private final SystemIconService systemIcons;

    /***
     *
     * @return {key -> image URL} map of overridden icons (empty when nothing
     *         has been customised).
     */
    @ModelAttribute("icons")
    public Map<String, String> icons() {
        return systemIcons.currentOverrides();
    }
}
