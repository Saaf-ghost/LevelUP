package com.boostup.service;

import com.boostup.dto.PasswordChangeRequest;
import com.boostup.dto.ProfileUpdateRequest;
import com.boostup.dto.UserDTO;
import com.boostup.model.User;
import com.boostup.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Self-service account settings. Every method acts only on the signed-in user;
 * ids, roles and emails from the client are never trusted.
 */
@Service
public class UserProfileService {

    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_LENGTH = 128;
    private static final int MIN_CAPACITY = 1;
    private static final int MAX_CAPACITY = 200;

    private final UserRepository userRepository;
    private final AuthorizationService authorizationService;
    private final PasswordEncoder passwordEncoder;

    public UserProfileService(
            UserRepository userRepository,
            AuthorizationService authorizationService,
            PasswordEncoder passwordEncoder
    ) {
        this.userRepository = userRepository;
        this.authorizationService = authorizationService;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public UserDTO getProfile() {
        return UserDTO.from(authorizationService.currentUser());
    }

    @Transactional
    public UserDTO updateProfile(ProfileUpdateRequest request) {
        User user = authorizationService.currentUser();
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Profile details are required");
        }

        String fullName = request.fullName() == null ? "" : request.fullName().trim().replaceAll("\\s+", " ");
        if (fullName.length() < 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Full name must have at least 2 characters");
        }
        if (fullName.length() > 80) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Full name must have 80 characters or fewer");
        }

        Integer capacity = request.capacityPoints();
        if (capacity == null || capacity < MIN_CAPACITY || capacity > MAX_CAPACITY) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Capacity must be between " + MIN_CAPACITY + " and " + MAX_CAPACITY + " story points"
            );
        }

        user.setFullName(fullName);
        user.setCapacityPoints(capacity);
        return UserDTO.from(userRepository.save(user));
    }

    @Transactional
    public void changePassword(PasswordChangeRequest request) {
        User user = authorizationService.currentUser();
        if (request == null || request.currentPassword() == null || request.newPassword() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password and new password are required");
        }

        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is not correct");
        }

        String newPassword = request.newPassword();
        if (newPassword.length() < MIN_PASSWORD_LENGTH) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "New password must have at least " + MIN_PASSWORD_LENGTH + " characters"
            );
        }
        if (newPassword.length() > MAX_PASSWORD_LENGTH) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "New password must have " + MAX_PASSWORD_LENGTH + " characters or fewer"
            );
        }
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "New password must be different from the current password"
            );
        }

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);
    }
}
