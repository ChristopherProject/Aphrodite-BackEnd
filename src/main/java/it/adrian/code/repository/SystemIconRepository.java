package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MongoDB persistence for the {@code system_icons} collection — admin-defined
 * overrides for the UI's built-in icons (sidebar entries, chat actions, etc.).
 * Each row is keyed by a stable identifier like {@code chat}, {@code settings},
 * {@code admin}.
 */
@Repository
public class SystemIconRepository {

    private final MongoCollection<Document> icons;

    public SystemIconRepository(MongoDatabase database) {
        this.icons = database.getCollection(CollectionNames.SYSTEM_ICONS);
    }

    /***
     *
     * @param key icon identifier (e.g. {@code chat}, {@code settings})
     * @param imageUrl public URL of the override image; {@code null} to clear
     */
    public void set(String key, String imageUrl) {
        Document doc = new Document("_id", key)
                .append("image_url", imageUrl)
                .append("updated_at", TimeUtil.nowSeconds());
        icons.replaceOne(Filters.eq("_id", key), doc, new ReplaceOptions().upsert(true));
    }

    /***
     *
     * @return key → image URL map of all overrides currently in place.
     */
    public Map<String, String> findAll() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Document d : icons.find()) out.put(d.getString("_id"), d.getString("image_url"));
        return out;
    }
}
