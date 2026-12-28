package it.adrian.code.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoDatabase;
import com.zerodeplibs.webpush.PushSubscription;
import com.zerodeplibs.webpush.VAPIDKeyPairs;
import com.zerodeplibs.webpush.key.PrivateKeySources;
import com.zerodeplibs.webpush.key.PublicKeySources;
import it.adrian.code.repository.DirectStateRepository;

import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

import static org.mockito.Mockito.mock;

/** Disposable server and browser keys. No network delivery. */
final class PushTestFixture {
    static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/test-only";
    private final ObjectMapper json = new ObjectMapper();
    private final String publicKey;
    private final String privateKey;
    final PushSubscription device;

    PushTestFixture() throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var server = generator.generateKeyPair();
        publicKey = Base64.getEncoder().encodeToString(server.getPublic().getEncoded());
        privateKey = Base64.getEncoder().encodeToString(server.getPrivate().getEncoded());

        var browser = generator.generateKeyPair();
        var key = VAPIDKeyPairs.of(PrivateKeySources.ofPKCS8Bytes(browser.getPrivate().getEncoded()),
                PublicKeySources.ofX509Bytes(browser.getPublic().getEncoded()));
        var auth = new byte[16];
        new SecureRandom().nextBytes(auth);
        var encoder = Base64.getUrlEncoder().withoutPadding();
        device = json.readValue("""
                {"endpoint":"%s","expirationTime":null,"keys":{"p256dh":"%s","auth":"%s"}}
                """.formatted(ENDPOINT, encoder.encodeToString(key.extractPublicKeyInUncompressedForm()),
                encoder.encodeToString(auth)), PushSubscription.class);
    }

    WebPushService service(MongoDatabase database) {
        return new WebPushService(database, mock(DirectStateRepository.class), json,
                "mailto:admin@example.org", publicKey, privateKey);
    }
}
