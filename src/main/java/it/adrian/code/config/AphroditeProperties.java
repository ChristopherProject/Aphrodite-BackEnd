package it.adrian.code.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "aphrodite")
public class AphroditeProperties {

    private String serverName;
    private String userAgent;
    private String corsAllowedOrigin;
    private long onlineThresholdSeconds;
    private long storyTtlSeconds;
    private Jwt jwt = new Jwt();
    private Mongo mongo = new Mongo();
    public enum Storage { R2, GRIDFS }
    private Storage storage = Storage.R2;
    private R2 r2 = new R2();
    private Signaling signaling = new Signaling();
    private MongoTimeouts mongoTimeouts = new MongoTimeouts();
    private R2Timeouts r2Timeouts = new R2Timeouts();
    private Registration registration = new Registration();
    private Sms sms = new Sms();
    private Security security = new Security();
    private RateLimit rateLimit = new RateLimit();
    private ChainRatchet chainRatchet = new ChainRatchet();

    @Getter
    @Setter
    public static class Jwt {
        private String secret;
        /** Previous signing key — validates old tokens during grace rotation only. */
        private String previousSecret = "";
        private long expirationSeconds;
        private long refreshExpirationSeconds = 7 * 24 * 3600L;
        private long qrChallengeTtlSeconds = 60L;
        private long login2faTtlSeconds = 300L;
    }

    @Getter
    @Setter
    public static class Mongo {
        private String uri;
        private String database;
    }

    @Getter
    @Setter
    public static class R2 {
        private String endpoint;
        private String accountId;
        private String accessKeyId;
        private String secretAccessKey;
        private String bucketName;
        private String publicDomain;
    }

    @Getter
    @Setter
    public static class Signaling {
        private String path;
        private int maxTextMessageSize = 65536;
        private long maxSessionIdleTimeoutMs = 600_000L;
        /** Empty = same-origin only (derived from Host). Comma-separated list allowed. */
        private String allowedOrigins = "";
        /** Signed WS frames allowed per user per window before suspension. */
        private int rateLimitMaxFrames = 60;
        private long rateLimitWindowMs = 1000L;
        private long rateLimitSuspensionMs = 20_000L;
    }

    @Getter
    @Setter
    public static class MongoTimeouts {
        private int poolWaitMs = 2000;
        private int connectMs = 5000;
        private int socketMs = 15000;
        private int serverSelectionMs = 5000;
    }

    @Getter
    @Setter
    public static class R2Timeouts {
        private int connectMs = 5000;
        private int socketMs = 30000;
    }

    @Getter
    @Setter
    public static class Registration {
        private long otpTtlSeconds = 600;
    }

    @Getter
    @Setter
    public static class Sms {
        private String provider = "noop";
        private String accountSid;
        private String authToken;
        private String fromNumber;
    }

    @Getter
    @Setter
    public static class Security {
        private boolean cookieSecure = false;
        /** SameSite attribute for auth cookies ({@code Strict}, {@code Lax}, or empty). */
        private String cookieSameSite = "Strict";
        /** When true (or Spring profile {@code prod}), startup fails on weak secrets. */
        private boolean enforceProduction = false;
        /** Redirect HTTP to HTTPS and reject non-TLS in production checks. */
        private boolean requireTls = false;
        /** Trust {@code X-Forwarded-Proto} from reverse proxy (nginx, Caddy, CF). */
        private boolean trustForwardedHeaders = true;
        /** Comma-separated IPs/CIDRs allowed to set {@code X-Forwarded-*} (empty = loopback only). */
        private String trustedProxyCidrs = "";
        /** Comma-separated hostnames for {@code Host} header validation (empty = disabled). */
        private String allowedHosts = "";
    }

    @Getter
    @Setter
    public static class ChainRatchet {
        /** When false the signature filter is a no-op (legacy clients keep working). */
        private boolean enabled = true;
        /** Chain document TTL — after expiry the client must re-bootstrap. */
        private long ttlSeconds = 7 * 24 * 3600L;
        /** Max clock skew accepted on {@code X-Chain-Timestamp}. */
        private long maxClockSkewSeconds = 30L;
        /** Max skip-cache entries per chain (DoS bound). */
        private int maxSkipCacheEntries = 50;
        /** TTL for individual skip-cache slots. */
        private long skipCacheTtlSeconds = 300L;
        /** Max indices a single request may jump ahead (DoS bound). */
        private int maxSkipAhead = 50;
        /** Root chain key TTL — forces full re-bootstrap (aligned with JWT refresh). */
        private long rotateAfterSeconds = 900L;
        /** Max signed requests per root key before mandatory rotation (0 = time-only). */
        private int rotateAfterRequests = 500;
        /** Signed API requests allowed per user per window before suspension. */
        private int rateLimitMaxRequests = 30;
        /** Sliding window for {@link #rateLimitMaxRequests}. */
        private long rateLimitWindowMs = 1000L;
        /** Per-user cooldown when request spam is detected. */
        private long rateLimitSuspensionMs = 20_000L;
    }

    @Getter
    @Setter
    public static class RateLimit {
        // Failed login attempts per username before further requests are 429ed.
        private int loginMaxAttempts = 5;
        private long loginWindowMs = 15L * 60 * 1000;
        // OTP send (registration / 2FA / password reset) per username or phone.
        private int otpSendMaxAttempts = 3;
        private long otpSendWindowMs = 30L * 60 * 1000;
        // OTP verification attempts per challenge or username.
        private int otpVerifyMaxAttempts = 5;
        private long otpVerifyWindowMs = 15L * 60 * 1000;
    }
}
