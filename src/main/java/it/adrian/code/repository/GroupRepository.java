package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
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
@Repository
public class GroupRepository {

    private final MongoCollection<Document> groups;

    public GroupRepository(MongoDatabase database) {
        this.groups = database.getCollection(CollectionNames.GROUPS);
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

    /***
     *
     * @param groupId group id
     * @param userId user to add as member (no-op if already present)
     * @return true if the membership list was modified.
     */
    public boolean addMember(String groupId, String userId) {
        Document doc = groups.find(Filters.eq("_id", groupId)).first();
        if (doc == null) return false;
        List<String> members = doc.getList("members", String.class);
        if (members == null) members = new ArrayList<>();
        if (members.contains(userId)) return false;
        members.add(userId);
        groups.updateOne(Filters.eq("_id", groupId), Updates.set("members", members));
        return true;
    }

    /***
     *
     * @param groupId group id
     * @param userId user to remove (also dropped from writers)
     */
    public void removeMember(String groupId, String userId) {
        groups.updateOne(Filters.eq("_id", groupId), Updates.pull("members", userId));
        groups.updateOne(Filters.eq("_id", groupId), Updates.pull("writers", userId));
    }

    /***
     *
     * @param groupId group id
     * @param userId user whose write permission to set
     * @param allowed true to grant write access, false to revoke
     */
    public void setWriter(String groupId, String userId, boolean allowed) {
        if (allowed) {
            groups.updateOne(Filters.eq("_id", groupId), Updates.addToSet("writers", userId));
        } else {
            groups.updateOne(Filters.eq("_id", groupId), Updates.pull("writers", userId));
        }
    }

    /***
     *
     * @param doc group document
     * @param userId user to test
     * @return true when the user is allowed to post in this group.
     */
    public boolean canWrite(Document doc, String userId) {
        if (doc == null) return false;
        boolean isChannel = Boolean.TRUE.equals(doc.getBoolean("is_channel"));
        List<String> writers = doc.getList("writers", String.class);
        if (isChannel) {
            return writers != null && writers.contains(userId);
        }
        List<String> members = doc.getList("members", String.class);
        boolean isMember = members != null && members.contains(userId);
        boolean explicitlyMuted = writers != null && !writers.isEmpty() && !writers.contains(userId);
        return isMember && !explicitlyMuted;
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
