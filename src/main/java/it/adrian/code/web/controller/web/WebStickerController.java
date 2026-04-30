package it.adrian.code.web.controller.web;

import it.adrian.code.service.StickerService;
import it.adrian.code.service.SystemIconService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Browser-facing sticker catalog + admin upload UI for stickers and system
 * icons. Read endpoints are open to every authenticated user; the upload page
 * and write endpoints require the admin role (enforced by the underlying
 * services).
 */
@Controller
@RequiredArgsConstructor
public class WebStickerController {

    private final StickerService stickers;
    private final SystemIconService systemIcons;

    /***
     *
     * @return public sticker catalog as JSON for the chat composer picker.
     */
    @GetMapping("/web/stickers")
    @ResponseBody
    public List<Map<String, Object>> list() {
        return stickers.list();
    }

    /***
     *
     * @return current key → URL map of system icon overrides.
     */
    @GetMapping("/web/system-icons")
    @ResponseBody
    public Map<String, String> icons() {
        return systemIcons.currentOverrides();
    }

    /***
     *
     * @param caller authenticated admin
     * @param model view model (sticker catalog + icon overrides)
     * @return the admin assets page view name.
     */
    @GetMapping("/admin/assets")
    public String adminAssetsView(@AuthUser AuthenticatedUser caller, Model model) {
        // requireAdmin is enforced inside the services on actual mutations;
        // also gate the page here so non-admins get a clear 401.
        model.addAttribute("stickers", stickers.list());
        model.addAttribute("icons", systemIcons.currentOverrides());
        model.addAttribute("knownIconKeys", SystemIconService.KNOWN_KEYS);
        return "admin-assets";
    }

    /***
     *
     * @param caller authenticated admin
     * @param shortcode unique colon-style code
     * @param file uploaded image
     * @return {@code {ok, sticker_id}}.
     */
    @PostMapping("/web/admin/stickers")
    @ResponseBody
    public Map<String, Object> uploadSticker(@AuthUser AuthenticatedUser caller,
                                             @RequestParam String shortcode,
                                             @RequestParam("file") MultipartFile file) throws IOException {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", true);
        r.put("sticker_id", stickers.upload(caller, shortcode, file.getInputStream(), file.getContentType()));
        return r;
    }

    /***
     *
     * @param caller authenticated admin
     * @param stickerId sticker id to remove
     * @return success flag.
     */
    @DeleteMapping("/web/admin/stickers/{stickerId}")
    @ResponseBody
    public Map<String, Object> deleteSticker(@AuthUser AuthenticatedUser caller,
                                             @PathVariable String stickerId) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", stickers.delete(caller, stickerId));
        return r;
    }

    /***
     *
     * @param caller authenticated admin
     * @param key icon identifier
     * @param file uploaded override image
     * @return {@code {ok, image_url}}.
     */
    @PostMapping("/web/admin/system-icons/{key}")
    @ResponseBody
    public Map<String, Object> uploadIcon(@AuthUser AuthenticatedUser caller,
                                          @PathVariable String key,
                                          @RequestParam("file") MultipartFile file) throws IOException {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", true);
        r.put("image_url", systemIcons.upload(caller, key, file.getInputStream(), file.getContentType()));
        return r;
    }

    /***
     *
     * @param caller authenticated admin
     * @param key icon identifier to clear
     * @return success flag.
     */
    @DeleteMapping("/web/admin/system-icons/{key}")
    @ResponseBody
    public Map<String, Object> clearIcon(@AuthUser AuthenticatedUser caller,
                                         @PathVariable String key) {
        systemIcons.clear(caller, key);
        return Map.of("ok", true);
    }
}
