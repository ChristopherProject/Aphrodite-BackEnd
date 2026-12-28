package it.adrian.code.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Group / broadcast channel orchestration. The owner controls membership and
 * the writer subset; in a channel only writers can post, in a regular group
 * any member can post unless explicitly muted (i.e. the writers list is set
 * but does not contain the user).
 */
@Service
@RequiredArgsConstructor
public class GroupService {

    private static final int PAGE_SIZE = 50;
    private final GroupRepository groups;
    private final MessageRepository messages;
    private final UserRepository users;
    private final RestrictionService restrictions;
    private final RealtimeNotifier notifier;
    private final ObjectMapper mapper = new ObjectMapper();

    /***
     *
     * @param ownerId creator user id (becomes member + writer + owner)
     * @param name display name
     * @param description optional description
     * @param channel true for broadcast channel, false for chat group
     * @return the new group id.
     */
    public String create(String ownerId, String name, String description, boolean channel) {
        if (name == null || name.isBlank()) throw ApiException.badRequest("name is required");
        if (name.length() > 100 || description != null && description.length() > 1000) {
            throw ApiException.badRequest("name or description too long");
        }
        String id = groups.create(ownerId, name.strip(), description, channel);
        notifier.notifyRoom(id, true, null);
        return id;
    }

    /***
     *
     * @param groupId target group id
     * @return summary view (id, name, description, owner_id, is_channel,
     *         members count, writers list).
     */
    public Map<String, Object> view(String viewerId, String groupId) {
        return toView(requireMember(viewerId, groupId));
    }

    public record Member(String userId, String username, boolean owner, boolean writer, List<String> rights) {}
    public record Page(List<Document> items, boolean hasMore, boolean canWrite, int memberCount,
                       Map<String, String> authors) {}

    private Map<String, String> names(Set<String> userIds) {
        Map<String, String> names = new LinkedHashMap<>();
        for (Document user : users.findAuthorProfiles(userIds)) {
            names.put(user.getString("_id"), user.getString("username"));
        }
        return names;
    }

    /** Resolve usernames once, only when a member opens the participants panel. */
    public List<Member> members(String viewerId, String groupId) {
        Document doc = requireMember(viewerId, groupId);
        Set<String> ids = new LinkedHashSet<>(doc.getList("members", String.class));
        Map<String, String> names = names(ids);
        List<String> writers = doc.getList("writers", String.class);
        Set<String> allowed = writers == null
                ? (Boolean.TRUE.equals(doc.getBoolean("is_channel")) ? Set.of() : ids)
                : new LinkedHashSet<>(writers);
        return ids.stream().map(id -> new Member(id, names.get(id),
                id.equals(doc.getString("owner_id")), allowed.contains(id), GroupRepository.rights(doc, id))).toList();
    }

    public Page page(String viewerId, String groupId, String before, String beforeId, boolean revisionsOnly) {
        return page(viewerId, groupId, before, beforeId, revisionsOnly, null);
    }

    public Page page(String viewerId, String groupId, String before, String beforeId, boolean revisionsOnly,
                     String focusId) {
        if (focusId != null && (focusId.isBlank() || before != null || revisionsOnly)) {
            throw ApiException.badRequest("invalid message anchor");
        }
        if ((before == null) != (beforeId == null)
                || before != null && (before.isBlank() || beforeId.isBlank())) {
            throw ApiException.badRequest("before and beforeId must be supplied together and non-empty");
        }
        GroupRepository.Access access = groups.access(groupId, viewerId)
                .orElseThrow(() -> ApiException.forbidden("not a member"));
        // The user and group id namespaces overlap for some legacy records.
        boolean includeLegacy = !users.existsById(groupId);
        List<Document> result = messages.groupPage(groupId, includeLegacy, before, beforeId,
                PAGE_SIZE + 1, revisionsOnly, focusId);
        List<Document> rows = new ArrayList<>(result.subList(0, Math.min(PAGE_SIZE, result.size())));
        Collections.reverse(rows);
        Set<String> authors = new LinkedHashSet<>();
        if (!revisionsOnly) {
            for (Document row : rows) authors.add(row.getString("from"));
        }
        return new Page(rows, result.size() > PAGE_SIZE, access.canWrite(),
                access.memberCount(), authors.isEmpty() ? Map.of() : names(authors));
    }

    /***
     *
     * @param userId caller user id
     * @return summary view of every group the caller belongs to.
     */
    public List<Map<String, Object>> myGroups(String userId) {
        return myGroups(userId, null);
    }

    public List<Document> directory(String viewerId, boolean channel) {
        return groups.directory(viewerId, channel);
    }

    /***
     *
     * @param userId caller user id
     * @param channelOnly true to return only broadcast channels, false for
     *                    only groups, null for everything
     * @return summary view of the matching groups the caller belongs to.
     */
    public List<Map<String, Object>> myGroups(String userId, Boolean channelOnly) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : groups.findByMember(userId)) {
            boolean isChannel = Boolean.TRUE.equals(d.getBoolean("is_channel"));
            if (channelOnly != null && channelOnly != isChannel) continue;
            out.add(toView(d));
        }
        return out;
    }

    /***
     *
     * @param callerId owner or administrator with invitation permission
     * @param groupId target group
     * @param userId user to add
     */
    public void addMember(String callerId, String groupId, String userId) {
        Document doc = requireRight(callerId, groupId, "invite", null);
        String owner = doc.getString("owner_id");
        if (users.messageRelationship(callerId, userId).filter(pair -> !pair.blocked()
                && it.adrian.code.util.PrivacyRules.allows(users.getPrivacy(userId), "invites", callerId, pair.mutual())).isEmpty()
                || !callerId.equals(owner) && users.messageRelationship(owner, userId).filter(pair -> !pair.blocked()).isEmpty()) {
            throw ApiException.badRequest("user unavailable");
        }
        if (groups.addMember(doc, userId, callerId)) notifier.notifyRoom(groupId, true, null);
        else requireRight(callerId, groupId, "invite", null);
    }

    /***
     *
     * @param callerId owner or administrator with member removal permission
     * @param groupId target group
     * @param userId user to remove
     */
    public void removeMember(String callerId, String groupId, String userId) {
        requireRight(callerId, groupId, "members", userId);
        if (callerId.equals(userId)) throw ApiException.badRequest("owner cannot remove themselves");
        if (groups.removeMember(groupId, userId, callerId)) notifier.notifyRoom(groupId, true, userId);
        else requireRight(callerId, groupId, "members", userId);
    }

    public void leave(String callerId, String groupId) {
        leave(callerId, groupId, null);
    }

    /** An explicit handover must succeed as a whole; never fall back to a normal exit. */
    public void leave(String callerId, String groupId, String successor) {
        if (successor != null) {
            if (!groups.transferAndLeave(groupId, callerId, successor)) {
                requireOwner(callerId, groupId);
                throw ApiException.badRequest("choose another member as successor");
            }
        } else if (!groups.removeMember(groupId, callerId)) {
            requireMember(callerId, groupId);
            throw ApiException.badRequest("owner must choose a successor");
        }
        notifier.notifyRoom(groupId, true, callerId);
    }

    /***
     *
     * @param callerId owner or administrator with posting management permission
     * @param groupId target group
     * @param userId user whose write permission to set
     * @param allowed true to allow, false to mute
     */
    public void setWriter(String callerId, String groupId, String userId, boolean allowed) {
        requireRight(callerId, groupId, "writers", userId);
        if (callerId.equals(userId) && !allowed) throw ApiException.badRequest("cannot mute the owner");
        if (!groups.setWriter(groupId, userId, allowed, callerId)) {
            requireRight(callerId, groupId, "writers", userId);
            throw ApiException.badRequest("not a member");
        }
        notifier.notifyRoom(groupId, true, null);
    }

    /***
     *
     * @param fromId sender user id
     * @param groupId target group id
     * @param body encrypted group envelope or channel body
     * @return the new message id; empty when sender cannot write here.
     */
    public Optional<String> send(String fromId, String groupId, String body) {
        restrictions.assertAllowed(fromId, RestrictionService.RESTRICT_MESSAGE);
        if (groups.access(groupId, fromId).filter(GroupRepository.Access::canWrite).isEmpty()) return Optional.empty();
        boolean encrypted = ChatEnvelopeService.encrypted(body);
        String content = encrypted ? body : body == null ? "" : body.replace("%20", " ");
        int limit = encrypted ? ChatEnvelopeService.MAX_LENGTH : ChatService.MAX_MESSAGE_LENGTH;
        if (content.isBlank() || content.length() > limit) {
            throw ApiException.badRequest("invalid message length");
        }
        String id = messages.insertGroupMessage(fromId, groupId, content, TimeUtil.nowFormatted());
        notifier.notifyRoom(groupId, false, null);
        return Optional.of(id);
    }

    /***
     *
     * @param viewerId caller (must be a member)
     * @param groupId target group id
     * @return group envelopes and readable legacy or channel entries.
     */
    public List<JsonNode> conversation(String viewerId, String groupId) {
        requireMember(viewerId, groupId);
        List<JsonNode> out = new ArrayList<>();
        // Untyped legacy rows cannot be attributed if a user shares this group's ID.
        boolean includeLegacy = users.findById(groupId).isEmpty();
        for (Document d : messages.groupConversation(groupId, includeLegacy)) {
            d.remove("ballots");
            d.remove("room_choices");
            Document file = d.get("room_file", Document.class);
            if (file != null) file.remove("id");
            try { out.add(mapper.readTree(d.toJson())); } catch (Exception ignored) {}
        }
        return out;
    }

    private Document requireRight(String actor, String id, String right, String target) {
        Document room = requireMember(actor, id);
        if (actor.equals(room.getString("owner_id"))) return room;
        if (!GroupRepository.rights(room, actor).contains(right)
                || target != null && !GroupRepository.rights(room, target).isEmpty()) {
            throw ApiException.forbidden("missing room permissions");
        }
        return room;
    }

    private Document requireMember(String viewerId, String groupId) {
        Document doc = groups.findById(groupId).orElseThrow(() -> ApiException.notFound("group not found"));
        if (!groups.isMember(doc, viewerId)) throw ApiException.forbidden("not a member");
        return doc;
    }

    private Document requireOwner(String callerId, String groupId) {
        Document doc = requireMember(callerId, groupId);
        if (!callerId.equals(doc.getString("owner_id"))) {
            throw ApiException.forbidden("only the owner can perform this action");
        }
        return doc;
    }

    private Map<String, Object> toView(Document d) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("group_id", d.getString("_id"));
        view.put("name", d.getString("name"));
        view.put("description", d.getString("description"));
        view.put("owner_id", d.getString("owner_id"));
        view.put("is_channel", Boolean.TRUE.equals(d.getBoolean("is_channel")));
        List<String> members = d.getList("members", String.class);
        List<String> writers = d.getList("writers", String.class);
        view.put("members", members == null ? List.of() : members);
        view.put("writers", writers == null ? List.of() : writers);
        view.put("member_count", members == null ? 0 : members.size());
        return view;
    }
}
