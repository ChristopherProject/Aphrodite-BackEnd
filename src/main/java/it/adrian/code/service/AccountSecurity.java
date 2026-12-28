package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

/** Fresh password proof for changes to login policy, export and erasure. */
@Service
@RequiredArgsConstructor
public class AccountSecurity {
    private final UserRepository users;
    private final PasswordService passwords;
    private final RateLimiter rate;
    private final AphroditeProperties props;

    public Document confirm(String id, String password) {
        var limits = props.getRateLimit();
        String key = "account-password:" + id;
        if (!rate.tryAcquire(key, limits.getLoginMaxAttempts(), limits.getLoginWindowMs())) {
            throw ApiException.tooMany("try again later");
        }
        Document user = users.findById(id).orElseThrow(() -> ApiException.unauthorized("invalid session"));
        if (user.containsKey("deleting") || !passwords.verify(password, user.getString("hash_password"))) {
            throw ApiException.forbidden("password required");
        }
        rate.reset(key);
        return user;
    }
}
