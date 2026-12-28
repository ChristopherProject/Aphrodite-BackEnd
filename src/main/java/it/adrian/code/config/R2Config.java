package it.adrian.code.config;

import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.net.URI;
import java.time.Duration;

@Configuration
public class R2Config {

    @Bean
    @ConditionalOnProperty(name = "aphrodite.storage", havingValue = "r2", matchIfMissing = true)
    public S3Client r2Client(AphroditeProperties props) {
        AphroditeProperties.R2 r2 = props.getR2();
        AphroditeProperties.R2Timeouts t = props.getR2Timeouts();
        String endpoint = r2.getEndpoint();
        if (endpoint == null || endpoint.isBlank()) {
            endpoint = "https://" + r2.getAccountId() + ".r2.cloudflarestorage.com";
        }
        return S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(r2.getAccessKeyId(), r2.getSecretAccessKey())))
                .httpClient(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofMillis(t.getConnectMs()))
                        .socketTimeout(Duration.ofMillis(t.getSocketMs()))
                        .build())
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }
}
