package it.adrian.code.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;
import static it.adrian.code.repository.CollectionNames.GROUPS;

/** One revocable, expiring link per room. A link never grants a channel write role. */
@Service
@RequiredArgsConstructor
public class RoomInvitationService {
    private final MongoDatabase db;
    private final GroupRepository groups;
    private final UserRepository users;
    private final RealtimeNotifier events;
    private final SecureRandom random = new SecureRandom();

    public record Invite(String link, String qr, long expires) {}
    public record Preview(String name, boolean channel, boolean member) {}

    public void permissions(String actor, String room, String user, List<String> rights) {
        groups.grant(room, actor, user, rights);
        events.notifyRoom(room, true, null);
    }

    private String digest(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private String qr(String link) {
        try {
            var code = new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 300, 300);
            var image = new BufferedImage(300, 300, BufferedImage.TYPE_BYTE_BINARY);
            for (int x = 0; x < 300; x++) {
                for (int y = 0; y < 300; y++) image.setRGB(x, y, code.get(x, y) ? 0 : 0xffffff);
            }
            var output = new ByteArrayOutputStream();
            ImageIO.write(image, "png", output);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
        } catch (WriterException | IOException e) {
            throw ApiException.internal("could not generate QR code");
        }
    }

    public Invite create(String actor, String room, String origin) {
        URI base;
        try { base = URI.create(origin); }
        catch (IllegalArgumentException ex) { throw ApiException.badRequest("invalid origin"); }
        if (base.getHost() == null || !List.of("https", "http").contains(base.getScheme())
                || base.getUserInfo() != null || !base.getPath().isEmpty() || base.getQuery() != null
                || base.getFragment() != null || origin.length() > 350) throw ApiException.badRequest("invalid origin");

        Bson eligible = and(GroupRepository.authorized(room, actor, "invite", null), exists("garden",false), exists("club",false));
        Document group = db.getCollection(GROUPS).find(eligible).first();
        if (group == null) throw ApiException.forbidden("cannot create invite");
        byte[] source = new byte[32];
        random.nextBytes(source);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(source);
        String path = Boolean.TRUE.equals(group.getBoolean("is_channel")) ? "/channels" : "/groups";
        String link = origin + path + "#invite=" + room + "." + token;
        String png = qr(link);
        Date until = Date.from(Instant.now().plusSeconds(86_400));
        Document invite = new Document("by", actor).append("digest", digest(token)).append("expires", until);
        if (db.getCollection(GROUPS).updateOne(eligible, set("invite", invite)).getMatchedCount() == 0) {
            throw ApiException.forbidden("cannot create invite");
        }
        return new Invite(link, png, until.getTime());
    }

    public void revoke(String actor, String room) {
        if (db.getCollection(GROUPS).updateOne(GroupRepository.authorized(room, actor, "invite", null),
                unset("invite")).getMatchedCount() == 0) throw ApiException.forbidden("cannot revoke invite");
    }

    private ApiException expired() { return ApiException.notFound("invite unavailable"); }

    private Bson valid(String room, String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw expired();
        return and(eq("_id", room), exists("garden",false), exists("club",false), eq("invite.digest", digest(token)), gt("invite.expires", new Date()));
    }

    public Preview open(String actor, String room, String token, boolean join) {
        Document group = db.getCollection(GROUPS).find(valid(room, token)).first();
        if (group == null) throw expired();
        String inviter = group.get("invite", Document.class).getString("by");
        String owner = group.getString("owner_id");
        if (!groups.isMember(group, inviter) || !GroupRepository.rights(group, inviter).contains("invite")
                || users.messageRelationship(actor, inviter).filter(pair -> !pair.blocked()).isEmpty()
                || !owner.equals(inviter) && users.messageRelationship(actor, owner).filter(pair -> !pair.blocked()).isEmpty()) {
            throw expired();
        }
        boolean channel = Boolean.TRUE.equals(group.getBoolean("is_channel"));
        boolean member = groups.isMember(group, actor);
        if (join && !member) {
            Bson available = and(valid(room, token), GroupRepository.authorized(room, inviter, "invite", null),
                    eq("owner_id", owner), ne("members", actor));
            Bson change = addToSet("members", actor);
            if (!channel && group.get("writers") != null) change = combine(change, addToSet("writers", actor));
            if (db.getCollection(GROUPS).updateOne(available, change).getModifiedCount() != 1) throw expired();
            events.notifyRoom(room, true, null);
            member = true;
        }
        return new Preview(group.getString("name"), channel, member);
    }
}
