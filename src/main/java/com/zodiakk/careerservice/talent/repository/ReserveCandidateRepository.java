package com.zodiakk.careerservice.talent.repository;

import com.zodiakk.careerservice.common.enums.*;
import com.zodiakk.careerservice.talent.entity.ReserveCandidate;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.*;

@Repository
public interface ReserveCandidateRepository extends JpaRepository<ReserveCandidate, UUID>, JpaSpecificationExecutor<ReserveCandidate> {

    List<ReserveCandidate> findAllByReserveId(UUID reserveId);

    @Query("""
            SELECT c.reserveId, COUNT(c)
            FROM ReserveCandidate c
            WHERE c.reserveId IN :reserveIds
            GROUP BY c.reserveId
            """)
    List<Object[]> countGroupedByReserveId(@Param("reserveIds") Collection<UUID> reserveIds);

    boolean existsByReserveIdAndEmployeeIdAndStatusIn(
            UUID reserveId,
            UUID employeeId,
            Collection<ReserveCandidateStatus> statuses
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ReserveCandidate c WHERE c.id = :candidateId")
    Optional<ReserveCandidate> findByIdForUpdate(@Param("candidateId") UUID candidateId);

}
