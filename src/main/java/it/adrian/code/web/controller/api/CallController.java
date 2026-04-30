package it.adrian.code.web.controller.api;

import it.adrian.code.service.CallService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * REST surface for the call lifecycle. The actual WebRTC media is brokered
 * by the {@code /ws/signaling} WebSocket; this controller only manages the
 * persistent call state.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class CallController {

    private final CallService calls;

    /***
     *
     * @param caller authenticated user (the caller)
     * @param calleeId callee user id (query param)
     * @return {@code {call_id}} on success, error otherwise.
     */
    @PostMapping("/initiateCall")
    public ResponseEntity<Map<String, Object>> initiate(@AuthUser AuthenticatedUser caller,
                                                        @RequestParam("callee_id") String calleeId) {
        Map<String, Object> response = new LinkedHashMap<>();
        calls.initiate(caller.userId(), calleeId).ifPresentOrElse(
                callId -> response.put("call_id", callId),
                () -> response.put("error", "cannot initiate call (busy, blocked or not friends)")
        );
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (must be the callee)
     * @param callId unique call id (query param)
     * @param accept true to answer, false to reject (query param)
     * @return success/error status.
     */
    @GetMapping("/answerCall")
    public ResponseEntity<Map<String, Object>> answer(@AuthUser AuthenticatedUser caller,
                                                      @RequestParam("call_id") String callId,
                                                      @RequestParam("accept") boolean accept) {
        Map<String, Object> response = new LinkedHashMap<>();
        if (calls.answer(callId, caller.userId(), accept)) {
            response.put("success", accept ? "call answered" : "call rejected");
        } else {
            response.put("error", "cannot answer call (not pending or not the callee)");
        }
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (must be involved)
     * @param callId unique call id (query param)
     * @return success/error status.
     */
    @GetMapping("/endCall")
    public ResponseEntity<Map<String, Object>> end(@AuthUser AuthenticatedUser caller,
                                                   @RequestParam("call_id") String callId) {
        Map<String, Object> response = new LinkedHashMap<>();
        if (calls.end(callId, caller.userId())) {
            response.put("success", "call ended");
        } else {
            response.put("error", "cannot end call");
        }
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (must be involved)
     * @param callId unique call id (query param)
     * @return current call snapshot.
     * @throws ApiException 404 when call missing or caller not party to it.
     */
    @GetMapping("/getCallStatus")
    public ResponseEntity<Map<String, Object>> status(@AuthUser AuthenticatedUser caller,
                                                      @RequestParam("call_id") String callId) {
        return ResponseEntity.ok(calls.status(callId, caller.userId())
                .orElseThrow(() -> ApiException.notFound("call not found or not authorized")));
    }
}
