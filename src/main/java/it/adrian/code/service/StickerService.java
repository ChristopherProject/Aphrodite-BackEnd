package it.adrian.code.service;

import it.adrian.code.repository.StickerRepository;
import it.adrian.code.util.MediaMagicValidator;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin-curated sticker / custom-emoji catalog. Uploads land on R2 via
 * {@link StorageService}; everyone can list, only admins can publish or
 * remove.
 */
@Service
@RequiredArgsConstructor
public class StickerService {

    private final StickerRepository stickers;
    private final StorageService storage;
    private final AdminService admin;

    /***
     *
     * @param caller authenticated admin
     * @param shortcode unique colon-style code (must start and end with {@code :})
     * @param input image binary stream
     * @param contentType image Content-Type
     * @return the generated sticker id.
     */
    public String upload(AuthenticatedUser caller, String shortcode, InputStream input, String contentType) {
        admin.requireAdmin(caller);
        if (shortcode == null || !shortcode.matches(":[a-z0-9_-]{2,32}:")) {
            throw ApiException.badRequest("invalid shortcode (expected :name: with [a-z0-9_-])");
        }
        if (stickers.findByShortcode(shortcode).isPresent()) {
            throw ApiException.badRequest("shortcode already in use");
        }
        if (contentType == null || (!contentType.startsWith("image/") && !contentType.equals("image/webp"))) {
            throw ApiException.badRequest("invalid Content-Type for sticker");
        }
        byte[] bytes;
        try {
            bytes = input.readAllBytes();
        } catch (java.io.IOException e) {
            throw ApiException.badRequest("failed to read sticker upload");
        }
        MediaMagicValidator.assertMatches(bytes, contentType);
        String ext = contentType.substring("image/".length());
        String url = storage.upload(bytes, "stickers", ext, contentType, "stickers");
        return stickers.create(shortcode, url, contentType, caller.userId());
    }

    /***
     *
     * @return public catalog (id, shortcode, image_url, mime).
     */
    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : stickers.findAll()) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("sticker_id", d.getString("_id"));
            v.put("shortcode", d.getString("shortcode"));
            v.put("image_url", d.getString("image_url"));
            v.put("mime", d.getString("mime"));
            out.add(v);
        }
        return out;
    }

    /***
     *
     * @param caller authenticated admin
     * @param stickerId sticker id to remove
     * @return true on deletion.
     */
    public boolean delete(AuthenticatedUser caller, String stickerId) {
        admin.requireAdmin(caller);
        return stickers.delete(stickerId);
    }
}
