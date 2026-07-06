package it.adrian.code.service;

import it.adrian.code.repository.E2ePublicKeyRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Secret (E2E) chat: the server stores only public keys and relays opaque
 * ciphertext envelopes over WebSocket. Message bodies are never written to
 * MongoDB — history lives exclusively in the client's IndexedDB.
 */
@Service
@RequiredArgsConstructor
public class SecretChatService {

    private static final int MAX_PUBLIC_KEY_B64 = 512;

    private final E2ePublicKeyRepository keys;
    private final UserRepository users;
    private final SocialService social;
    private final RestrictionService restrictions;

    /***
     * @param userId    authenticated user
     * @param publicKey SPKI Base64 ECDH P-256 public key
     */
    public void registerPublicKey(String userId, String publicKey) {
        if (publicKey == null || publicKey.isBlank() || publicKey.length() > MAX_PUBLIC_KEY_B64) {
            throw ApiException.badRequest("invalid public key");
        }
        keys.upsert(userId, publicKey.trim());
    }

    /***
     * @param callerUserId requester
     * @param peerUserId   target peer
     * @return peer's public key when friendship/block gates pass.
     */
    public Map<String, Object> peerPublicKey(String callerUserId, String peerUserId) {
        assertCanCommunicate(callerUserId, peerUserId);
        Document doc = keys.findByUserId(peerUserId)
                .orElseThrow(() -> ApiException.notFound("peer has no E2E key registered"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user_id", peerUserId);
        out.put("public_key", doc.getString("public_key"));
        out.put("updated_at", doc.getLong("updated_at"));
        return out;
    }

    /***
     * @param callerUserId authenticated user
     * @return own registered public key, if any.
     */
    public Optional<Map<String, Object>> ownPublicKey(String callerUserId) {
        return keys.findByUserId(callerUserId).map(doc -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("user_id", callerUserId);
            out.put("public_key", doc.getString("public_key"));
            out.put("updated_at", doc.getLong("updated_at"));
            return out;
        });
    }

    /***
     * Validates whether a secret-message envelope may be relayed. The server
     * inspects only routing metadata — never ciphertext content.
     *
     * @param fromId sender (authenticated)
     * @param toId   recipient
     * @return true when relay is allowed.
     */
    public boolean canRelay(String fromId, String toId) {
        try {
            assertCanCommunicate(fromId, toId);
            return true;
        } catch (ApiException e) {
            return false;
        }
    }

    private void assertCanCommunicate(String fromId, String toId) {
        restrictions.assertAllowed(fromId, RestrictionService.RESTRICT_MESSAGE);
        if (users.findById(toId).isEmpty()) {
            throw ApiException.notFound("peer not found");
        }
        if (social.eitherBlocked(fromId, toId)) {
            throw ApiException.forbidden("blocked");
        }
        if (!social.areFriends(fromId, toId)) {
            throw ApiException.forbidden("not friends");
        }
    }
}
