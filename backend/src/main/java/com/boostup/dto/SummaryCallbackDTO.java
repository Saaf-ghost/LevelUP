package com.boostup.dto;

import lombok.Data;

/** Callback body the AI worker posts when a summary job changes state. */
@Data
public class SummaryCallbackDTO {
    private String jobId;
    private Long projectId;
    private String status;
    private String errorMessage;
    private SummaryContentDTO result;
}
