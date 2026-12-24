package com.boostup.dto;

import com.boostup.model.Notification;

import java.time.LocalDateTime;

public record NotificationDTO(
        Long id,
        String type,
        Long projectId,
        Long taskId,
        String title,
        String message,
        boolean read,
        LocalDateTime createdAt
) {
    public static NotificationDTO from(Notification notification) {
        return new NotificationDTO(
                notification.getId(),
                notification.getType() == null ? null : notification.getType().name(),
                notification.getProjectId(),
                notification.getTaskId(),
                notification.getTitle(),
                notification.getMessage(),
                notification.isRead(),
                notification.getCreatedAt()
        );
    }
}
