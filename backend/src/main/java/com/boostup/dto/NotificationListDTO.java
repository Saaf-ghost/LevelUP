package com.boostup.dto;

import java.util.List;

public record NotificationListDTO(List<NotificationDTO> notifications, long unreadCount) {
}
