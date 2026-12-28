package it.adrian.code.service;

import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * Friends / blocked-users (a.k.a. "enemies" in the UI) management. Storage
 * field stays {@code blocked} for backward compatibility; only the JSP labels
 * use the "enemies" wording.
 */
@Service
@RequiredArgsConstructor
public class SocialService {

    private final UserRepository users;
    private final UserService userService;
    private final RealtimeNotifier notifier;

    /***
     *
     * @param userId caller's user id
     * @param friendId user to add as friend
     * @return true on insertion, false if already friends or caller missing.
     */
    public boolean addFriend(String userId, String friendId) {
        if (userId.equals(friendId) || users.messageRelationship(userId, friendId)
                .filter(pair -> !pair.blocked()).isEmpty()) return false;
        if (!users.addFriend(userId, friendId)) return false;
        if (users.requestContact(userId, friendId)) notifier.notifyRequests(friendId, userId);
        else notifier.notifyRequests(userId, null);
        return true;
    }

    public record ContactRequest(String user_id, String username, String profile_pic) {}

    public int contactRequestCount(String recipient) {
        return users.contactRequestCount(recipient);
    }

    public List<ContactRequest> contactRequests(String recipient) {
        return users.contactRequests(recipient).stream().map(user -> new ContactRequest(
                user.getString("_id"), user.getString("username"), user.getString("profile_pic"))).toList();
    }

    public void dismissContact(String recipient, String requester) {
        if (users.dismissContact(recipient, requester)) notifier.notifyRequests(recipient, null);
    }

    /***
     *
     * @param userId caller's user id
     * @param friendId user to remove from the friends list
     * @return always true (idempotent removal).
     */
    public boolean removeFriend(String userId, String friendId) {
        if (users.removeFriend(userId, friendId)) notifier.notifyRequests(friendId, null);
        return true;
    }

    /***
     *
     * @param userId caller's user id
     * @param blockedId user to block; also dropped from the friends list
     * @return true on success, false if the caller does not exist.
     */
    public boolean block(String userId, String blockedId) {
        if (users.findById(userId).isEmpty()) return false;
        if (users.addBlocked(userId, blockedId)) notifier.notifyRequests(blockedId, null);
        notifier.notifyRequests(userId, null);
        return true;
    }

    /***
     *
     * @param userId caller's user id
     * @param blockedId user to unblock
     * @return always true (idempotent removal).
     */
    public boolean unblock(String userId, String blockedId) {
        users.removeBlocked(userId, blockedId);
        return true;
    }

    /***
     *
     * @param userId caller's user id
     * @return public profile of every friend.
     */
    public List<Map<String, Object>> friendsOf(String userId) {
        return userService.publicProfiles(userId, users.getFriends(userId));
    }

    /***
     *
     * @param userId caller's user id
     * @return public profile of every blocked user (a.k.a. enemy).
     */
    public List<Map<String, Object>> blockedOf(String userId) {
        return userService.publicProfiles(userId, users.getBlocked(userId));
    }

    /***
     *
     * @param fromId sender user id
     * @param toId recipient user id
     * @return true when {@code toId} has {@code fromId} on their blocked list.
     */
    public boolean isBlocked(String fromId, String toId) {
        return users.getBlocked(toId).contains(fromId);
    }

    /***
     *
     * @param userA first user id
     * @param userB second user id
     * @return true when either user has the other on their enemies list — used
     *         to enforce symmetric visibility (stories, calls, media).
     */
    public boolean eitherBlocked(String userA, String userB) {
        return isBlocked(userA, userB) || isBlocked(userB, userA);
    }

    /***
     *
     * @param userA first user id
     * @param userB second user id
     * @return true only when both users have each other on their friends lists.
     */
    public boolean areFriends(String userA, String userB) {
        return users.getFriends(userA).contains(userB)
                && users.getFriends(userB).contains(userA);
    }
}
