package com.dsgp.audit;

import com.dsgp.audit.dto.AuditLogResponse;
import com.dsgp.audit.entity.AuditLog;
import com.dsgp.audit.repository.AuditLogRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class AuditLogNullOfficerIntegrationTest {

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void persistsAuditLogWithNullOfficerIdAndMapsSafely() {
        AuditLog saved = auditLogRepository.save(AuditLog.builder()
                .officer(null)
                .role("BENEFICIARY")
                .action("STAGE_DOCUMENT_UPLOADED")
                .entityType("BENEFICIARY_DOCUMENT")
                .entityId(123L)
                .description("Stage 2 document uploaded: STAGE_2_INVOICE")
                .build());

        entityManager.flush();
        entityManager.clear();

        AuditLog reloaded = auditLogRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getOfficer()).isNull();
        assertThat(reloaded.getRole()).isEqualTo("BENEFICIARY");
        assertThat(reloaded.getAction()).isEqualTo("STAGE_DOCUMENT_UPLOADED");

        AuditLogResponse response = AuditLogResponse.fromEntity(reloaded);
        assertThat(response.getOfficerId()).isNull();
        assertThat(response.getOfficerUsername()).isNull();
        assertThat(response.getOfficerName()).isNull();
        assertThat(response.getRole()).isEqualTo("BENEFICIARY");
    }
}
