package com.zodiakk.careerservice.career.repository;

import com.zodiakk.careerservice.career.entity.RequiredSkill;

import org.springframework.data.jpa.repository.*;
import org.springframework.stereotype.Repository;

import java.util.*;

@Repository
public interface RequiredSkillRepository extends JpaRepository<RequiredSkill, UUID>, JpaSpecificationExecutor<RequiredSkill> {

    List<RequiredSkill> findAllByRequirementId(UUID requirementId);

    List<RequiredSkill> findAllByRequirementIdIn(Collection<UUID> requirementIds);

    void deleteAllByRequirementId(UUID requirementId);

}
