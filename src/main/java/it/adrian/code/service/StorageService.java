package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

/**
 * Uploads media to Cloudflare R2 (S3-compatible) and returns the public URL.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StorageService {

    private final S3Client s3;
    private final AphroditeProperties props;

    /***
     *
     * @param input request body input stream containing the media bytes
     * @param userId caller's user id (used in the object key)
     * @param extension file extension to append to the object key (jpg/png/mp4)
     * @param contentType the HTTP Content-Type for the uploaded object
     * @param folder logical folder under the bucket (photo/video/profile_pic/...)
     * @return the publicly accessible URL of the uploaded object.
     */
    public String upload(InputStream input, String userId, String extension, String contentType, String folder) {
        try {
            return upload(input.readAllBytes(), userId, extension, contentType, folder);
        } catch (IOException e) {
            log.error("R2 upload read failed", e);
            throw ApiException.internal("media upload failed");
        }
    }

    /***
     *
     * @param bytes validated media bytes
     * @param userId caller's user id (used in the object key)
     * @param extension file extension to append to the object key
     * @param contentType the HTTP Content-Type for the uploaded object
     * @param folder logical folder under the bucket
     * @return the publicly accessible URL of the uploaded object.
     */
    public String upload(byte[] bytes, String userId, String extension, String contentType, String folder) {
        try {
            String key = folder + "/" + userId + "/" + UUID.randomUUID() + "." + extension;
            s3.putObject(
                    PutObjectRequest.builder()
                            .bucket(props.getR2().getBucketName())
                            .key(key)
                            .contentType(contentType)
                            .contentLength((long) bytes.length)
                            .build(),
                    RequestBody.fromInputStream(new ByteArrayInputStream(bytes), bytes.length)
            );
            return baseUrl() + key;
        } catch (Exception e) {
            log.error("R2 upload failed", e);
            throw ApiException.internal("media upload failed");
        }
    }
    private String baseUrl() {
        String base = props.getR2().getPublicDomain();
        if (base == null || base.isBlank()) {
            base = "https://" + props.getR2().getAccountId() + ".r2.cloudflarestorage.com/"
                    + props.getR2().getBucketName();
        }
        return base.endsWith("/") ? base : base + "/";
    }

    /** Older stories live in the public media store until their original expiry. */
    public byte[] legacyStory(String user, String url) {
        String prefix = baseUrl() + "story/" + user + "/";
        if (url == null || !url.startsWith(prefix) || !url.substring(prefix.length()).matches("[0-9a-f-]{36}\\.(jpg|png|mp4)"))
            throw ApiException.notFound("story missing");
        return s3.getObjectAsBytes(r -> r.bucket(props.getR2().getBucketName())
                .key(url.substring(baseUrl().length()))).asByteArray();
    }

    /** Delete only an object produced by this uploader for this story's owner. */
    public boolean deleteOwned(String userId, String url) {
        String prefix = "story/" + userId + "/";
        String value = baseUrl() + prefix;
        if (url == null || !url.startsWith(value)) return false;
        String suffix = url.substring(value.length());
        if (!suffix.matches("[0-9a-f-]{36}\\.(jpg|png|mp4)")) return false;
        s3.deleteObject(r -> r.bucket(props.getR2().getBucketName()).key(prefix + suffix));
        return true;
    }
}
