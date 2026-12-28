package it.adrian.code.web.controller.web;

import it.adrian.code.service.CallService;
import it.adrian.code.service.WebPushService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Browser-facing call lifecycle endpoints. Bridges the JS WebRTC client to the
 * persistent call state. SSE and HTTP carry signaling messages. WebRTC
 * carries the microphone and optional video tracks.
 */
@Controller
@RequiredArgsConstructor
public class WebCallController {

    private final CallService calls;
    private final WebPushService push;

    @GetMapping("/web/call/history")
    @ResponseBody
    public CallService.HistoryPage history(@AuthUser AuthenticatedUser caller,
            @RequestParam(required = false) String before, @RequestParam(required = false) String beforeId,
            @RequestParam(defaultValue = "false") boolean missed) {
        return calls.history(caller.userId(), before, beforeId, missed);
    }

    /***
     *
     * @param caller authenticated user (the caller)
     * @param calleeId callee user id
     * @return {@code {ok, call_id, ring_seconds}} on success.
     */
    @PostMapping("/web/call/initiate/{calleeId}")
    @ResponseBody
    public Map<String, Object> initiate(@AuthUser AuthenticatedUser caller,
                                        @PathVariable String calleeId,
                                        @RequestParam(defaultValue = "audio") String mode) {
        Map<String, Object> r = new LinkedHashMap<>();
        calls.initiate(caller.userId(), calleeId, mode).ifPresentOrElse(
                id -> {
                    r.put("ok", true);
                    r.put("call_id", id);
                    r.put("ring_seconds", calls.ringSeconds());
                    r.put("relayOnly", calls.relayOnly(id, caller.userId()));
                    push.call(calleeId, caller.userId(), id);
                },
                () -> {
                    r.put("ok", false);
                    r.put("error", "cannot initiate (busy, blocked, not friends or restricted)");
                }
        );
        return r;
    }

    /***
     *
     * @param caller authenticated user (must be the callee)
     * @param callId unique call id
     * @param accept true to answer, false to reject
     * @return success flag.
     */
    @PostMapping("/web/call/{callId}/answer")
    @ResponseBody
    public Map<String, Object> answer(@AuthUser AuthenticatedUser caller,
                                      @PathVariable String callId,
                                      @RequestParam("accept") boolean accept) {
        Map<String, Object> r = new LinkedHashMap<>();
        boolean ok = calls.answer(callId, caller.userId(), accept);
        r.put("ok", ok);
        if (ok && accept) r.put("relayOnly", calls.relayOnly(callId, caller.userId()));
        return r;
    }

    /** Renew this participant's presence only while both parties are still connected. */
    @PostMapping("/web/call/{callId}/heartbeat")
    @ResponseBody
    public Map<String, Boolean> heartbeat(@AuthUser AuthenticatedUser caller, @PathVariable String callId) {
        return Map.of("ok", calls.heartbeat(callId, caller.userId()));
    }

    @PostMapping("/web/call/{callId}/end")
    @ResponseBody
    public Map<String, Object> end(@AuthUser AuthenticatedUser caller,
                                   @PathVariable String callId,
                                   @RequestParam(defaultValue = "false") boolean pendingOnly) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", calls.end(callId, caller.userId(), pendingOnly));
        return r;
    }

    /***
     *
     * @param caller authenticated user (must be involved)
     * @param callId unique call id
     * @return current call snapshot.
     */
    @GetMapping("/web/call/{callId}/status")
    @ResponseBody
    public Map<String, Object> status(@AuthUser AuthenticatedUser caller,
                                      @PathVariable String callId) {
        return calls.status(callId, caller.userId()).orElseGet(LinkedHashMap::new);
    }
}
