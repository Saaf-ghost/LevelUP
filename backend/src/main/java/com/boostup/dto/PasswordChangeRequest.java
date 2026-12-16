package com.boostup.dto;

public record PasswordChangeRequest(String currentPassword, String newPassword) {
}
