package com.scamintervention.platform.features.auth.schema;

import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserEntity u where u.id = :id")
    Optional<UserEntity> lockById(@Param("id") UUID id);

    /** {@code email} must already be normalised (see EmailAddresses). */
    Optional<UserEntity> findByEmail(String email);

    boolean existsByEmail(String email);

    Optional<UserEntity> findByGoogleSub(String googleSub);

    /** {@code username} must already be normalised (see Usernames). */
    Optional<UserEntity> findByUsername(String username);

    boolean existsByUsername(String username);

    Optional<UserEntity> findByAccountNumber(String accountNumber);

    boolean existsByAccountNumber(String accountNumber);

    /**
     * Wallet users whose username contains {@code q} (plain substring: no LIKE wildcards), exact
     * match first, then names starting with {@code q}, then alphabetical. At most 10.
     */
    @Query(value = """
            select * from app_user
            where role = 'USER' and username is not null and id <> :me and strpos(username, :q) > 0
            order by (username = :q) desc, (strpos(username, :q) = 1) desc, username
            limit 10""", nativeQuery = true)
    List<UserEntity> searchByUsername(@Param("q") String q, @Param("me") UUID me);

    /** Wallet users whose account number starts with {@code digits}. At most 10. */
    @Query(value = """
            select * from app_user
            where role = 'USER' and id <> :me and starts_with(account_number, :digits)
            order by account_number
            limit 10""", nativeQuery = true)
    List<UserEntity> searchByAccountPrefix(@Param("digits") String digits, @Param("me") UUID me);
}
