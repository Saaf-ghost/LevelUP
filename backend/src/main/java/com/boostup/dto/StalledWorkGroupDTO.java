package com.boostup.dto;

import java.util.List;

public record StalledWorkGroupDTO(
        Long assigneeId,
        String assigneeName,
        Integer taskCount,
        Integer stalledCount,
        List<StalledWorkDTO> tasks
) {
}
