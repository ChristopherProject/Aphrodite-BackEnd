package it.adrian.code.web.controller.web;

import it.adrian.code.service.MediaService;
import it.adrian.code.service.ProfileService;
import it.adrian.code.service.UserService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Profile pages and mutators (own profile + arbitrary user profile view).
 */
@Controller
@RequiredArgsConstructor
public class WebProfileController {

    private final UserService users;
    private final ProfileService profile;
    private final MediaService media;

    /***
     *
     * @param caller authenticated user
     * @param model view model
     * @return the profile view name.
     */
    @GetMapping("/profile")
    public String myProfile(@AuthUser AuthenticatedUser caller, Model model) {
        model.addAttribute("me", users.findByUsername(caller.username())
                .orElseThrow(() -> ApiException.unauthorized("invalid session")));
        return "profile";
    }

    /***
     *
     * @param caller authenticated user
     * @param userId target user id whose profile to view
     * @param model view model
     * @return the profile view rendered for someone else.
     */
    @GetMapping("/profile/{userId}")
    public String otherProfile(@AuthUser AuthenticatedUser caller,
                               @PathVariable String userId,
                               Model model) {
        model.addAttribute("user", users.profileFor(caller.userId(), userId)
                .orElseThrow(() -> ApiException.notFound("user not found")));
        return "profile-other";
    }

    /***
     *
     * @param caller authenticated user
     * @param biography new biography text
     * @return success flag.
     */
    @PostMapping("/web/profile/biography")
    @ResponseBody
    public Map<String, Object> updateBiography(@AuthUser AuthenticatedUser caller,
                                               @RequestParam("biography") String biography) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", profile.updateBiography(caller.userId(), biography));
        return response;
    }

    /***
     *
     * @param caller authenticated user
     * @param photo uploaded image file
     * @return {@code {profile_pic}} URL on success.
     */
    @PostMapping("/web/profile/photo")
    @ResponseBody
    public Map<String, Object> updatePhoto(@AuthUser AuthenticatedUser caller,
                                           @RequestParam("photo") MultipartFile photo) throws IOException {
        if (photo == null || photo.isEmpty()) {
            throw ApiException.badRequest("missing photo");
        }
        String url = media.uploadProfilePhoto(photo.getInputStream(), caller.userId(), photo.getContentType());
        profile.updateProfilePhoto(caller.userId(), url);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("profile_pic", url);
        return response;
    }
}
