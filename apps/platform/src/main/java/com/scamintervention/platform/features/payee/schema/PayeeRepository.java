package com.scamintervention.platform.features.payee.schema;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PayeeRepository extends JpaRepository<PayeeEntity, UUID> {

    List<PayeeEntity> findByOwnerIdOrderByCreatedAtDesc(UUID ownerId);

    long countByOwnerId(UUID ownerId);

    boolean existsByOwnerIdAndRecipientId(UUID ownerId, UUID recipientId);

    /** Deletes only if the row belongs to {@code ownerId}; 0 for someone else's or a missing id. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PayeeEntity p where p.id = :id and p.ownerId = :ownerId")
    int deleteOwned(@Param("id") UUID id, @Param("ownerId") UUID ownerId);
}
