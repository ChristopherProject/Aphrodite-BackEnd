package it.adrian.code.web.controller.web;

import it.adrian.code.signaling.RoomVideoService;
import it.adrian.code.signaling.RedisCallRelay;
import it.adrian.code.signaling.LiveKitGateway;
import it.adrian.code.web.exception.ApiException;
import java.util.Optional;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/web/room-video/{group}")
public class WebRoomVideoController {
    private final RoomVideoService video;
    private final LiveKitGateway liveKit;
    private final Optional<RedisCallRelay> routes;
    private final it.adrian.code.repository.RefreshTokenRepository sessions;

    @GetMapping
    public Map<String, Integer> status(@AuthUser AuthenticatedUser caller, @PathVariable String group) {
        return Map.of("count", video.count(group, caller.userId()), "capacity", liveKit.capacity());
    }

    @PostMapping("/join")
    public Map<String, Object> join(@AuthUser AuthenticatedUser caller, @PathVariable String group) {
        return liveKit.join(group, caller.userId());
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@AuthUser AuthenticatedUser caller, @PathVariable String group, @RequestParam String session) {
        if (liveKit.enabled()) throw ApiException.badRequest("use SFU signaling");
        var stream = video.listen(group, caller.userId(), session,
                () -> sessions.active(caller.userId(), caller.sessionId()));
        routes.ifPresent(bus -> bus.resume(group, session));
        return stream;
    }

    @PostMapping("/pulse")
    public List<RoomVideoService.Participant> pulse(@AuthUser AuthenticatedUser caller, @PathVariable String group,
                                                    @RequestParam String session) {
        return video.pulse(group, caller.userId(), session);
    }

    @PostMapping("/signal")
    public Map<String, Boolean> signal(@AuthUser AuthenticatedUser caller, @PathVariable String group,
                                      @RequestBody RoomVideoService.Description frame) {
        if (liveKit.enabled()) throw ApiException.badRequest("use SFU signaling");
        return Map.of("delivered", video.signal(group, caller.userId(), frame));
    }

    @PostMapping("/leave")
    public Map<String, Boolean> leave(@AuthUser AuthenticatedUser caller, @PathVariable String group,
                                      @RequestParam String session) {
        video.leave(group, caller.userId(), session);
        return Map.of("ok", true);
    }
}
