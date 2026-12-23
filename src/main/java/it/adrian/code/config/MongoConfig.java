package it.adrian.code.config;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.gridfs.GridFSBucket;
import com.mongodb.client.gridfs.GridFSBuckets;
import org.bson.Document;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.TimeUnit;

@Configuration
public class MongoConfig {

    public static final String MEDIA_BUCKET_NAME = "medias";

    @Bean(destroyMethod = "close")
    public MongoClient mongoClient(AphroditeProperties props) {
        AphroditeProperties.MongoTimeouts t = props.getMongoTimeouts();
        if (t.getPoolWaitMs() <= 0) throw new IllegalArgumentException("Expected a positive Mongo pool wait");
        MongoClientSettings settings = MongoClientSettings.builder()
                // Explicit URI settings take precedence over this queueing limit.
                .applyToConnectionPoolSettings(b -> b.maxWaitTime(t.getPoolWaitMs(), TimeUnit.MILLISECONDS))
                .applyConnectionString(new ConnectionString(props.getMongo().getUri()))
                .applyToSocketSettings(b -> b
                        .connectTimeout(t.getConnectMs(), TimeUnit.MILLISECONDS)
                        .readTimeout(t.getSocketMs(), TimeUnit.MILLISECONDS))
                .applyToClusterSettings(b -> b
                        .serverSelectionTimeout(t.getServerSelectionMs(), TimeUnit.MILLISECONDS))
                .build();
        return MongoClients.create(settings);
    }

    @Bean
    public MongoDatabase mongoDatabase(MongoClient client, AphroditeProperties props) {
        return client.getDatabase(props.getMongo().getDatabase());
    }

    @Bean
    public HealthIndicator messageStore(MongoDatabase database) {
        return () -> {
            try {
                database.runCommand(new Document("ping", 1));
                return Health.up().build();
            } catch (com.mongodb.MongoException unavailable) {
                return Health.down().build();
            }
        };
    }

    @Bean
    public GridFSBucket gridFSBucket(MongoDatabase database) {
        return GridFSBuckets.create(database, MEDIA_BUCKET_NAME);
    }
}
