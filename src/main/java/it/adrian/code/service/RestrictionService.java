package it.adrian.code.service;

import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * Per-user feature gates. The admin can flag accounts (e.g. abusive users)
 * with restrictions that block specific actions; the relevant services call
 * {@link #assertAllowed} before performing the action.
 */
@Service
@RequiredArgsConstructor
public class RestrictionService {

    public static final String RESTRICT_STORY = "story";
    public static final String RESTRICT_POST = "post";
    public static final String RESTRICT_MEDIA = "media";
    public static final String RESTRICT_MESSAGE = "message";
    public static final String RESTRICT_CALL = "call";

    public static final Set<String> KNOWN = Set.of(
            RESTRICT_STORY, RESTRICT_POST, RESTRICT_MEDIA, RESTRICT_MESSAGE, RESTRICT_CALL);

    private final UserRepository users;

    /***
     *
     * @param userId target account id
     * @param permission restriction token to check
     * @throws ApiException 401-equivalent ("action restricted") when the user
     *         has been gated out of this action by an administrator.
     */
    public void assertAllowed(String userId, String permission) {
        if (users.getRestrictions(userId).contains(permission)) {
            throw ApiException.unauthorized("action restricted by admin: " + permission);
        }
    }

    /***
     *
     * @param userId target account id
     * @return current list of restriction tokens applied to the user.
     */
    public List<String> currentRestrictions(String userId) {
        return users.getRestrictions(userId);
    }
}
