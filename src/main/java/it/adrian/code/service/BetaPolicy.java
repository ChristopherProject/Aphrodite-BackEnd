package it.adrian.code.service;

import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/** Only new accounts are gated. Never prevent sign-in, data export or deletion. */
@Service
public final class BetaPolicy {
    private static final Pattern CONTACT = Pattern.compile("[a-zA-Z0-9._+%-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,63}");
    private final String mode, version, operator, contact, basis, recipients, retention;
    private final boolean configured, open, managed;

    public BetaPolicy(Environment environment, GardenInvitations invites) {
        // Development and existing standalone clients without a beta profile keep their existing contract.
        String requested = environment.getProperty("APHRODITE_BETA_MODE",
                environment.matchesProfiles("prod") ? "paused" : "development").strip().toLowerCase(Locale.ROOT);
        managed = !requested.equals("development") || environment.matchesProfiles("prod");
        version = value(environment, "VERSION", 48);
        operator = value(environment, "OPERATOR", 500);
        String address = value(environment, "CONTACT", 254);
        contact = CONTACT.matcher(address).matches() ? address : "";
        basis = value(environment, "BASIS", 4000);
        recipients = value(environment, "RECIPIENTS", 4000);
        retention = value(environment, "RETENTION", 4000);
        configured = version.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,47}") && !operator.isBlank() && !contact.isBlank()
                && !basis.isBlank() && !recipients.isBlank() && !retention.isBlank();
        boolean expected = invites.active() ? requested.equals("pilot") : requested.equals("public");
        open = !managed || (configured && expected);
        mode = open ? requested : "paused";
    }

    private static String value(Environment environment, String name, int max) {
        String value = environment.getProperty("APHRODITE_BETA_" + name,"").strip();
        return value.length() > max || value.codePoints().anyMatch(Character::isISOControl) ? "" : value;
    }

    public record Notice(String mode, boolean open, boolean managed, String version,
                         String operator, String contact, String basis, String recipients, String retention) {}

    public Notice notice() {
        return new Notice(mode,open,managed,configured ? version : "",operator,contact,basis,recipients,retention);
    }

    public Document accept(String published, boolean adult, boolean agreed) {
        if (!open) throw ApiException.forbidden("registration paused");
        if (!managed) return null;
        if (!version.equals(published) || !adult || !agreed)
            throw ApiException.badRequest("confirm adult eligibility and current beta terms at /beta");
        return new Document("version",version).append("mode",mode).append("acceptedAt",new Date())
                .append("adultDeclared",true).append("termsAccepted",true);
    }

    public void verify(Document receipt) {
        if (!open) throw ApiException.forbidden("registration paused");
        if (!managed && receipt == null) return;
        if (!managed || receipt == null || !version.equals(receipt.get("version")) || !mode.equals(receipt.get("mode"))
                || !Boolean.TRUE.equals(receipt.get("adultDeclared")) || !Boolean.TRUE.equals(receipt.get("termsAccepted"))
                || !(receipt.get("acceptedAt") instanceof Date))
            throw ApiException.badRequest("registration terms changed, start again");
    }
}
