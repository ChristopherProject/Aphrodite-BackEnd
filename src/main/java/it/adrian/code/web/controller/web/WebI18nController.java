package it.adrian.code.web.controller.web;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.Set;

/**
 * Exposes the message bundle for a given language as JSON so client-side
 * scripts can localise dynamic content (timestamps, lazy-loaded labels, etc.)
 * without resorting to {@code <spring:message>} for every string.
 */
@RestController
@RequiredArgsConstructor
public class WebI18nController {

    private static final Set<String> SUPPORTED = Set.of("it", "en", "ru");

    /***
     *
     * @param lang ISO language code (it / en / ru) — falls back to it when
     *             unknown.
     * @return all bundle entries as a {@code key -> translated string} map.
     */
    @GetMapping("/web/i18n/{lang}.json")
    public ResponseEntity<Map<String, String>> bundle(@PathVariable String lang) {
        String safeLang = SUPPORTED.contains(lang) ? lang : "it";
        ResourceBundle bundle;
        try {
            bundle = ResourceBundle.getBundle("i18n.messages", Locale.forLanguageTag(safeLang));
        } catch (MissingResourceException e) {
            bundle = ResourceBundle.getBundle("i18n.messages", Locale.ITALIAN);
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : bundle.keySet()) {
            out.put(key, bundle.getString(key));
        }
        return ResponseEntity.ok(out);
    }
}
