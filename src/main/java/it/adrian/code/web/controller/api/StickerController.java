package it.adrian.code.web.controller.api;

import it.adrian.code.service.StickerService;
import it.adrian.code.service.SystemIconService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Catalog endpoints for stickers / custom emoji + system icon overrides.
 * Read endpoints are public (any authenticated user); write endpoints require
 * the admin role.
 */
@RestController
@RequiredArgsConstructor
public class StickerController {

    private final StickerService stickers;
    private final SystemIconService systemIcons;

    /***
     *
     * @return the full sticker catalog visible to every user.
     */
    @GetMapping("/api/stickers")
    public ResponseEntity<List<Map<String, Object>>> list() {
        return ResponseEntity.ok(stickers.list());
    }

    /***
     *
     * @param caller authenticated admin
     * @param shortcode unique colon-style code
     * @param file uploaded sticker image
     * @return {@code {sticker_id}}.
     */
    @PostMapping(value = "/api/admin/stickers", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> upload(@AuthUser AuthenticatedUser caller,
                                                      @RequestParam String shortcode,
                                                      @RequestParam("file") MultipartFile file) throws IOException {
        String id = stickers.upload(caller, shortcode, file.getInputStream(), file.getContentType());
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("sticker_id", id);
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @param caller authenticated admin
     * @param stickerId sticker id to delete
     * @return success/error.
     */
    @DeleteMapping("/api/admin/stickers/{stickerId}")
    public ResponseEntity<Map<String, Object>> delete(@AuthUser AuthenticatedUser caller,
                                                      @PathVariable String stickerId) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (stickers.delete(caller, stickerId)) r.put("success", "sticker removed");
        else r.put("error", "sticker not found");
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @return current key → URL map of all icon overrides in place.
     */
    @GetMapping("/api/system-icons")
    public ResponseEntity<Map<String, String>> icons() {
        return ResponseEntity.ok(systemIcons.currentOverrides());
    }

    /***
     *
     * @param caller authenticated admin
     * @param key icon identifier (see {@link SystemIconService#KNOWN_KEYS})
     * @param file uploaded image
     * @return {@code {image_url}} of the uploaded override.
     */
    @PostMapping(value = "/api/admin/system-icons/{key}", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> uploadIcon(@AuthUser AuthenticatedUser caller,
                                                          @PathVariable String key,
                                                          @RequestParam("file") MultipartFile file) throws IOException {
        String url = systemIcons.upload(caller, key, file.getInputStream(), file.getContentType());
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("image_url", url);
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @param caller authenticated admin
     * @param key icon identifier to clear
     * @return success ack.
     */
    @DeleteMapping("/api/admin/system-icons/{key}")
    public ResponseEntity<Map<String, Object>> clearIcon(@AuthUser AuthenticatedUser caller,
                                                         @PathVariable String key) {
        systemIcons.clear(caller, key);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", "icon cleared");
        return ResponseEntity.ok(r);
    }
}
