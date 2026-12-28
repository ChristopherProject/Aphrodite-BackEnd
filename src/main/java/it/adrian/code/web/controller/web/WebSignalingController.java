package it.adrian.code.web.controller.web;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.signaling.SignalingRelayService;
import it.adrian.code.repository.CallRepository;
import it.adrian.code.signaling.RedisCallRelay;
import java.util.Optional;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.signaling.SseSignalingHub;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Real-time signaling without WebSocket: SSE for server→client push, signed
 * HTTP POST for client→server relay. Security is unchanged (chain ratchet frame
 * auth, call gates, secret replay dedup).
 */
@Controller
@RequiredArgsConstructor
public class WebSignalingController {

    private final SseSignalingHub sseHub;
    private final RefreshTokenRepository sessions;
    private final SignalingRelayService relay;
    private final CallRepository calls;
    private final Optional<RedisCallRelay> routes;

    /***
     * @param caller cookie-authenticated user
     * @return long-lived SSE stream of signaling events
     */
    @GetMapping(value = "/web/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@AuthUser AuthenticatedUser caller,
                             @RequestParam(defaultValue = "false") boolean callsOnly,
                             @RequestParam(required = false) String resumeCall) {
        var stream = sseHub.connect(caller.userId(), callsOnly,
                () -> sessions.active(caller.userId(), caller.sessionId()));
        if (resumeCall != null && !resumeCall.isBlank() && resumeCall.length() <= 128 && routes.isPresent()) {
            String user = caller.userId();
            calls.findById(resumeCall).filter(row -> user.equals(row.getString("from")) || user.equals(row.getString("to")))
                    .filter(row -> CallRepository.STATUS_PENDING.equals(row.getString("status"))
                            || CallRepository.STATUS_ANSWERED.equals(row.getString("status")))
                    .ifPresent(row -> routes.get().resume(resumeCall, user));
        }
        return stream;
    }

    /***
     * @param caller authenticated sender
     * @param envelope signed signaling envelope ({@code _auth} when ratchet on)
     * @return {@code {ok, delivered, event?, error?}}
     */
    @PostMapping("/web/signaling/send")
    @ResponseBody
    public Map<String, Object> send(@AuthUser AuthenticatedUser caller,
                                    @RequestBody JsonNode envelope) {
        SignalingRelayService.RelayOutcome outcome = relay.relay(caller.userId(), envelope);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", outcome.ok());
        if (!outcome.ok()) {
            body.put("error", outcome.error());
            return body;
        }
        body.put("delivered", outcome.delivered());
        if (outcome.event() != null) {
            body.put("event", outcome.event());
        }
        return body;
    }
}
