package com.boostup.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** Last evaluated alarm level and last notified level for one sprint. */
@Entity
@Table(name = "sprint_alarm_states")
@Data
@EqualsAndHashCode(callSuper = false)
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class SprintAlarmState extends BaseAudit {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "sprint_id", nullable = false, unique = true)
    private Long sprintId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "risk_level", nullable = false)
    private String riskLevel = "NONE";

    @Column(name = "score")
    private Integer score;

    @Column(name = "reason", columnDefinition = "TEXT")
    private String reason;

    @Column(name = "last_notified_level")
    private String lastNotifiedLevel;

    @Column(name = "last_notified_at")
    private LocalDateTime lastNotifiedAt;

    @Column(name = "evaluated_at")
    private LocalDateTime evaluatedAt;
}
