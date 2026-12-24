package com.boostup.service;

import com.boostup.dto.NotificationEventDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class NotificationListener {

    private static final Logger logger = LoggerFactory.getLogger(NotificationListener.class);

    private final NotificationService notificationService;

    public NotificationListener(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @RabbitListener(queues = "${app.rabbitmq.notifications.queue:boostup.notifications.queue}")
    public void onNotificationEvent(NotificationEventDTO event) {
        try {
            notificationService.persist(event);
        } catch (Exception ex) {
            // Do not requeue a bad event forever. Log it and continue with the next one.
            logger.error("Failed to store notification event: {}", event, ex);
        }
    }
}
