package it.adrian.code.repository;

import com.mongodb.MongoException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Updates;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.util.TimeUtil;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * MongoDB persistence for {@code groups} (chat groups + broadcast channels).
 * Each document stores the owner, the member list and the subset of members
 * allowed to post (writers). For channels the writer set is typically just
 * the owner; for plain groups it's the entire member list.
 */
@Slf4j
@Repository
public class GroupRepository {

    private final MongoCollection<Document> groups;

    public GroupRepository(MongoDatabase database) {
        this.groups = database.getCollection(CollectionNames.GROUPS);
        try {
            groups.createIndex(Indexes.ascending("members"));
        } catch (MongoException e) {
            log.warn("Could not ensure the group membership index", e);
        }
    }

    /***
     *
     * @param ownerId user id of the creator (auto-added to members + writers)
     * @param name group / channel display name
     * @param description optional description
     * @param channel true for broadcast channel (only writers post), false for
     *                a regular group (all members can post by default)
     * @return the generated group id.
     */
    public String create(String ownerId, String name, String description, boolean channel) {
        String id;
        do {
            id = IdGenerator.generateRandomId();
        } while (groups.find(Filters.eq("_id", id)).first() != null);
        List<String> members = new ArrayList<>();
        members.add(ownerId);
        List<String> writers = new ArrayList<>();
        writers.add(ownerId);
        Document doc = new Document()
                .append("_id", id)
                .append("name", name)
                .append("description", description == null ? "" : description)
                .append("owner_id", ownerId)
                .append("is_channel", channel)
                .append("members", members)
                .append("writers", writers)
                .append("created_at", TimeUtil.nowSeconds());
        groups.insertOne(doc);
        return id;
    }

    /***
     *
     * @param groupId unique group id
     * @return the raw group document.
     */
    public Optional<Document> findById(String groupId) {
        return Optional.ofNullable(groups.find(Filters.eq("_id", groupId)).first());
    }

    /***
     *
     * @param userId caller user id
     * @return all groups the user is a member of.
     */
    public List<Document> findByMember(String userId) {
        List<Document> out = new ArrayList<>();
        for (Document d : groups.find(Filters.in("members", userId))) out.add(d);
        return out;
    }

    public List<String> memberIds(String groupId) {
        Document row = groups.find(Filters.eq("_id", groupId)).projection(Projections.include("members")).first();
        return row == null ? List.of() : row.getList("members", String.class, List.of());
    }

    /** Compact directory for the initial page and membership reconciliation. */
    public List<Document> directory(String viewer, boolean channel) {
        Bson kind = channel ? Filters.eq("is_channel", true) : Filters.ne("is_channel", true);
        Document fields = new Document("_id", 0).append("group_id", "$_id")
                .append("name", 1).append("description", 1).append("owner_id", 1)
                .append("club_topic", "$club.topic")
                .append("meeting_start", "$garden.start")
                .append("meeting_end", "$garden.end").append("meeting_topic", "$garden.interest")
                .append("meeting_cancelled", "$garden.cancelled")
                .append("member_count", new Document("$size", "$members"));
        return groups.find(Filters.and(Filters.eq("members", viewer), kind))
                .projection(fields).into(new ArrayList<>());
    }

    public record Access(boolean canWrite, int memberCount) {}

    /** Do not transfer whole membership and writer arrays on every history refresh. */
    public Optional<Access> access(String groupId, String viewerId) {
        Bson member = Filters.and(Filters.eq("_id", groupId), Filters.eq("members", viewerId));
        Document permission = new Document("$in", List.of(new Document("$literal", viewerId), writerIds()));
        Document fields = new Document("canWrite", permission).append("memberCount", new Document("$size", "$members"));
        Document row = groups.find(member).projection(fields).first();
        return Optional.ofNullable(row).map(doc -> new Access(doc.getBoolean("canWrite"), doc.getInteger("memberCount")));
    }

    private Document writerIds() {
        Document defaults = new Document("$cond", List.of("$is_channel", List.of(), "$members"));
        return new Document("$ifNull", List.of("$writers", defaults));
    }

    /** Re-check ownership at write time, including for actions begun before a handover. */
    private Bson owned(String groupId, String owner) {
        return Filters.and(Filters.eq("_id", groupId), Filters.eq("owner_id", owner), Filters.eq("members", owner));
    }

    public static final List<String> RIGHTS = List.of("invite", "members", "writers", "pin");

    public static List<String> rights(Document room, String user) {
        if (user.equals(room.getString("owner_id"))) return RIGHTS;
        Document grants = room.get("grants", new Document());
        return RIGHTS.stream().filter(k -> grants.getList(k, String.class, List.of()).contains(user)).toList();
    }

    /** Re-check delegated rights at write time. Delegates cannot manage other admins. */
    public static Bson authorized(String id, String caller, String right, String target) {
        List<Bson> delegated = new ArrayList<>();
        delegated.add(Filters.eq("grants." + right, caller));
        if (target != null) {
            delegated.add(Filters.ne("owner_id", target));
            for (String key : RIGHTS) delegated.add(Filters.ne("grants." + key, target));
        }
        return Filters.and(Filters.eq("_id", id), Filters.eq("members", caller),
                Filters.or(Filters.eq("owner_id", caller), Filters.and(delegated)));
    }

    public void grant(String groupId, String caller, String user, List<String> rights) {
        if (rights == null || rights.size() > RIGHTS.size() || rights.stream().anyMatch(k -> k == null || !RIGHTS.contains(k)) || caller.equals(user)) {
            throw ApiException.badRequest("invalid administrator selection");
        }
        Document changes = new Document();
        for (String key : RIGHTS) {
            String path = "grants." + key;
            Document current = new Document("$ifNull", List.of("$" + path, List.of()));
            changes.append(path, new Document(rights.contains(key) ? "$setUnion" : "$setDifference",
                    List.of(current, new Document("$literal", List.of(user)))));
        }
        if (!rights.contains("invite")) {
            Document issued = new Document("$eq", List.of("$invite.by", new Document("$literal", user)));
            changes.append("invite", new Document("$cond", List.of(issued, "$$REMOVE", "$invite")));
        }
        Bson eligible = Filters.and(owned(groupId, caller), Filters.eq("members", user));
        if (groups.updateOne(eligible, List.of(new Document("$set", changes))).getMatchedCount() != 1) {
            throw ApiException.forbidden("only owner can delegate to current members");
        }
    }

    /** Both users must still belong to the room. No intermediate ownerless state is visible. */
    public boolean transferAndLeave(String groupId, String owner, String successor) {
        if (successor == null || successor.isBlank() || owner.equals(successor)) return false;
        Bson eligible = Filters.and(Filters.eq("_id", groupId), Filters.eq("owner_id", owner),
                Filters.all("members", owner, successor));
        Document members = new Document("$filter", new Document("input", "$members")
                .append("cond", new Document("$ne", List.of("$$this", "$owner_id"))));
        Document departing = new Document("$literal", List.of(owner));
        Document writers = new Document("$setDifference", List.of(writerIds(), departing));
        Document changes = new Document("owner_id", new Document("$literal", successor))
                .append("members", members)
                .append("writers", new Document("$setUnion", List.of(writers, new Document("$literal", List.of(successor)))));
        Document room = groups.find(eligible).projection(Projections.include("garden.start", "club.topic")).first();
        if (room == null) return false;
        if (room.containsKey("garden")) {
            changes.append("garden.transferred",true);
            for (var field : List.of("garden.remind","garden.attended","garden.solo")) {
                changes.append(field, new Document("$setDifference", List.of(
                        new Document("$ifNull",List.of("$"+field,List.of())),departing)));
            }
        }
        if (room.containsKey("club")) {
            changes.append("club.assignments", new Document("$filter", new Document("input", "$club.assignments")
                    .append("cond", new Document("$ne", List.of("$$this.member", "$owner_id")))));
        }
        changes.append("invite", "$$REMOVE");
        for (String key : RIGHTS) {
            String path = "grants." + key;
            Document current = new Document("$ifNull", List.of("$" + path, List.of()));
            changes.append(path, new Document("$setDifference", List.of(current, new Document("$literal", List.of(owner, successor)))));
        }
        return groups.updateOne(eligible, List.of(new Document("$set", changes))).getModifiedCount() == 1;
    }

    /***
     *
     * @param group group loaded for the ownership check
     * @param userId user to add as member (no-op if already present)
     * @return true if the membership list was modified.
     */
    public boolean addMember(Document group, String userId) {
        return addMember(group, userId, group.getString("owner_id"));
    }

    public boolean addMember(Document group, String userId, String caller) {
        Bson update = Updates.addToSet("members", userId);
        if (!Boolean.TRUE.equals(group.getBoolean("is_channel")) && group.get("writers") != null) {
            update = Updates.combine(update, Updates.addToSet("writers", userId));
        }
        // A duplicate invitation must never restore a muted member's write permission.
        String id = group.getString("_id");
        Bson target = caller == null ? Filters.eq("_id", id) : authorized(id, caller, "invite", null);
        return groups.updateOne(Filters.and(target, Filters.exists("garden",false),
                Filters.exists("club", false), Filters.ne("members", userId)), update).getModifiedCount() > 0;
    }

    /***
     *
     * @param groupId group id
     * @param userId user to remove (also dropped from writers)
     */
    public boolean removeMember(String groupId, String userId) {
        return removeMember(groupId, userId, userId);
    }

    public boolean removeMember(String groupId, String userId, String callerId) {
        Bson target = callerId.equals(userId) ? Filters.eq("_id", groupId) : authorized(groupId, callerId, "members", userId);
        Bson member = Filters.and(target, Filters.eq("members", userId), Filters.ne("owner_id", userId));
        List<Bson> changes = new ArrayList<>(List.of(Updates.pull("members", userId), Updates.pull("writers", userId)));
        for (String key : RIGHTS) changes.add(Updates.pull("grants." + key, userId));
        Document room = groups.find(member).projection(Projections.include("garden.start", "club.topic")).first();
        if (room == null) return false;
        if (room.containsKey("club")) {
            changes.add(Updates.pull("club.assignments", new Document("member", userId)));
            if (!callerId.equals(userId)) changes.add(Updates.addToSet("club.removed", userId));
        }
        if (room.containsKey("garden")) {
            changes.add(Updates.pull("garden.remind", userId));
            changes.add(Updates.pull("garden.attended", userId));
            changes.add(Updates.pull("garden.solo", userId));
            if (!callerId.equals(userId)) changes.add(Updates.addToSet("garden.removed",userId));
        }
        // Revocation also invalidates links that could immediately undo a removal.
        if (!callerId.equals(userId)) changes.add(Updates.unset("invite"));
        return groups.updateOne(member, Updates.combine(changes)).getModifiedCount() > 0;
    }

    /***
     *
     * @param groupId group id
     * @param userId user whose write permission to set
     * @param allowed true to grant write access, false to revoke
     * @param callerId owner who authorized this change
     * @return true when the target is still a member
     */
    public boolean setWriter(String groupId, String userId, boolean allowed, String callerId) {
        if (!allowed && callerId.equals(userId)) return false;
        Bson member = Filters.and(authorized(groupId, callerId, "writers", userId), Filters.eq("members", userId));
        // Legacy groups have no writers array. Materialize the correct default
        // and change just one member in the same write, preserving concurrent edits.
        Document change = new Document(allowed ? "$setUnion" : "$setDifference",
                List.of(writerIds(), new Document("$literal", List.of(userId))));
        return groups.updateOne(member, List.of(new Document("$set", new Document("writers", change))))
                .getMatchedCount() > 0;
    }

    /***
     *
     * @param doc group document
     * @param userId user to test
     * @return true when the user is allowed to post in this group.
     */
    public boolean canWrite(Document doc, String userId) {
        if (!isMember(doc, userId)) return false;
        List<String> writers = doc.getList("writers", String.class);
        // Legacy groups without a writers field allow all members. An explicit empty list mutes all.
        return writers == null ? !Boolean.TRUE.equals(doc.getBoolean("is_channel")) : writers.contains(userId);
    }

    /***
     *
     * @param doc group document
     * @param userId user to test
     * @return true when the user belongs to the members list.
     */
    public boolean isMember(Document doc, String userId) {
        if (doc == null) return false;
        List<String> members = doc.getList("members", String.class);
        return members != null && members.contains(userId);
    }
}
