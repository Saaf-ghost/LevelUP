package com.boostup.dto;

import java.util.List;

public record StalledWorkReportDTO(
        Integer thresholdHours,
        Integer activityThresholdHours,
        Integer totalFlagged,
        Integer totalStalled,
        List<StalledWorkGroupDTO> groups
) {
}
