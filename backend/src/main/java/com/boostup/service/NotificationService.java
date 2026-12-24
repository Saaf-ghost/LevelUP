package com.boostup.service;

import com.boostup.dto.NotificationDTO;
import com.boostup.dto.NotificationEventDTO;
import com.boostup.dto.NotificationListDTO;
import com.boostup.model.Notification;
import com.boostup.model.Projet;
import com.boostup.model.User;
import com.boostup.repository.NotificationRepository;
import com.boostup.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class NotificationService {

    private static final Logger logger = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final RabbitTemplate rabbitTemplate;
    private final AuthorizationService authorizationService;

    @Value("${app.rabbitmq.notifications.exchange:boostup.notifications.exchange}")
    private String exchange;

    @Value("${app.rabbitmq.notifications.routing-key:notification.event}")
    private String routingKey;

    public NotificationService(
            NotificationRepository notificationRepository,
            UserRepository userRepository,
            RabbitTemplate rabbitTemplate,
            AuthorizationService authorizationService
    ) {
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.authorizationService = authorizationService;
    }

    /** Sends one notification to one user. The actor never gets a notification for their own action. */
    public void send(Long recipientId, User actor, Notification.NotificationType type, Long projectId, Long taskId,
                     String title, String message) {
        if (recipientId == null) {
            return;
        }
        if (actor != null && actor.getId() == recipientId) {
            return;
        }
        publish(new NotificationEventDTO(recipientId, type.name(), projectId, taskId, title, message));
    }

    /** Sends the same notification to the project owner and every member, except the actor. */
    public void sendToProjectMembers(Projet project, User actor, Notification.NotificationType type, Long taskId,
                                     String title, String message) {
        if (project == null) {
            return;
        }
        Set<Long> recipientIds = new LinkedHashSet<>();
        if (project.getOwner() != null) {
            recipientIds.add(project.getOwner().getId());
        }
        if (project.getMembers() != null) {
            project.getMembers().forEach(member -> recipientIds.add(member.getId()));
        }
        for (Long recipientId : recipientIds) {
            send(recipientId, actor, type, project.getId(), taskId, title, message);
        }
    }

    private void publish(NotificationEventDTO event) {
        try {
            rabbitTemplate.convertAndSend(exchange, routingKey, event);
            logger.info("Published {} notification event for user {}", event.getType(), event.getRecipientId());
        } catch (Exception ex) {
            // Keep the notification when the broker is down instead of losing it.
            logger.warn("Notification broker unavailable ({}). Storing notification directly.", ex.getMessage());
            persist(event);
        }
    }

    /** Stores an event that arrived from RabbitMQ. */
    @Transactional
    public Notification persist(NotificationEventDTO event) {
        if (event == null || event.getRecipientId() == null || event.getType() == null) {
            logger.warn("Skipping incomplete notification event");
            return null;
        }
        User recipient = userRepository.findById(event.getRecipientId()).orElse(null);
        if (recipient == null) {
            logger.warn("Skipping notification for missing user {}", event.getRecipientId());
            return null;
        }
        Notification.NotificationType type;
        try {
            type = Notification.NotificationType.valueOf(event.getType());
        } catch (IllegalArgumentException ex) {
            logger.warn("Skipping notification with unknown type {}", event.getType());
            return null;
        }

        Notification notification = new Notification();
        notification.setRecipient(recipient);
        notification.setType(type);
        notification.setProjectId(event.getProjectId());
        notification.setTaskId(event.getTaskId());
        notification.setTitle(event.getTitle() == null ? "Notification" : event.getTitle());
        notification.setMessage(event.getMessage() == null ? "" : event.getMessage());
        notification.setRead(false);
        return notificationRepository.save(notification);
    }

    @Transactional(readOnly = true)
    public NotificationListDTO getForCurrentUser() {
        User user = authorizationService.currentUser();
        List<NotificationDTO> items = notificationRepository
                .findByRecipientIdOrderByCreatedAtDescIdDesc(user.getId(), PageRequest.of(0, 50))
                .stream()
                .map(NotificationDTO::from)
                .toList();
        long unreadCount = notificationRepository.countByRecipientIdAndReadFalse(user.getId());
        return new NotificationListDTO(items, unreadCount);
    }

    @Transactional
    public NotificationDTO markRead(Long id) {
        User user = authorizationService.currentUser();
        Notification notification = notificationRepository.findById(id)
                .filter(item -> item.getRecipient() != null && item.getRecipient().getId() == user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found"));
        if (!notification.isRead()) {
            notification.setRead(true);
            notification = notificationRepository.save(notification);
        }
        return NotificationDTO.from(notification);
    }

    @Transactional
    public int markAllRead() {
        User user = authorizationService.currentUser();
        return notificationRepository.markAllRead(user.getId());
    }
}
