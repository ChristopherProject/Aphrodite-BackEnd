package it.adrian.code.config;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.UpdateResult;
import it.adrian.code.repository.CollectionNames;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One-shot migrations applied at startup. Idempotent — they re-run on every
 * boot but only touch documents that still need fixing:
 * <ul>
 *   <li>Rename the legacy {@code blocked} array on user documents to {@code enemies}.</li>
 *   <li>Replace the legacy {@code role: "staff"} value with {@code "admin"}
 *       (the staff role was the original name for what is now admin).</li>
 * </ul>
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class EnemiesFieldMigration {

    @Bean
    ApplicationRunner renameBlockedToEnemies(MongoDatabase database) {
        return args -> {
            MongoCollection<Document> users = database.getCollection(CollectionNames.USERS);
            UpdateResult renameRes = users.updateMany(
                    Filters.exists("blocked"),
                    Updates.rename("blocked", "enemies")
            );
            if (renameRes.getModifiedCount() > 0) {
                log.info("Migrated {} user documents: blocked -> enemies", renameRes.getModifiedCount());
            }
            UpdateResult roleRes = users.updateMany(
                    Filters.eq("role", "staff"),
                    Updates.set("role", "admin")
            );
            if (roleRes.getModifiedCount() > 0) {
                log.info("Migrated {} user documents: role staff -> admin", roleRes.getModifiedCount());
            }
        };
    }
}
