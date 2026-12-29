package com.boostup.dto;

public record AssigneeSuggestionDTO(
        Long userId,
        String fullName,
        String email,
        Integer score,
        Integer capacityPoints,
        Integer openPoints,
        Integer remainingCapacity,
        Integer matchingTasks,
        String reason
) {
}
