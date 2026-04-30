package it.adrian.code.service;

import it.adrian.code.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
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

    /***
     *
     * @param userId caller's user id
     * @param friendId user to add as friend
     * @return true on insertion, false if already friends or caller missing.
     */
    public boolean addFriend(String userId, String friendId) {
        if (users.findById(userId).isEmpty()) return false;
        return users.addFriend(userId, friendId);
    }

    /***
     *
     * @param userId caller's user id
     * @param friendId user to remove from the friends list
     * @return always true (idempotent removal).
     */
    public boolean removeFriend(String userId, String friendId) {
        users.removeFriend(userId, friendId);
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
        users.addBlocked(userId, blockedId);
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
        List<Map<String, Object>> out = new ArrayList<>();
        for (String fid : users.getFriends(userId)) {
            userService.findById(fid).ifPresent(out::add);
        }
        return out;
    }

    /***
     *
     * @param userId caller's user id
     * @return public profile of every blocked user (a.k.a. enemy).
     */
    public List<Map<String, Object>> blockedOf(String userId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String bid : users.getBlocked(userId)) {
            userService.findById(bid).ifPresent(out::add);
        }
        return out;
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
