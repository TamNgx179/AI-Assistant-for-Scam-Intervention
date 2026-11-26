package com.scamintervention.platform.features.featureflag.schema;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FeatureFlagChangeRepository extends JpaRepository<FeatureFlagChangeEntity, UUID> {

    List<FeatureFlagChangeEntity> findAllByOrderByChangedAtDesc(Limit limit);

    Optional<FeatureFlagChangeEntity> findFirstByKeyOrderByChangedAtDesc(String key);
}
