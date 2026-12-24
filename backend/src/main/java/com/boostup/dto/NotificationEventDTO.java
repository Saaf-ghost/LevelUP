package com.boostup.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Message sent over RabbitMQ. Plain fields only so the JSON stays simple across services. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NotificationEventDTO {
    private Long recipientId;
    private String type;
    private Long projectId;
    private Long taskId;
    private String title;
    private String message;
}
