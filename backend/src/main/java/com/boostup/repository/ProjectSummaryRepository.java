package com.boostup.repository;

import com.boostup.model.ProjectSummary;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ProjectSummaryRepository extends JpaRepository<ProjectSummary, Long> {

    Optional<ProjectSummary> findByJobId(String jobId);

    Optional<ProjectSummary> findByJobIdAndProjectId(String jobId, Long projectId);

    List<ProjectSummary> findByProjectIdAndStatusInOrderByCreatedAtDescIdDesc(
            Long projectId,
            Collection<ProjectSummary.SummaryStatus> statuses
    );

    Optional<ProjectSummary> findFirstByProjectIdAndStatusOrderByCreatedAtDescIdDesc(
            Long projectId,
            ProjectSummary.SummaryStatus status
    );

    /** Serializes worker callbacks so a retried delivery cannot overwrite a finished summary. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select summary from ProjectSummary summary where summary.jobId = :jobId")
    Optional<ProjectSummary> findWithLockByJobId(@Param("jobId") String jobId);
}
