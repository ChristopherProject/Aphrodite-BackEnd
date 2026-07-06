package it.adrian.code.service;

import it.adrian.code.repository.SystemIconRepository;
import it.adrian.code.util.MediaMagicValidator;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.Map;
import java.util.Set;

/**
 * Admin-defined overrides for the UI's built-in icons. The JSP layer asks the
 * map at render time and falls back to the hard-coded emoji when a key is not
 * overridden. The catalog of supported keys is intentionally fixed to avoid
 * the admin shipping arbitrary HTML hooks.
 */
@Service
@RequiredArgsConstructor
public class SystemIconService {

    public static final Set<String> KNOWN_KEYS = Set.of(
            "chat", "feed", "groups", "channels", "profile", "blocked",
            "settings", "admin", "logout", "call", "like", "comment",
            "repost", "forward", "send"
    );

    private final SystemIconRepository repo;
    private final StorageService storage;
    private final AdminService admin;

    /***
     *
     * @param caller authenticated admin
     * @param key icon identifier (must be one of {@link #KNOWN_KEYS})
     * @param input image binary stream
     * @param contentType image Content-Type
     * @return public URL of the uploaded override.
     */
    public String upload(AuthenticatedUser caller, String key, InputStream input, String contentType) {
        admin.requireAdmin(caller);
        if (!KNOWN_KEYS.contains(key)) throw ApiException.badRequest("unknown icon key: " + key);
        if (contentType == null || !contentType.startsWith("image/")) {
            throw ApiException.badRequest("invalid Content-Type for icon");
        }
        byte[] bytes;
        try {
            bytes = input.readAllBytes();
        } catch (java.io.IOException e) {
            throw ApiException.badRequest("failed to read icon upload");
        }
        MediaMagicValidator.assertMatches(bytes, contentType);
        String ext = contentType.substring("image/".length());
        String url = storage.upload(bytes, "system-icons-" + key, ext, contentType, "system-icons");
        repo.set(key, url);
        return url;
    }

    /***
     *
     * @param caller authenticated admin
     * @param key icon identifier to clear
     */
    public void clear(AuthenticatedUser caller, String key) {
        admin.requireAdmin(caller);
        repo.set(key, null);
    }

    /***
     *
     * @return key → image URL map (only keys actually overridden).
     */
    public Map<String, String> currentOverrides() {
        return repo.findAll();
    }
}
