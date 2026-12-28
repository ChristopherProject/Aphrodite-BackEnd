package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReturnDocument;
import com.yubico.webauthn.AssertionResult;
import com.yubico.webauthn.CredentialRepository;
import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.RegistrationResult;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/** The authenticator's user handle is random and independent of public account identifiers. */
@Repository
public class PasskeyRepository implements CredentialRepository {
    private final MongoCollection<Document> keys;
    private final MongoCollection<Document> handles;
    private final MongoCollection<Document> challenges;
    private final UserRepository users;
    private final SecureRandom random = new SecureRandom();

    public PasskeyRepository(MongoDatabase db, UserRepository users) {
        this.users = users;
        keys = db.getCollection("passkeys");
        handles = db.getCollection("passkey_handles");
        challenges = db.getCollection("passkey_challenges");
        keys.createIndex(Indexes.ascending("owner"));
        handles.createIndex(Indexes.ascending("handle"), new IndexOptions().unique(true));
        challenges.createIndex(Indexes.ascending("expires"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        challenges.createIndex(Indexes.ascending("owner"));
    }

    private static ByteArray bytes(String encoded) {
        return new ByteArray(Base64.getUrlDecoder().decode(encoded));
    }

    public ByteArray handle(String owner) {
        byte[] nonce = new byte[32];
        random.nextBytes(nonce);
        var row = handles.findOneAndUpdate(eq("_id", owner), setOnInsert("handle", new ByteArray(nonce).getBase64Url()),
                new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER));
        return bytes(row.getString("handle"));
    }

    public String begin(String action, String owner, String session, String label, String json) {
        String id = UUID.randomUUID().toString();
        challenges.insertOne(new Document("_id", id).append("action", action).append("owner", owner)
                .append("session", session).append("label", label).append("options", json)
                .append("expires", Date.from(Instant.now().plusSeconds(120))));
        return id;
    }

    public Optional<Document> consume(String id, String action, String owner, String session) {
        return Optional.ofNullable(challenges.findOneAndDelete(and(eq("_id", id), eq("action", action),
                eq("owner", owner), eq("session", session), gt("expires", new Date()))));
    }

    @Override
    public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username) {
        Set<PublicKeyCredentialDescriptor> ids = new HashSet<>();
        users.findByUsername(username).ifPresent(user -> {
            for (Document key : keys.find(eq("owner", user.getString("_id")))) {
                ids.add(PublicKeyCredentialDescriptor.builder().id(bytes(key.getString("_id"))).build());
            }
        });
        return ids;
    }

    @Override
    public Optional<ByteArray> getUserHandleForUsername(String username) {
        return users.findByUsername(username).map(row -> handles.find(eq("_id", row.getString("_id"))).first())
                .map(row -> bytes(row.getString("handle")));
    }

    @Override
    public Optional<String> getUsernameForUserHandle(ByteArray handle) {
        return Optional.ofNullable(handles.find(eq("handle", handle.getBase64Url())).first())
                .flatMap(row -> users.findById(row.getString("_id"))).map(row -> row.getString("username"));
    }

    @Override
    public Optional<RegisteredCredential> lookup(ByteArray id, ByteArray handle) {
        return lookupAll(id).stream().filter(key -> key.getUserHandle().equals(handle)).findFirst();
    }

    @Override
    public Set<RegisteredCredential> lookupAll(ByteArray id) {
        Document row = keys.find(eq("_id", id.getBase64Url())).first();
        if (row == null) return Set.of();
        return Set.of(RegisteredCredential.builder().credentialId(id).userHandle(bytes(row.getString("handle")))
                .publicKeyCose(bytes(row.getString("publicKey"))).signatureCount(row.getLong("counter")).build());
    }

    public void add(String owner, String label, ByteArray handle, RegistrationResult registration) {
        keys.insertOne(new Document("_id", registration.getKeyId().getId().getBase64Url())
                .append("owner", owner).append("handle", handle.getBase64Url()).append("label", label)
                .append("publicKey", registration.getPublicKeyCose().getBase64Url())
                .append("counter", registration.getSignatureCount()).append("created", Instant.now().getEpochSecond()));
    }

    /** Pair verification with a conditional write so a concurrently removed credential
     * cannot complete sign-in. Some authenticators legitimately always report zero. */
    public Optional<Document> recordUse(AssertionResult result) {
        var key = result.getCredential();
        var row = keys.findOneAndUpdate(and(eq("_id", key.getCredentialId().getBase64Url()),
                        eq("handle", key.getUserHandle().getBase64Url()), eq("counter", key.getSignatureCount())),
                combine(set("counter", result.getSignatureCount()), set("lastUsed", Instant.now().getEpochSecond())));
        if (row == null) return Optional.empty();
        return users.findById(row.getString("owner")).filter(user -> result.getUsername().equals(user.getString("username")));
    }

    public record Device(String id, String label, long created, Long lastUsed) {}

    public List<Device> list(String owner) {
        List<Device> result = new ArrayList<>();
        for (var key : keys.find(eq("owner", owner))) {
            result.add(new Device(key.getString("_id"), key.getString("label"), key.getLong("created"), key.getLong("lastUsed")));
        }
        return result;
    }

    public boolean remove(String owner, String id) {
        return keys.deleteOne(and(eq("_id", id), eq("owner", owner))).getDeletedCount() == 1;
    }
}
