package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.repository.GroupRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One invalidation per room change on the bus. Resolve recipients on each replica after the write. */
@Component
@Slf4j
public class RoomFanout {
    public record Change(String roomId, boolean roster, String removed) {
        ObjectNode frame() {
            return JsonNodeFactory.instance.objectNode().put("type", "room-changed")
                    .put("room_id", roomId).put("roster", roster);
        }
    }

    private final GroupRepository groups;
    private final SseSignalingHub hub;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), new ThreadPoolExecutor.DiscardOldestPolicy());

    public RoomFanout(GroupRepository groups, SseSignalingHub hub) {
        this.groups = groups;
        this.hub = hub;
        workers.allowCoreThreadTimeOut(true);
    }

    @EventListener
    public void dispatch(Change change) {
        // Neither the sender's HTTP thread nor the Redis subscriber should wait for a slow SSE connection.
        if (workers.isShutdown()) return;
        workers.execute(() -> {
            try {
                ObjectNode frame = change.frame();
                List<String> members = groups.memberIds(change.roomId());
                for (String id : members) {
                    if (hub.isOnline(id)) hub.pushToAll(id, frame);
                }
                // The departing account only needs to discard its previous view in open tabs.
                if (change.roster() && change.removed() != null && !members.contains(change.removed())) {
                    hub.pushToAll(change.removed(), frame);
                }
            } catch (RuntimeException unavailable) {
                log.warn("Room notification deferred to browser reconciliation");
            }
        });
    }

    @PreDestroy
    void close() {
        workers.shutdownNow();
    }
}
