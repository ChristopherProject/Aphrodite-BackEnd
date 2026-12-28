package it.adrian.code.service;

import com.yubico.webauthn.*;
import com.yubico.webauthn.data.*;
import com.yubico.webauthn.exception.AssertionFailedException;
import com.yubico.webauthn.exception.RegistrationFailedException;
import it.adrian.code.repository.PasskeyRepository;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class PasskeyService {
    private final String origin;
    private final RelyingParty rp;
    private final PasskeyRepository keys;
    private final AuthService auth;
    private final AccountSecurity security;
    private final RateLimiter rate;

    public PasskeyService(@Value("${APHRODITE_PASSKEY_ORIGIN:http://localhost:8080}") String origin,
                          @Value("${APHRODITE_PASSKEY_RP_ID:localhost}") String rpId, PasskeyRepository keys,
                          AuthService auth, AccountSecurity security, RateLimiter rate) {
        this.origin = origin;
        this.auth = auth;
        this.keys = keys;
        this.security = security;
        this.rate = rate;
        var site = URI.create(origin);
        String host = site.getHost();
        if (host == null || site.getUserInfo() != null || !site.getPath().isEmpty()
                || site.getQuery() != null || site.getFragment() != null
                || !("https".equals(site.getScheme()) || "http".equals(site.getScheme()) && "localhost".equals(host))
                || !(host.equals(rpId) || host.endsWith("." + rpId))) {
            throw new IllegalArgumentException("Invalid passkey origin or relying party ID");
        }
        rp = RelyingParty.builder().identity(RelyingPartyIdentity.builder().id(rpId).name("Aphrodite").build())
                .credentialRepository(keys).origins(Set.of(origin)).build();
    }

    public String origin() {
        return origin;
    }

    private void check(String requestOrigin) {
        if (!origin.equals(requestOrigin)) throw ApiException.forbidden("unsupported origin");
    }

    public record Options(String challenge, String options) {}

    public Options register(String requestOrigin, AuthenticatedUser caller, String password, String label) {
        check(requestOrigin);
        String owner = caller.userId();
        if (caller.sessionId() == null || caller.sessionId().isBlank() || label.isBlank() || label.length() > 60
                || keys.list(owner).size() >= 10) throw ApiException.badRequest("invalid registration");
        String name = security.confirm(owner, password).getString("username");
        var user = UserIdentity.builder().name(name).displayName(name).id(keys.handle(owner)).build();
        var preferences = AuthenticatorSelectionCriteria.builder().residentKey(ResidentKeyRequirement.REQUIRED)
                .userVerification(UserVerificationRequirement.REQUIRED).build();
        var request = rp.startRegistration(StartRegistrationOptions.builder().user(user)
                .authenticatorSelection(preferences).timeout(90000L).build());
        try {
            String id = keys.begin("register", owner, caller.sessionId(), label.strip(), request.toJson());
            return new Options(id, request.toCredentialsCreateJson());
        } catch (IOException e) {
            throw ApiException.internal("registration unavailable");
        }
    }

    public void complete(String requestOrigin, AuthenticatedUser caller, String challenge, String credential) {
        check(requestOrigin);
        var row = keys.consume(challenge, "register", caller.userId(), caller.sessionId())
                .orElseThrow(() -> ApiException.badRequest("registration expired"));
        if (credential.length() > 65536 || keys.list(caller.userId()).size() >= 10) {
            throw ApiException.badRequest("invalid registration");
        }
        try {
            var request = PublicKeyCredentialCreationOptions.fromJson(row.getString("options"));
            var response = PublicKeyCredential.parseRegistrationResponseJson(credential);
            var result = rp.finishRegistration(FinishRegistrationOptions.builder().request(request).response(response).build());
            if (!result.isUserVerified()) throw ApiException.badRequest("verify your identity");
            keys.add(caller.userId(), row.getString("label"), request.getUser().getId(), result);
        } catch (IOException | RegistrationFailedException | IllegalArgumentException e) {
            throw ApiException.badRequest("registration rejected");
        }
    }

    public Options start(String requestOrigin, String address) {
        check(requestOrigin);
        if (!rate.tryAcquire("passkey:" + address, 60, 60000L)) throw ApiException.tooMany("try later");
        var request = rp.startAssertion(StartAssertionOptions.builder()
                .userVerification(UserVerificationRequirement.REQUIRED).timeout(90000L).build());
        try {
            String id = keys.begin("login", null, null, null, request.toJson());
            return new Options(id, request.toCredentialsGetJson());
        } catch (IOException e) {
            throw ApiException.internal("passkey unavailable");
        }
    }

    public Options unlockOptions(String origin, AuthenticatedUser caller) {
        check(origin);
        if (!rate.tryAcquire("unlock:" + caller.userId(), 15, 60000L)) throw ApiException.tooMany("try later");
        var request = rp.startAssertion(StartAssertionOptions.builder().username(caller.username())
                .userVerification(UserVerificationRequirement.REQUIRED).timeout(90000L).build());
        try {
            String id = keys.begin("unlock", caller.userId(), caller.sessionId(), null, request.toJson());
            return new Options(id, request.toCredentialsGetJson());
        } catch (IOException e) {
            throw ApiException.internal("verification unavailable");
        }
    }

    public void unlock(String origin, AuthenticatedUser caller, String challenge, String credential) {
        check(origin);
        var row = keys.consume(challenge, "unlock", caller.userId(), caller.sessionId())
                .orElseThrow(() -> ApiException.badRequest("challenge expired"));
        if (!caller.userId().equals(verifyAssertion(row, credential).getString("_id")))
            throw ApiException.forbidden("wrong account");
    }

    public Map<String, Object> finish(String requestOrigin, String challenge, String credential) {
        check(requestOrigin);
        var row = keys.consume(challenge, "login", null, null)
                .orElseThrow(() -> ApiException.unauthorized("challenge expired"));
        return auth.afterPrimaryProof(verifyAssertion(row, credential));
    }

    private org.bson.Document verifyAssertion(org.bson.Document row, String credential) {
        if (credential.length() > 65536) throw ApiException.badRequest("invalid credential");
        try {
            var request = AssertionRequest.fromJson(row.getString("options"));
            var response = PublicKeyCredential.parseAssertionResponseJson(credential);
            var result = rp.finishAssertion(FinishAssertionOptions.builder().request(request).response(response).build());
            if (!result.isSuccess() || !result.isUserVerified()) throw ApiException.unauthorized("verification failed");
            var user = keys.recordUse(result).orElseThrow(() -> ApiException.unauthorized("credential unavailable"));
            return user;
        } catch (IOException | AssertionFailedException | IllegalArgumentException e) {
            throw ApiException.unauthorized("verification failed");
        }
    }

    public List<PasskeyRepository.Device> list(String owner) {
        return keys.list(owner);
    }

    public void remove(String owner, String password, String id) {
        security.confirm(owner, password);
        if (!keys.remove(owner, id)) throw ApiException.notFound("passkey not found");
    }
}
