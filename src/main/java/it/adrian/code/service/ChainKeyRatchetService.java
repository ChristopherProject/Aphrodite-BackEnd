package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.ChainKeyRepository;
import it.adrian.code.service.chain.ChainKeyCrypto;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.Map;
import java.util.Optional;

/**
 * Symmetric key ratcheting for per-request HTTP authentication. Each verified
 * request advances the chain with a fresh HMAC derived from a single-use
 * message key; the same signed payload cannot be accepted twice even when the
 * JWT is still valid.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChainKeyRatchetService {

    private final ChainKeyRepository chains;
    private final AphroditeProperties props;

    /***
     * @param userId authenticated user issuing a new chain
     * @return bootstrap payload for the client (chain key sent once over TLS).
     */
    public ChainBootstrap bootstrap(String userId) {
        AphroditeProperties.ChainRatchet cfg = props.getChainRatchet();
        byte[] chainKey0 = ChainKeyCrypto.randomChainKey();
        String keyId = chains.create(userId, chainKey0, cfg.getTtlSeconds());
        return new ChainBootstrap(keyId, Base64.getEncoder().encodeToString(chainKey0), 0);
    }

    /***
     * Verifies a signed request and advances ratchet state. Returns normally on
     * success; throws {@link ApiException} 401 on replay, mismatch, or lost race.
     *
     * @param keyId         {@code X-Chain-Key-Id}
     * @param userId        caller from JWT (must own the chain)
     * @param requestIndex  {@code X-Chain-Index}
     * @param timestamp     {@code X-Chain-Timestamp}
     * @param nonce         {@code X-Chain-Nonce} — fresh random per request
     * @param signatureHex  {@code X-Chain-Signature}
     * @param method        HTTP method
     * @param path          signing path
     * @param body          raw body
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

        // requestIndex < expectedCounter — out-of-order delivery via skip cache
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
     * @param keyId chain to invalidate (client lost state / manual reset).
     */
    public void invalidate(String keyId) {
        chains.invalidate(keyId);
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
