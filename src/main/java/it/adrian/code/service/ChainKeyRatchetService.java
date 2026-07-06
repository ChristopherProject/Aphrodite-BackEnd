package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.ChainKeyRepository;
import it.adrian.code.service.chain.ChainKeyCrypto;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.Map;
import java.util.Optional;

/**
 * Symmetric key ratcheting for per-request HTTP authentication. Root chain keys
 * rotate on JWT refresh, on TTL, and after a bounded number of signed requests.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChainKeyRatchetService {

    public static final String ROTATION_REQUIRED = "chain rotation required";

    private final ChainKeyRepository chains;
    private final AphroditeProperties props;

    /***
     * Issues a fresh root key for a session family, invalidating any prior chain
     * bound to the same {@code family_id}.
     *
     * @param userId   authenticated user
     * @param familyId refresh-token rotation family
     * @return bootstrap payload (chain key sent once over TLS).
     */
    public ChainBootstrap rotateChain(String userId, String familyId) {
        chains.invalidateByFamilyId(familyId);
        return bootstrap(userId, familyId);
    }

    /***
     * @param userId   chain owner
     * @param familyId refresh-token family
     * @return new bootstrap without clearing other families (prefer {@link #rotateChain}).
     */
    public ChainBootstrap bootstrap(String userId, String familyId) {
        AphroditeProperties.ChainRatchet cfg = props.getChainRatchet();
        byte[] chainKey0 = ChainKeyCrypto.randomChainKey();
        long rotateAt = TimeUtil.nowSeconds() + cfg.getRotateAfterSeconds();
        String keyId = chains.create(userId, familyId, chainKey0, cfg.getTtlSeconds(), rotateAt);
        return new ChainBootstrap(keyId, Base64.getEncoder().encodeToString(chainKey0), 0);
    }

    /***
     * Verifies a signed request and advances ratchet state. Returns normally on
     * success; throws {@link ApiException} 401 on replay, mismatch, or lost race.
     */
    public void verifyAndAdvance(String keyId, String userId, int requestIndex, long timestamp,
                                 String nonce, String signatureHex, String method, String path, String body) {
        if (!ChainKeyCrypto.isValidNonce(nonce)) {
            throw ApiException.unauthorized("invalid chain nonce");
        }

        AphroditeProperties.ChainRatchet cfg = props.getChainRatchet();
        validateTimestamp(timestamp, cfg.getMaxClockSkewSeconds());

        byte[] presentedSig = ChainKeyCrypto.fromHex(signatureHex);
        if (presentedSig == null) {
            throw ApiException.unauthorized("invalid chain signature encoding");
        }

        Document doc = chains.findByKeyId(keyId)
                .orElseThrow(() -> ApiException.unauthorized("unknown chain key"));
        if (!userId.equals(doc.getString("user_id"))) {
            throw ApiException.unauthorized("chain key ownership mismatch");
        }

        int expectedCounter = doc.getInteger("expected_counter", 0);
        assertRotationNotDue(doc, expectedCounter, cfg);

        byte[] chainKey = ChainKeyRepository.decodeKey(doc.get("chain_key"));
        Document skipCache = doc.get("skip_cache", Document.class);

        if (requestIndex == expectedCounter) {
            verifyAtCurrent(chainKey, presentedSig, method, path, timestamp, nonce, body);
            byte[] nextChain = ChainKeyCrypto.deriveNextChainKey(chainKey);
            if (!chains.advanceIfExpected(keyId, expectedCounter, nextChain, requestIndex + 1, skipCache)) {
                throw ApiException.unauthorized("chain replay detected");
            }
            return;
        }

        if (requestIndex > expectedCounter) {
            int gap = requestIndex - expectedCounter;
            if (gap > cfg.getMaxSkipAhead()) {
                throw ApiException.unauthorized("chain index too far ahead — re-bootstrap required");
            }
            SkipAdvanceResult result = deriveSkipAndVerify(
                    chainKey, expectedCounter, requestIndex, skipCache,
                    presentedSig, method, path, timestamp, nonce, body, cfg);
            if (!chains.advanceIfExpected(
                    keyId, expectedCounter, result.nextChainKey(), result.nextCounter(), result.skipCache())) {
                throw ApiException.unauthorized("chain replay detected");
            }
            return;
        }

        Optional<byte[]> cached = ChainKeyRepository.getSkipEntry(skipCache, requestIndex);
        if (cached.isEmpty()) {
            throw ApiException.unauthorized("chain replay or expired skip slot");
        }
        verifySignature(cached.get(), presentedSig, method, path, timestamp, nonce, body);
        Document pruned = ChainKeyRepository.removeSkipEntry(skipCache, requestIndex);
        if (!chains.consumeSkipIfPresent(keyId, expectedCounter, requestIndex, chainKey, pruned)) {
            throw ApiException.unauthorized("chain replay detected");
        }
    }

    /***
     * Verifies a signed WebSocket frame and advances the independent WS ratchet.
     * Uses the same root {@code key_id} but a separate counter/skip cache.
     */
    public void verifyAndAdvanceWs(String keyId, String userId, int requestIndex, long timestamp,
                                   String nonce, String signatureHex, String type, String to, String body) {
        if (!ChainKeyCrypto.isValidNonce(nonce)) {
            throw ApiException.unauthorized("invalid ws nonce");
        }

        AphroditeProperties.ChainRatchet cfg = props.getChainRatchet();
        validateTimestamp(timestamp, cfg.getMaxClockSkewSeconds());

        byte[] presentedSig = ChainKeyCrypto.fromHex(signatureHex);
        if (presentedSig == null) {
            throw ApiException.unauthorized("invalid ws signature encoding");
        }

        Document doc = chains.findByKeyId(keyId)
                .orElseThrow(() -> ApiException.unauthorized("unknown chain key"));
        if (!userId.equals(doc.getString("user_id"))) {
            throw ApiException.unauthorized("chain key ownership mismatch");
        }

        int expectedCounter = doc.getInteger("ws_expected_counter", 0);
        assertRotationNotDue(doc, doc.getInteger("expected_counter", 0), cfg);

        byte[] wsChainKey = ChainKeyRepository.decodeWsChainKey(doc);
        Document skipCache = doc.get("ws_skip_cache", Document.class);

        if (requestIndex == expectedCounter) {
            verifyWsAtCurrent(wsChainKey, presentedSig, type, to, timestamp, nonce, body);
            byte[] nextChain = ChainKeyCrypto.deriveNextWsChainKey(wsChainKey);
            if (!chains.advanceWsIfExpected(keyId, expectedCounter, nextChain, requestIndex + 1, skipCache)) {
                throw ApiException.unauthorized("ws replay detected");
            }
            return;
        }

        if (requestIndex > expectedCounter) {
            int gap = requestIndex - expectedCounter;
            if (gap > cfg.getMaxSkipAhead()) {
                throw ApiException.unauthorized("ws index too far ahead — re-bootstrap required");
            }
            SkipAdvanceResult result = deriveWsSkipAndVerify(
                    wsChainKey, expectedCounter, requestIndex, skipCache,
                    presentedSig, type, to, timestamp, nonce, body, cfg);
            if (!chains.advanceWsIfExpected(
                    keyId, expectedCounter, result.nextChainKey(), result.nextCounter(), result.skipCache())) {
                throw ApiException.unauthorized("ws replay detected");
            }
            return;
        }

        Optional<byte[]> cached = ChainKeyRepository.getSkipEntry(skipCache, requestIndex);
        if (cached.isEmpty()) {
            throw ApiException.unauthorized("ws replay or expired skip slot");
        }
        verifyWsSignature(cached.get(), presentedSig, type, to, timestamp, nonce, body);
        Document pruned = ChainKeyRepository.removeSkipEntry(skipCache, requestIndex);
        if (!chains.consumeWsSkipIfPresent(keyId, expectedCounter, requestIndex, wsChainKey, pruned)) {
            throw ApiException.unauthorized("ws replay detected");
        }
    }

    /***
     * @param keyId chain to invalidate (client lost state / manual reset).
     */
    public void invalidate(String keyId) {
        chains.invalidate(keyId);
    }

    /***
     * @param familyId refresh-token family whose chains should be discarded.
     */
    public void invalidateByFamilyId(String familyId) {
        chains.invalidateByFamilyId(familyId);
    }

    /***
     * @param userId revoke every chain for the user (logout-all).
     */
    public void invalidateAllForUser(String userId) {
        chains.invalidateAllForUser(userId);
    }

    /***
     * @param bootstrap client-side bootstrap record
     * @return JSON-friendly map for auth responses.
     */
    public Map<String, Object> bootstrapResponse(ChainBootstrap bootstrap) {
        return Map.of(
                "chainKeyId", bootstrap.keyId(),
                "chainKey", bootstrap.chainKeyBase64(),
                "chainIndex", bootstrap.counter());
    }

    private void assertRotationNotDue(Document doc, int expectedCounter, AphroditeProperties.ChainRatchet cfg) {
        Long rotateAt = doc.getLong("rotate_at");
        if (rotateAt != null && TimeUtil.nowSeconds() >= rotateAt) {
            throw ApiException.unauthorized(ROTATION_REQUIRED);
        }
        if (cfg.getRotateAfterRequests() > 0 && expectedCounter >= cfg.getRotateAfterRequests()) {
            throw ApiException.unauthorized(ROTATION_REQUIRED);
        }
    }

    private void verifyAtCurrent(byte[] chainKey, byte[] presentedSig,
                                 String method, String path, long timestamp, String nonce, String body) {
        byte[] messageKey = ChainKeyCrypto.deriveMessageKey(chainKey);
        verifySignature(messageKey, presentedSig, method, path, timestamp, nonce, body);
    }

    private SkipAdvanceResult deriveSkipAndVerify(byte[] chainKey, int expectedCounter, int requestIndex,
                                                  Document skipCache, byte[] presentedSig,
                                                  String method, String path, long timestamp, String nonce,
                                                  String body, AphroditeProperties.ChainRatchet cfg) {
        byte[] currentChain = chainKey;
        Document cache = skipCache == null ? new Document() : new Document(skipCache);

        for (int i = expectedCounter; i <= requestIndex; i++) {
            byte[] messageKey = ChainKeyCrypto.deriveMessageKey(currentChain);
            if (i == requestIndex) {
                verifySignature(messageKey, presentedSig, method, path, timestamp, nonce, body);
            } else {
                cache = ChainKeyRepository.putSkipEntry(
                        cache, i, messageKey, cfg.getSkipCacheTtlSeconds(), cfg.getMaxSkipCacheEntries());
            }
            currentChain = ChainKeyCrypto.deriveNextChainKey(currentChain);
        }
        return new SkipAdvanceResult(currentChain, requestIndex + 1, cache);
    }

    private void verifySignature(byte[] messageKey, byte[] presentedSig,
                                 String method, String path, long timestamp, String nonce, String body) {
        byte[] expected = ChainKeyCrypto.signRequest(messageKey, method, path, timestamp, nonce, body);
        if (!ChainKeyCrypto.constantTimeEquals(expected, presentedSig)) {
            throw ApiException.unauthorized("chain signature mismatch");
        }
    }

    private void verifyWsAtCurrent(byte[] wsChainKey, byte[] presentedSig,
                                   String type, String to, long timestamp, String nonce, String body) {
        byte[] messageKey = ChainKeyCrypto.deriveWsMessageKey(wsChainKey);
        verifyWsSignature(messageKey, presentedSig, type, to, timestamp, nonce, body);
    }

    private SkipAdvanceResult deriveWsSkipAndVerify(byte[] wsChainKey, int expectedCounter, int requestIndex,
                                                    Document skipCache, byte[] presentedSig,
                                                    String type, String to, long timestamp, String nonce,
                                                    String body, AphroditeProperties.ChainRatchet cfg) {
        byte[] currentChain = wsChainKey;
        Document cache = skipCache == null ? new Document() : new Document(skipCache);

        for (int i = expectedCounter; i <= requestIndex; i++) {
            byte[] messageKey = ChainKeyCrypto.deriveWsMessageKey(currentChain);
            if (i == requestIndex) {
                verifyWsSignature(messageKey, presentedSig, type, to, timestamp, nonce, body);
            } else {
                cache = ChainKeyRepository.putSkipEntry(
                        cache, i, messageKey, cfg.getSkipCacheTtlSeconds(), cfg.getMaxSkipCacheEntries());
            }
            currentChain = ChainKeyCrypto.deriveNextWsChainKey(currentChain);
        }
        return new SkipAdvanceResult(currentChain, requestIndex + 1, cache);
    }

    private void verifyWsSignature(byte[] wsMessageKey, byte[] presentedSig,
                                   String type, String to, long timestamp, String nonce, String body) {
        byte[] expected = ChainKeyCrypto.signWsFrame(wsMessageKey, type, to, timestamp, nonce, body);
        if (!ChainKeyCrypto.constantTimeEquals(expected, presentedSig)) {
            throw ApiException.unauthorized("ws signature mismatch");
        }
    }

    private void validateTimestamp(long timestamp, long maxSkewSeconds) {
        long now = System.currentTimeMillis() / 1000;
        if (Math.abs(now - timestamp) > maxSkewSeconds) {
            throw ApiException.unauthorized("chain timestamp out of range");
        }
    }

    private record SkipAdvanceResult(byte[] nextChainKey, int nextCounter, Document skipCache) {}

    /**
     * One-time bootstrap material returned to the client after JWT authentication.
     */
    public record ChainBootstrap(String keyId, String chainKeyBase64, int counter) {}
}
