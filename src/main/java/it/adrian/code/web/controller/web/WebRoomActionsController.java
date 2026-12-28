package it.adrian.code.web.controller.web;

import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.RoomContentService;
import it.adrian.code.service.RoomInvitationService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/web/groups/{room}")
@RequiredArgsConstructor
public class WebRoomActionsController {
    private static final Map<String, Boolean> OK = Map.of("ok", true);
    private final RoomContentService content;
    private final RoomInvitationService invites;
    private final ChatEnvelopeService envelopes;

    @PostMapping("/permissions/{user}")
    public Map<String, Boolean> grant(@AuthUser AuthenticatedUser caller, @PathVariable String room,
                                     @PathVariable String user, @RequestBody List<String> rights) {
        invites.permissions(caller.userId(), room, user, rights);
        return OK;
    }

    @PostMapping("/invite")
    public RoomInvitationService.Invite create(@AuthUser AuthenticatedUser caller, @PathVariable String room,
                                               @RequestHeader("Origin") String origin) {
        return invites.create(caller.userId(), room, origin);
    }

    @DeleteMapping("/invite")
    public Map<String, Boolean> revoke(@AuthUser AuthenticatedUser caller, @PathVariable String room) {
        invites.revoke(caller.userId(), room);
        return OK;
    }

    @PostMapping("/invite/open")
    public RoomInvitationService.Preview join(@AuthUser AuthenticatedUser caller, @PathVariable String room,
                                               @RequestParam String token, @RequestParam boolean join) {
        return invites.open(caller.userId(), room, token, join);
    }

    @PostMapping("/messages/{id}/edit")
    public Map<String, Boolean> edit(@AuthUser AuthenticatedUser caller, @PathVariable String room,
                                     @PathVariable String id, @RequestParam String message,
                                     @RequestParam(required = false) List<String> mentions) {
        envelopes.requireGroup(caller.userId(), room, message);
        content.edit(caller.userId(), room, id, message, mentions);
        return OK;
    }

    @PostMapping("/messages/{id}/pin")
    public Map<String, Boolean> pin(@AuthUser AuthenticatedUser caller, @PathVariable String room,
                                    @PathVariable String id, @RequestParam boolean enabled) {
        content.pin(caller.userId(), room, id, enabled);
        return OK;
    }

    @PostMapping("/messages/{id}/react")
    public Map<String, Boolean> react(@AuthUser AuthenticatedUser caller, @PathVariable String room,
                                      @PathVariable String id, @RequestParam String emoji) {
        content.react(caller.userId(), room, id, emoji);
        return OK;
    }

    public record Poll(String question, List<String> options) {}

    @PostMapping("/polls")
    public Map<String, Object> poll(@AuthUser AuthenticatedUser caller, @PathVariable String room,
                                    @RequestBody Poll poll) {
        envelopes.requireGroup(caller.userId(), room, poll.question());
        return Map.of("ok", true, "message_id", content.poll(caller.userId(), room, poll.question(), poll.options()));
    }

    @PostMapping("/messages/{id}/vote")
    public Map<String, Boolean> vote(@AuthUser AuthenticatedUser caller, @PathVariable String room,
                                     @PathVariable String id, @RequestParam int choice) {
        content.vote(caller.userId(), room, id, choice);
        return OK;
    }

    @PostMapping("/attachment")
    public Map<String, Object> upload(@AuthUser AuthenticatedUser caller, @PathVariable String room,
                                      @RequestParam("file") MultipartFile file,
                                      @RequestParam(required = false) String message) throws IOException {
        String actor = caller.userId();
        if (envelopes.channel(room)) {
            return Map.of("ok", true, "message_id", content.upload(actor, room, file));
        }
        Runnable verifyRecipients = () -> envelopes.requireGroup(actor, room, message);
        verifyRecipients.run();
        return Map.of("ok", true, "message_id", content.uploadEncrypted(actor, room, file, message, verifyRecipients));
    }

    @GetMapping("/attachment/{id}")
    public ResponseEntity<Resource> download(@AuthUser AuthenticatedUser caller,
                                                       @PathVariable String room, @PathVariable String id) {
        var file = content.download(caller.userId(), room, id);
        var type = MediaType.parseMediaType(file.type());
        var disposition = MediaType.APPLICATION_OCTET_STREAM.equals(type)
                ? ContentDisposition.attachment() : ContentDisposition.inline();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .body(file.resource());
    }
}
