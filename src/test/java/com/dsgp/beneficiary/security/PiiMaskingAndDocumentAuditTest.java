package com.dsgp.beneficiary.security;

import com.dsgp.audit.service.AuditLogService;
import com.dsgp.authentication.security.AuditIdentityService;
import com.dsgp.authentication.security.OwnershipAuthorizationService;
import com.dsgp.beneficiary.controller.BeneficiaryController;
import com.dsgp.beneficiary.dto.BeneficiarySummaryResponse;
import com.dsgp.beneficiary.dto.DocumentResponse;
import com.dsgp.beneficiary.entity.DocumentType;
import com.dsgp.beneficiary.service.BeneficiaryService;
import com.dsgp.beneficiary.util.PiiMaskingUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PiiMaskingAndDocumentAuditTest {

    @Mock private BeneficiaryService beneficiaryService;
    @Mock private OwnershipAuthorizationService ownershipAuthorizationService;
    @Mock private AuditIdentityService auditIdentityService;
    @Mock private AuditLogService auditLogService;

    @Test
    void maskAadhaarMasksDigitsAndIsIdempotent() {
        assertThat(PiiMaskingUtil.maskAadhaar("123456789012")).isEqualTo("XXXX-XXXX-9012");
        assertThat(PiiMaskingUtil.maskAadhaar("1234 5678 9012")).isEqualTo("XXXX-XXXX-9012");
        assertThat(PiiMaskingUtil.maskAadhaar("XXXX-XXXX-9012")).isEqualTo("XXXX-XXXX-9012");
        assertThat(PiiMaskingUtil.maskAadhaar("12")).isEqualTo("XXXX-XXXX-XXXX");
        assertThat(PiiMaskingUtil.maskAadhaar(null)).isNull();
        assertThat(PiiMaskingUtil.maskAadhaar("   ")).isEqualTo("   ");
    }

    @Test
    void maskGovIdShowsOnlyLastFourAndIsIdempotent() {
        assertThat(PiiMaskingUtil.maskGovId("ABCDE1234F")).isEqualTo("XXXX234F");
        assertThat(PiiMaskingUtil.maskGovId("XXXX234F")).isEqualTo("XXXX234F");
        assertThat(PiiMaskingUtil.maskGovId("AB12")).isEqualTo("XXXX");
        assertThat(PiiMaskingUtil.maskGovId(null)).isNull();
        assertThat(PiiMaskingUtil.maskGovId("")).isEqualTo("");
    }

    @Test
    void summaryResponseBuilderAutomaticallyMasksAadhaar() {
        BeneficiarySummaryResponse summary = BeneficiarySummaryResponse.builder()
                .id(1L)
                .aadhaarNumber("987654321098")
                .build();
        assertThat(summary.getAadhaarNumber()).isEqualTo("XXXX-XXXX-1098");
    }

    @Test
    void getDocumentByIdLogsDocumentViewedForOfficerWithoutFilenameOrPii() {
        BeneficiaryController controller = new BeneficiaryController(
                beneficiaryService, ownershipAuthorizationService, auditIdentityService
        );
        ReflectionTestUtils.setField(controller, "auditLogService", auditLogService);

        DocumentResponse doc = DocumentResponse.builder()
                .id(77L)
                .documentType(DocumentType.IDENTITY_PROOF)
                .originalFileName("secret-aadhaar-scan.pdf")
                .build();

        when(beneficiaryService.getDocumentById(1, 77L)).thenReturn(doc);
        when(auditIdentityService.resolveOfficerId(null)).thenReturn(42L);

        ResponseEntity<DocumentResponse> response = controller.getDocumentById(1, 77L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(auditLogService).createAuditLog(
                42L,
                "DOCUMENT_VIEWED",
                "BENEFICIARY_DOCUMENT",
                77L,
                "Document type: IDENTITY_PROOF"
        );
    }

    @Test
    void downloadDocumentLogsBeneficiarySelfDownloadAndSurvivesAuditFailure() throws Exception {
        BeneficiaryController controller = new BeneficiaryController(
                beneficiaryService, ownershipAuthorizationService, auditIdentityService
        );
        ReflectionTestUtils.setField(controller, "auditLogService", auditLogService);

        byte[] content = "dummy-pdf-bytes".getBytes();
        DocumentResponse meta = DocumentResponse.builder()
                .id(88L)
                .documentType(DocumentType.STAGE_2_INVOICE)
                .mimeType("application/pdf")
                .originalFileName("private-invoice.pdf")
                .build();

        when(beneficiaryService.getDocumentById(1, 88L)).thenReturn(meta);
        when(beneficiaryService.downloadDocument(1, 88L)).thenReturn(content);
        when(auditIdentityService.resolveOfficerId(null)).thenReturn(null);
        doThrow(new RuntimeException("Simulated audit outage"))
                .when(auditLogService).createBeneficiaryAuditLog(any(), any(), any(), any());

        ResponseEntity<byte[]> response = controller.downloadDocument(1, 88L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(content);
        verify(auditLogService).createBeneficiaryAuditLog(
                "DOCUMENT_DOWNLOADED",
                "BENEFICIARY_DOCUMENT",
                88L,
                "Document type: STAGE_2_INVOICE"
        );
    }
}
