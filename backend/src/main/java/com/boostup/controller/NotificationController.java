package com.boostup.controller;

import com.boostup.dto.NotificationDTO;
import com.boostup.dto.NotificationListDTO;
import com.boostup.service.NotificationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public NotificationListDTO getNotifications() {
        return notificationService.getForCurrentUser();
    }

    @PatchMapping("/{id}/read")
    public NotificationDTO markRead(@PathVariable Long id) {
        return notificationService.markRead(id);
    }

    @PostMapping("/read-all")
    public Map<String, Object> markAllRead() {
        return Map.of("updated", notificationService.markAllRead());
    }
}
