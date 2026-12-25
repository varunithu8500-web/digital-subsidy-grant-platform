package com.dsgp.authentication.repository;

import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface OfficerRepository extends JpaRepository<Officer, Long> {

    Optional<Officer> findByUsername(String username);

    Optional<Officer> findByEmail(String email);

    boolean existsByUsername(String username);

    boolean existsByUsernameAndIdNot(String username, Long id);

    java.util.List<Officer> findByRoleAndActiveTrue(OfficerRole role);

    /**
     * Acquires a pessimistic write lock on the officer row during OTP send,
     * verify, and resend flows to prevent concurrent attempt-limit bypass.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Officer o WHERE o.id = :id")
    Optional<Officer> findByIdForUpdate(@Param("id") Long id);
}