package it.adrian.code.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Group / broadcast channel orchestration. The owner controls membership and
 * the writer subset; in a channel only writers can post, in a regular group
 * any member can post unless explicitly muted (i.e. the writers list is set
 * but does not contain the user).
 */
@Service
@RequiredArgsConstructor
public class GroupService {

    private final GroupRepository groups;
    private final MessageRepository messages;
    private final UserRepository users;
    private final RestrictionService restrictions;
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
        return groups.create(ownerId, name, description, channel);
    }

    /***
     *
     * @param groupId target group id
     * @return summary view (id, name, description, owner_id, is_channel,
     *         members count, writers list).
     */
    public Map<String, Object> view(String groupId) {
        Document doc = groups.findById(groupId).orElseThrow(() -> ApiException.notFound("group not found"));
        return toView(doc);
    }

    /***
     *
     * @param userId caller user id
     * @return summary view of every group the caller belongs to.
     */
    public List<Map<String, Object>> myGroups(String userId) {
        return myGroups(userId, null);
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
     * @param callerId caller (must be owner)
     * @param groupId target group
     * @param userId user to add
     */
    public void addMember(String callerId, String groupId, String userId) {
        Document doc = requireOwner(callerId, groupId);
        if (users.findById(userId).isEmpty()) throw ApiException.badRequest("user not found");
        groups.addMember(doc, userId);
    }

    /***
     *
     * @param callerId caller (must be owner; cannot remove themselves)
     * @param groupId target group
     * @param userId user to remove
     */
    public void removeMember(String callerId, String groupId, String userId) {
        requireOwner(callerId, groupId);
        if (callerId.equals(userId)) throw ApiException.badRequest("owner cannot remove themselves");
        groups.removeMember(groupId, userId);
    }

    /***
     *
     * @param callerId caller (must be owner)
     * @param groupId target group
     * @param userId user whose write permission to set
     * @param allowed true to allow, false to mute
     */
    public void setWriter(String callerId, String groupId, String userId, boolean allowed) {
        requireOwner(callerId, groupId);
        if (!groups.setWriter(groupId, userId, allowed)) throw ApiException.badRequest("not a member");
    }

    /***
     *
     * @param fromId sender user id
     * @param groupId target group id
     * @param body message body (encrypted at rest by MessageRepository)
     * @return the new message id; empty when sender cannot write here.
     */
    public Optional<String> send(String fromId, String groupId, String body) {
        restrictions.assertAllowed(fromId, RestrictionService.RESTRICT_MESSAGE);
        Document doc = groups.findById(groupId).orElse(null);
        if (!groups.canWrite(doc, fromId)) return Optional.empty();
        String content = body == null ? "" : body.replace("%20", " ");
        return Optional.of(messages.insertGroupMessage(fromId, groupId, content, TimeUtil.nowFormatted()));
    }

    /***
     *
     * @param viewerId caller (must be a member)
     * @param groupId target group id
     * @return the conversation as JSON nodes (decrypted bodies).
     */
    public List<JsonNode> conversation(String viewerId, String groupId) {
        Document doc = groups.findById(groupId).orElseThrow(() -> ApiException.notFound("group not found"));
        if (!groups.isMember(doc, viewerId)) throw ApiException.unauthorized("not a member");
        List<JsonNode> out = new ArrayList<>();
        // Untyped legacy rows cannot be attributed if a user shares this group's ID.
        boolean includeLegacy = users.findById(groupId).isEmpty();
        for (Document d : messages.groupConversation(groupId, includeLegacy)) {
            try { out.add(mapper.readTree(d.toJson())); } catch (Exception ignored) {}
        }
        return out;
    }

    private Document requireOwner(String callerId, String groupId) {
        Document doc = groups.findById(groupId).orElseThrow(() -> ApiException.notFound("group not found"));
        if (!callerId.equals(doc.getString("owner_id"))) {
            throw ApiException.unauthorized("only the owner can perform this action");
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
