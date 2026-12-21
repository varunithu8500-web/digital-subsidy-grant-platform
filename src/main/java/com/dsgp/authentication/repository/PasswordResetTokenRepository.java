package com.dsgp.authentication.repository;

import com.dsgp.authentication.entity.PasswordResetToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    Optional<PasswordResetToken> findTopByBeneficiaryIdAndUsedFalseOrderByCreatedAtDesc(
            Integer beneficiaryId
    );

    Optional<PasswordResetToken> findTopByBeneficiaryIdOrderByCreatedAtDesc(
            Integer beneficiaryId
    );

    List<PasswordResetToken> findByBeneficiaryIdAndUsedFalse(Integer beneficiaryId);
}
