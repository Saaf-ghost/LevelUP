package com.boostup.controller;

import com.boostup.dto.PasswordChangeRequest;
import com.boostup.dto.ProfileUpdateRequest;
import com.boostup.dto.UserDTO;
import com.boostup.service.UserProfileService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Account settings for the signed-in user.
 */
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserProfileService userProfileService;

    public UserController(UserProfileService userProfileService) {
        this.userProfileService = userProfileService;
    }

    @GetMapping("/me")
    public UserDTO getProfile() {
        return userProfileService.getProfile();
    }

    @PutMapping("/me")
    public UserDTO updateProfile(@RequestBody ProfileUpdateRequest request) {
        return userProfileService.updateProfile(request);
    }

    @PutMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@RequestBody PasswordChangeRequest request) {
        userProfileService.changePassword(request);
    }
}
