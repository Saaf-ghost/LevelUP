package com.boostup.repository;

import com.boostup.model.SprintBaseline;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SprintBaselineRepository extends JpaRepository<SprintBaseline, Long> {
    Optional<SprintBaseline> findBySprintId(Long sprintId);

    void deleteBySprintId(Long sprintId);
}
