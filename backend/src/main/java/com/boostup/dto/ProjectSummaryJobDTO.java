package com.boostup.dto;

import com.boostup.model.ProjectSummary;

import java.time.LocalDateTime;

public record ProjectSummaryJobDTO(
        String jobId,
        Long projectId,
        ProjectSummary.SummaryStatus status,
        String message,
        SummaryContentDTO result,
        LocalDateTime createdAt
) {
}
