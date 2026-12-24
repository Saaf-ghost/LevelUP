package com.boostup.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/** Structured in-depth summary written by the AI worker. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SummaryContentDTO {
    private String headline;
    private String overallStatus;
    private String overview;
    private String healthAssessment;
    private String progressAssessment;
    private List<String> risks = new ArrayList<>();
    private List<String> recommendations = new ArrayList<>();
}
