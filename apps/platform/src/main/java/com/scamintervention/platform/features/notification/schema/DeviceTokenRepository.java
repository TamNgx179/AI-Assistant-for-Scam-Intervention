package com.scamintervention.platform.features.notification.schema;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceTokenRepository extends JpaRepository<DeviceTokenEntity, UUID> {

    Optional<DeviceTokenEntity> findByToken(String token);

    /** Oldest first, so the caller can drop the head when a user is over the limit. */
    List<DeviceTokenEntity> findByUserIdOrderByLastSeenAtAscIdAsc(UUID userId);

    /** Deletes only if the token belongs to {@code userId}. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DeviceTokenEntity d where d.token = :token and d.userId = :userId")
    int deleteOwned(@Param("token") String token, @Param("userId") UUID userId);

    /**
     * Deletes a token FCM reported as dead, unless it was registered again after the send started
     * (then it belongs to a fresh registration and must stay).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DeviceTokenEntity d where d.token = :token and d.lastSeenAt <= :seenAtOrBefore")
    int deleteDead(@Param("token") String token, @Param("seenAtOrBefore") java.time.Instant seenAtOrBefore);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DeviceTokenEntity d where d.userId = :userId")
    int deleteAllOwnedBy(@Param("userId") UUID userId);
}
