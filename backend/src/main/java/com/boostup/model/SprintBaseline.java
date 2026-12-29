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

/** Frozen picture of the sprint scope at the moment the sprint starts. */
@Entity
@Table(name = "sprint_baselines")
@Data
@EqualsAndHashCode(callSuper = false)
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class SprintBaseline extends BaseAudit {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "sprint_id", nullable = false, unique = true)
    private Long sprintId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "planned_points", nullable = false)
    private Integer plannedPoints = 0;

    @Column(name = "scope_points", nullable = false)
    private Integer scopePoints = 0;

    @Column(name = "task_count", nullable = false)
    private Integer taskCount = 0;

    @Column(name = "requirement_count", nullable = false)
    private Integer requirementCount = 0;

    /** Comma-separated requirement ids that were in scope when the sprint started. */
    @Column(name = "requirement_ids", columnDefinition = "TEXT")
    private String requirementIds;

    @Column(name = "captured_at", nullable = false)
    private LocalDateTime capturedAt;
}
