package com.dsgp.beneficiary.service;

import com.dsgp.audit.service.AuditLogService;
import com.dsgp.authentication.service.EmailOtpService;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.entity.BeneficiaryDocument;
import com.dsgp.beneficiary.entity.DocumentType;
import com.dsgp.beneficiary.repository.BeneficiaryDocumentRepository;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.notification.event.StageDocumentSubmittedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BeneficiaryServiceImplStageDocTest {

    @TempDir
    Path tempDir;

    @Mock private BeneficiaryRepository beneficiaryRepository;
    @Mock private BeneficiaryDocumentRepository documentRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private EmailOtpService emailOtpService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private AuditLogService auditLogService;

    private BeneficiaryServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new BeneficiaryServiceImpl(
                beneficiaryRepository,
                documentRepository,
                passwordEncoder,
                emailOtpService
        );
        ReflectionTestUtils.setField(service, "uploadDir", tempDir.toString());
        ReflectionTestUtils.setField(service, "eventPublisher", eventPublisher);
        ReflectionTestUtils.setField(service, "auditLogService", auditLogService);
    }

    @Test
    void stage2UploadRecordsBeneficiaryAuditLogAndPublishesEvent() throws Exception {
        Beneficiary beneficiary = Beneficiary.builder().id(1).build();
        when(beneficiaryRepository.findById(1)).thenReturn(Optional.of(beneficiary));
        when(documentRepository.findByBeneficiaryIdAndApplicationIdAndStageNumberAndDocumentType(
                1L, 10L, 2, DocumentType.STAGE_2_INVOICE)).thenReturn(Optional.empty());
        when(documentRepository.save(any(BeneficiaryDocument.class))).thenAnswer(inv -> {
            BeneficiaryDocument d = inv.getArgument(0);
            d.setId(501L);
            return d;
        });

        MockMultipartFile file = new MockMultipartFile(
                "file", "invoice.pdf", "application/pdf", "%PDF-1.4 test".getBytes()
        );

        service.uploadDocument(1, 10L, 2, file, DocumentType.STAGE_2_INVOICE, "beneficiary");

        verify(auditLogService).createBeneficiaryAuditLog(
                eq("STAGE_DOCUMENT_UPLOADED"),
                eq("BENEFICIARY_DOCUMENT"),
                eq(501L),
                eq("Stage 2 document uploaded: STAGE_2_INVOICE")
        );

        ArgumentCaptor<StageDocumentSubmittedEvent> eventCaptor =
                ArgumentCaptor.forClass(StageDocumentSubmittedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().documentId()).isEqualTo(501L);
        assertThat(eventCaptor.getValue().applicationId()).isEqualTo(10L);
        assertThat(eventCaptor.getValue().stageNumber()).isEqualTo(2);
        assertThat(eventCaptor.getValue().documentType()).isEqualTo("STAGE_2_INVOICE");
    }

    @Test
    void initialDocumentWithoutStageNumberDoesNotPublishStageEventOrStageAudit() throws Exception {
        Beneficiary beneficiary = Beneficiary.builder().id(1).build();
        when(beneficiaryRepository.findById(1)).thenReturn(Optional.of(beneficiary));
        when(documentRepository.findByBeneficiaryIdAndDocumentType(1L, DocumentType.IDENTITY_PROOF))
                .thenReturn(Optional.empty());
        when(documentRepository.save(any(BeneficiaryDocument.class))).thenAnswer(inv -> {
            BeneficiaryDocument d = inv.getArgument(0);
            d.setId(502L);
            return d;
        });

        MockMultipartFile file = new MockMultipartFile(
                "file", "aadhaar.pdf", "application/pdf", "%PDF-1.4 test".getBytes()
        );

        service.uploadDocument(1, null, null, file, DocumentType.IDENTITY_PROOF, "beneficiary");

        verify(auditLogService, never()).createBeneficiaryAuditLog(any(), any(), any(), any());
        verify(eventPublisher, never()).publishEvent(any());
    }
}
