package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.result.DeleteResult;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * MongoDB persistence for the {@code stickers} collection — admin-curated
 * stickers / custom emoji, identified by a unique {@code shortcode} (e.g.
 * {@code :rotfl:}) and a public image URL on R2.
 */
@Repository
public class StickerRepository {

    private final MongoCollection<Document> stickers;

    public StickerRepository(MongoDatabase database) {
        this.stickers = database.getCollection(CollectionNames.STICKERS);
    }

    /***
     *
     * @param shortcode unique colon-style code (e.g. {@code :rotfl:})
     * @param imageUrl R2 public URL of the rendered image
     * @param mime image Content-Type
     * @param uploadedBy admin user id who uploaded it
     * @return the generated sticker id.
     */
    public String create(String shortcode, String imageUrl, String mime, String uploadedBy) {
        String id;
        do {
            id = IdGenerator.generateRandomId();
        } while (stickers.find(Filters.eq("_id", id)).first() != null);
        Document doc = new Document()
                .append("_id", id)
                .append("shortcode", shortcode)
                .append("image_url", imageUrl)
                .append("mime", mime)
                .append("uploaded_by", uploadedBy)
                .append("created_at", TimeUtil.nowSeconds());
        stickers.insertOne(doc);
        return id;
    }

    /***
     *
     * @return every published sticker (lightweight; the catalog is small).
     */
    public List<Document> findAll() {
        List<Document> out = new ArrayList<>();
        for (Document d : stickers.find()) out.add(d);
        return out;
    }

    /***
     *
     * @param shortcode shortcode lookup (e.g. {@code :rotfl:})
     * @return the matching sticker, if present.
     */
    public Optional<Document> findByShortcode(String shortcode) {
        return Optional.ofNullable(stickers.find(Filters.eq("shortcode", shortcode)).first());
    }

    /***
     *
     * @param stickerId sticker id to delete
     * @return true on deletion.
     */
    public boolean delete(String stickerId) {
        DeleteResult res = stickers.deleteOne(Filters.eq("_id", stickerId));
        return res.getDeletedCount() > 0;
    }
}
