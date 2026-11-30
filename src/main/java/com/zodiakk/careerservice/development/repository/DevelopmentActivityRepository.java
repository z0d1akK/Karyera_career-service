package com.zodiakk.careerservice.development.repository;

import com.zodiakk.careerservice.development.entity.DevelopmentActivity;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.*;

@Repository
public interface DevelopmentActivityRepository extends JpaRepository<DevelopmentActivity, UUID>, JpaSpecificationExecutor<DevelopmentActivity> {

    List<DevelopmentActivity> findAllByPlanIdOrderByDueDateAsc(UUID planId);

    List<DevelopmentActivity> findAllByPlanIdInOrderByDueDateAsc(Collection<UUID> planIds);

    long countByPlanId(UUID planId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM DevelopmentActivity a WHERE a.id = :activityId")
    Optional<DevelopmentActivity> findByIdForUpdate(@Param("activityId") UUID activityId);

}
