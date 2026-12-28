package it.adrian.code.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** Builds RTCConfiguration for a single call, using coturn's time-limited REST credentials. */
@Service
public class IceService {
    public record Configuration(List<Server> iceServers, String iceTransportPolicy) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Server(List<String> urls, String username, String credential) {}

    private final List<String> stun;
    private final List<String> turn;
    private final SecretKeySpec turnKey;
    private final int ttlSeconds;
    private final String policy;

    public IceService(@Value("${aphrodite.ice.stun-urls}") String stunUrls,
                      @Value("${aphrodite.ice.turn-urls}") String turnUrls,
                      @Value("${aphrodite.ice.turn-secret}") String secret,
                      @Value("${aphrodite.ice.turn-ttl-seconds}") int ttlSeconds,
                      @Value("${aphrodite.ice.transport-policy}") String policy) {
        this.stun = urls(stunUrls, false);
        this.turn = urls(turnUrls, true);
        if (turn.isEmpty() != secret.isBlank()) {
            throw new IllegalArgumentException("Configure TURN URLs and the TURN secret together");
        }
        if (!"all".equals(policy) && !"relay".equals(policy)) {
            throw new IllegalArgumentException("ICE transport policy must be all or relay");
        }
        if ("relay".equals(policy) && turn.isEmpty()) {
            throw new IllegalArgumentException("The relay policy requires TURN");
        }
        if (ttlSeconds < 60 || ttlSeconds > 86400) {
            throw new IllegalArgumentException("TURN credential lifetime must be between 60 and 86400 seconds");
        }
        this.turnKey = turn.isEmpty() ? null : new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1");
        this.ttlSeconds = ttlSeconds;
        this.policy = policy;
    }

    public boolean available() { return turnKey != null; }
    public boolean required() { return "relay".equals(policy); }

    public Configuration configuration(String userId, long nowSeconds) {
        return configuration(userId, nowSeconds, false);
    }

    public Configuration configuration(String userId, long nowSeconds, boolean personalRelay) {
        boolean relay = required() || personalRelay;
        if (relay && !available()) throw it.adrian.code.web.exception.ApiException.badRequest("TURN unavailable");
        var servers = new ArrayList<Server>(2);
        if (!stun.isEmpty() && !relay) servers.add(new Server(stun, null, null));
        if (turnKey != null) {
            String username = (nowSeconds + ttlSeconds) + ":" + userId;
            servers.add(new Server(turn, username, credential(username)));
        }
        return new Configuration(List.copyOf(servers), relay ? "relay" : "all");
    }

    private String credential(String username) {
        try {
            Mac mac = Mac.getInstance(turnKey.getAlgorithm());
            mac.init(turnKey);
            return Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot issue a temporary TURN credential", ex);
        }
    }

    private static List<String> urls(String value, boolean turn) {
        if (value.isBlank()) return List.of();
        var entries = Arrays.stream(value.split(",", -1)).map(String::trim).distinct().toList();
        if (!entries.stream().allMatch(url -> validUrl(url, turn))) {
            throw new IllegalArgumentException("Invalid " + (turn ? "TURN" : "STUN") + " URL");
        }
        return entries;
    }

    private static boolean validUrl(String url, boolean turn) {
        if (turn ? !(url.startsWith("turn:") || url.startsWith("turns:")) : !url.startsWith("stun:")) {
            return false;
        }
        // ICE URLs omit the two slashes. Use URI's authority parser for hosts, IPv6 and ports.
        try {
            URI uri = URI.create("ice://" + url.substring(url.indexOf(':') + 1));
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                    || !uri.getRawPath().isEmpty() || uri.getRawAuthority().endsWith(":")
                    || uri.getPort() == 0 || uri.getPort() > 65535) return false;
            String query = uri.getRawQuery();
            return query == null || (turn && ("transport=tcp".equals(query)
                    || (url.startsWith("turn:") && "transport=udp".equals(query))));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
