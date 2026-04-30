package it.adrian.code.web.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Exposes the resolved {@link AuthenticatedUser} as a {@code currentUser}
 * model attribute on every view, so JSPs can render role-gated UI (admin link,
 * own-message actions, etc.) without each controller having to plumb it in.
 */
@ControllerAdvice(basePackages = "it.adrian.code.web.controller.web")
public class CurrentUserAdvice {

    /***
     *
     * @param request the incoming HTTP request
     * @return the {@link AuthenticatedUser} resolved by the JWT filter, or null
     *         on public pages (login / register / etc.).
     */
    @ModelAttribute("currentUser")
    public AuthenticatedUser currentUser(HttpServletRequest request) {
        Object attr = request.getAttribute(AuthenticatedUserArgumentResolver.ATTRIBUTE);
        return attr instanceof AuthenticatedUser u ? u : null;
    }
}
