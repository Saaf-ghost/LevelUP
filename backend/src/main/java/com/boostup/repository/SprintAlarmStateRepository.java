package com.boostup.repository;

import com.boostup.model.SprintAlarmState;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SprintAlarmStateRepository extends JpaRepository<SprintAlarmState, Long> {
    Optional<SprintAlarmState> findBySprintId(Long sprintId);

    void deleteBySprintId(Long sprintId);
}
