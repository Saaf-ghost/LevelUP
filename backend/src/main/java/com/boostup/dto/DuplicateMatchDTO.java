package com.boostup.dto;

public record DuplicateMatchDTO(
        String itemType,
        Long itemId,
        String title,
        Long requirementId,
        Integer score
) {
}
