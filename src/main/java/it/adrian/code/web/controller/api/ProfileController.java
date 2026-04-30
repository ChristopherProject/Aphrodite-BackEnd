package it.adrian.code.web.controller.api;

import it.adrian.code.service.MediaService;
import it.adrian.code.service.ProfileService;
import it.adrian.code.web.dto.UpdateBiographyRequest;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Profile mutators: biography text and profile photo binary upload.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ProfileController {

    private final ProfileService profile;
    private final MediaService media;

    /***
     *
     * @param caller authenticated user
     * @param body validated biography payload
     * @return success/error in the original wire shape.
     */
    @PostMapping("/updateProfileBiography")
    public ResponseEntity<Map<String, Object>> updateBiography(@AuthUser AuthenticatedUser caller,
                                                               @Valid @RequestBody UpdateBiographyRequest body) {
        boolean ok = profile.updateBiography(caller.userId(), body.profile_biography());
        Map<String, Object> response = new LinkedHashMap<>();
        if (ok) {
            response.put("success", "profile biography was updated for account " + caller.username());
        } else {
            response.put("error", "cannot update profile biography for user " + caller.username());
        }
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user
     * @param contentType HTTP Content-Type (image/jpg, image/jpeg or image/png)
     * @param request incoming request whose body is the image binary
     * @return {@code {profile_pic: <url>}} on success.
     */
    @PostMapping("/updateProfilePhoto")
    public ResponseEntity<Map<String, Object>> updateProfilePhoto(@AuthUser AuthenticatedUser caller,
                                                                  @RequestHeader("Content-Type") String contentType,
                                                                  HttpServletRequest request) throws IOException {
        String url = media.uploadProfilePhoto(request.getInputStream(), caller.userId(), contentType);
        profile.updateProfilePhoto(caller.userId(), url);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("profile_pic", url);
        return ResponseEntity.ok(response);
    }
}
