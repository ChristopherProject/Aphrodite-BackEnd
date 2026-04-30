package it.adrian.code.service;

import it.adrian.code.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Mutates user profile fields (biography, photo). Photo upload is delegated to
 * {@link StorageService}; this service only persists the resulting URL.
 */
@Service
@RequiredArgsConstructor
public class ProfileService {

    private final UserRepository users;

    /***
     *
     * @param userId caller's user id
     * @param biography new biography text (URL-decoded)
     * @return true if the user exists and the biography was stored.
     */
    public boolean updateBiography(String userId, String biography) {
        if (users.findById(userId).isEmpty()) return false;
        users.updateBiography(userId, biography == null ? "" : biography.replace("%20", " "));
        return true;
    }

    /***
     *
     * @param userId caller's user id
     * @param mediaUrl public URL of the new profile picture (already uploaded)
     * @return true if the user exists and the URL was stored.
     */
    public boolean updateProfilePhoto(String userId, String mediaUrl) {
        if (users.findById(userId).isEmpty()) return false;
        users.updateProfilePhoto(userId, mediaUrl);
        return true;
    }
}
