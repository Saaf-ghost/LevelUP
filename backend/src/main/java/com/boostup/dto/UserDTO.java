package com.boostup.dto;

import com.boostup.model.User;

import java.time.LocalDateTime;

public record UserDTO(
        Long id,
        String email,
        String fullName,
        User.Role role,
        Integer capacityPoints,
        LocalDateTime createdAt
) {
    public static UserDTO from(User user) {
        return new UserDTO(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.getCapacityPoints(),
                user.getCreatedAt()
        );
    }
}
