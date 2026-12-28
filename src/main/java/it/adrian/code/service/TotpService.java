package it.adrian.code.service;

import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.HashingAlgorithm;
import dev.samstevens.totp.qr.QrData;
import dev.samstevens.totp.qr.ZxingPngQrGenerator;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import it.adrian.code.web.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.encrypt.Encryptors;
import org.springframework.security.crypto.keygen.KeyGenerators;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;

/** Device setup is returned once after password verification. Only the encrypted
 * seed is persisted. Keep the dedicated key identical on every application node. */
@Service
public class TotpService {
    private final String key;

    public TotpService(@Value("${APHRODITE_TOTP_KEY:}") String key) {
        this.key = key;
    }

    public boolean available() {
        return key != null && !key.isBlank() && key.length() >= 32;
    }

    Map<String, String> setup(String username) {
        if (!available()) throw ApiException.badRequest("authenticator unavailable");
        try {
            String secret = new DefaultSecretGenerator().generate();
            var data = new QrData.Builder().label(username).issuer("Aphrodite").secret(secret)
                    .algorithm(HashingAlgorithm.SHA1).digits(6).period(30).build();
            String image = Base64.getEncoder().encodeToString(new ZxingPngQrGenerator().generate(data));
            return Map.of("secret", secret, "qr", "data:image/png;base64," + image);
        } catch (Exception e) {
            throw ApiException.internal("authenticator setup unavailable");
        }
    }

    String seal(String owner, String secret) {
        String salt = KeyGenerators.string().generateKey();
        return salt + "." + Encryptors.delux(key, salt).encrypt(owner + ":" + secret);
    }

    /** Return the matched time step for an atomic, cross-replica anti-reuse check. */
    long verify(String owner, String sealed, String code, long seconds) {
        if (!available() || sealed == null || code == null || !code.matches("[0-9]{6}")) return -1;
        try {
            int dot = sealed.indexOf('.');
            String value = Encryptors.delux(key, sealed.substring(0, dot)).decrypt(sealed.substring(dot + 1));
            String prefix = owner + ":";
            if (!value.startsWith(prefix)) return -1;
            var generator = new DefaultCodeGenerator(HashingAlgorithm.SHA1, 6);
            byte[] submitted = code.getBytes(StandardCharsets.US_ASCII);
            long match = -1;
            for (long step = seconds / 30 - 1; step <= seconds / 30 + 1; step++) {
                String candidate = generator.generate(value.substring(prefix.length()), step);
                if (MessageDigest.isEqual(submitted, candidate.getBytes(StandardCharsets.US_ASCII))) match = step;
            }
            return match;
        } catch (Exception e) {
            return -1;
        }
    }
}
