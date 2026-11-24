package com.scamintervention.platform.features.auth.schema;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {

    Optional<UserEntity> findByPhoneE164(String phoneE164);

    boolean existsByPhoneE164(String phoneE164);
}
