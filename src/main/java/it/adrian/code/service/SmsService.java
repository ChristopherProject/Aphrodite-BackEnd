package it.adrian.code.service;

import com.twilio.Twilio;
import com.twilio.rest.api.v2010.account.Message;
import com.twilio.type.PhoneNumber;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.web.exception.ApiException;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * SMS gateway used to deliver OTPs as an alternative to email. Two backends:
 * {@code noop} (default — only logs, useful in dev) and {@code twilio} (live).
 * Switch via {@code aphrodite.sms.provider} env var.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SmsService {

    private final AphroditeProperties props;

    public boolean available() {
        var settings = props.getSms();
        return "twilio".equalsIgnoreCase(settings.getProvider()) &&
                !settings.getAccountSid().isBlank() && !settings.getAuthToken().isBlank() &&
                !settings.getFromNumber().isBlank();
    }

    @PostConstruct
    void init() {
        if ("twilio".equalsIgnoreCase(props.getSms().getProvider())) {
            String sid = props.getSms().getAccountSid();
            String token = props.getSms().getAuthToken();
            if (sid == null || sid.isBlank() || token == null || token.isBlank()) {
                log.warn("aphrodite.sms.provider=twilio but credentials are empty; SMS will fail");
                return;
            }
            Twilio.init(sid, token);
            log.info("Twilio SMS provider initialised (from={})", props.getSms().getFromNumber());
        }
    }

    /***
     *
     * @param toPhone destination phone number in E.164 format (e.g. {@code +393519508016})
     * @param body short message body (≤160 chars to fit in a single segment)
     * @throws ApiException 500 when the upstream gateway fails to accept the message
     */
    public void send(String toPhone, String body) {
        if (toPhone == null || toPhone.isBlank()) {
            throw ApiException.badRequest("missing phone number for SMS");
        }
        String provider = props.getSms().getProvider();
        if ("noop".equalsIgnoreCase(provider) || provider == null) {
            log.warn("SMS disabled. No message sent.");
            return;
        }
        if ("twilio".equalsIgnoreCase(provider)) {
            try {
                Message.creator(new PhoneNumber(toPhone),
                        new PhoneNumber(props.getSms().getFromNumber()), body).create();
            } catch (Exception e) {
                log.error("SMS delivery failed");
                throw ApiException.internal("Cannot send SMS, please try the email channel.");
            }
            return;
        }
        throw ApiException.internal("Unknown SMS provider: " + provider);
    }
}
