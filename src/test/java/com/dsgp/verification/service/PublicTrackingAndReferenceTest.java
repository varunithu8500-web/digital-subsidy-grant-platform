package com.dsgp.verification.service;

import com.dsgp.application.dto.ApplicationRequest;
import com.dsgp.application.dto.ApplicationResponse;
import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.application.service.ApplicationServiceImpl;
import com.dsgp.application.util.TrackingReferenceGenerator;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.entity.Scheme;
import com.dsgp.beneficiary.repository.BeneficiaryDocumentRepository;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.beneficiary.repository.SchemeApplicationRepository;
import com.dsgp.beneficiary.repository.SchemeRepository;
import com.dsgp.authentication.repository.OfficerRepository;
import com.dsgp.disbursement.service.DisbursementPlanService;
import com.dsgp.eligibility.dto.EligibilityCheckRequest;
import com.dsgp.eligibility.dto.EligibilityResultResponse;
import com.dsgp.eligibility.entity.EligibilityResult;
import com.dsgp.eligibility.entity.EligibilityStatus;
import com.dsgp.eligibility.repository.EligibilityResultRepository;
import com.dsgp.eligibility.service.EligibilityService;
import com.dsgp.verification.dto.PublicTrackingResponse;
import com.dsgp.verification.entity.VerificationAction;
import com.dsgp.verification.entity.VerificationRecord;
import com.dsgp.verification.entity.VerificationStage;
import com.dsgp.verification.repository.VerificationCriterionRepository;
import com.dsgp.verification.repository.VerificationRecordRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("Stage 1D-4D-2 Tracking Reference & Public Status Service Tests")
class PublicTrackingAndReferenceTest {

    @Mock private SchemeApplicationRepository applicationRepository;
    @Mock private OfficerRepository officerRepository;
    @Mock private EligibilityResultRepository eligibilityResultRepository;
    @Mock private EligibilityService eligibilityService;
    @Mock private VerificationRecordRepository verificationRecordRepository;
    @Mock private VerificationCriterionRepository verificationCriterionRepository;
    @Mock private BeneficiaryDocumentRepository documentRepository;
    @Mock private DisbursementPlanService disbursementPlanService;

    @Mock private BeneficiaryRepository beneficiaryRepository;
    @Mock private SchemeRepository schemeRepository;
    @Mock private VerificationService verificationService;

    @Test
    @DisplayName("TrackingReferenceGenerator creates unique, valid, >=128-bit references without ambiguous chars")
    void generator_producesUniqueUnambiguousReferences() {
        double entropyBits = TrackingReferenceGenerator.RANDOM_CHAR_COUNT
                * (Math.log(TrackingReferenceGenerator.ALPHABET.length()) / Math.log(2));
        assertThat(entropyBits).isGreaterThanOrEqualTo(128.0);

        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String ref = TrackingReferenceGenerator.generate();
            assertThat(TrackingReferenceGenerator.isValid(ref)).isTrue();
            assertThat(ref).doesNotContain("0", "1", "I", "L", "O");
            seen.add(ref);
        }
        assertThat(seen).hasSize(1000);
    }

    @Test
    @DisplayName("CORRECTION_REQUIRED returns safe static message and never leaks internal officer remarks")
    void publicStatus_correctionRequiredUsesSafeMessage() {
        VerificationServiceImpl service = new VerificationServiceImpl(
                applicationRepository,
                officerRepository,
                eligibilityResultRepository,
                verificationRecordRepository,
                verificationCriterionRepository,
                documentRepository,
                disbursementPlanService
        );

        String ref = TrackingReferenceGenerator.generate();
        LocalDateTime submittedAt = LocalDateTime.of(2026, 5, 1, 10, 0);
        LocalDateTime updatedAt = LocalDateTime.of(2026, 5, 2, 15, 45);

        Scheme scheme = new Scheme();
        scheme.setId(5L);
        scheme.setSchemeName("PM-KISAN");
        Beneficiary beneficiary = Beneficiary.builder().id(99).fullName("Sensitive Name").build();
        SchemeApplication app = SchemeApplication.builder()
                .id(42L)
                .trackingReference(ref)
                .beneficiary(beneficiary)
                .scheme(scheme)
                .applicationStatus("CORRECTION_REQUIRED")
                .requestedAmount(new BigDecimal("6000.00"))
                .applicationDate(submittedAt)
                .build();

        VerificationRecord record = VerificationRecord.builder()
                .stage(VerificationStage.FIELD)
                .actionTaken(VerificationAction.REQUEST_CORRECTION)
                .performedBy("secret_field_officer")
                .remarks("Internal note: applicant phone 9876543210 mismatched Aadhaar 123456789012")
                .performedAt(updatedAt)
                .build();

        given(applicationRepository.findByTrackingReference(ref)).willReturn(Optional.of(app));
        given(verificationRecordRepository.findBySchemeApplicationIdOrderByPerformedAtAsc(42L))
                .willReturn(List.of(record));

        Optional<PublicTrackingResponse> result = service.getPublicTrackingStatus(ref);

        assertThat(result).isPresent();
        PublicTrackingResponse dto = result.get();
        assertThat(dto.getTrackingReference()).isEqualTo(ref);
        assertThat(dto.getSchemeName()).isEqualTo("PM-KISAN");
        assertThat(dto.getApplicationStatus()).isEqualTo("CORRECTION_REQUIRED");
        assertThat(dto.getCurrentStage()).isEqualTo("CORRECTION_REQUIRED");
        assertThat(dto.isCorrectionRequired()).isTrue();
        assertThat(dto.getStatusMessage()).doesNotContain("secret_field_officer", "9876543210", "123456789012");
        assertThat(dto.getSubmittedAt()).isEqualTo(submittedAt);
        assertThat(dto.getLastUpdatedAt()).isEqualTo(updatedAt);
    }

    @Test
    @DisplayName("Unknown or blank reference returns Optional.empty()")
    void publicStatus_unknownOrBlankReturnsEmpty() {
        VerificationServiceImpl service = new VerificationServiceImpl(
                applicationRepository,
                officerRepository,
                eligibilityResultRepository,
                verificationRecordRepository,
                verificationCriterionRepository,
                documentRepository,
                disbursementPlanService
        );

        String ref = TrackingReferenceGenerator.generate();
        given(applicationRepository.findByTrackingReference(ref)).willReturn(Optional.empty());

        assertThat(service.getPublicTrackingStatus(ref)).isEmpty();
        assertThat(service.getPublicTrackingStatus("   ")).isEmpty();
        assertThat(service.getPublicTrackingStatus(null)).isEmpty();
    }

    @Test
    @DisplayName("New application receives a unique tracking reference and retries on collision")
    void submitApplication_assignsUniqueTrackingReferenceAndRetriesOnCollision() {
        ApplicationServiceImpl appService = new ApplicationServiceImpl(
                beneficiaryRepository,
                schemeRepository,
                eligibilityResultRepository,
                eligibilityService,
                applicationRepository,
                verificationService
        );

        Beneficiary beneficiary = Beneficiary.builder().id(10).fullName("Test User").build();
        Scheme scheme = new Scheme();
        scheme.setId(2L);
        scheme.setSchemeName("PM-KISAN");
        scheme.setGrantAmount(new BigDecimal("6000.00"));
        EligibilityResultResponse eligibility = EligibilityResultResponse.builder()
                .beneficiaryId(10)
                .schemeId(2L)
                .eligibilityStatus(EligibilityStatus.ELIGIBLE)
                .eligible(true)
                .totalScore(75)
                .build();

        ApplicationRequest request = new ApplicationRequest();
        request.setBeneficiaryId(10);
        request.setSchemeId(2L);
        request.setRequestedAmount(new BigDecimal("5000.00"));

        given(beneficiaryRepository.findById(10)).willReturn(Optional.of(beneficiary));
        given(schemeRepository.findById(2L)).willReturn(Optional.of(scheme));
        given(eligibilityService.checkEligibility(any(EligibilityCheckRequest.class))).willReturn(eligibility);
        given(applicationRepository.findByBeneficiaryIdAndSchemeId(10, 2L)).willReturn(Optional.empty());
        // Simulate one collision, then a unique candidate
        given(applicationRepository.existsByTrackingReference(anyString())).willReturn(true, false);
        given(applicationRepository.save(any(SchemeApplication.class))).willAnswer(inv -> {
            SchemeApplication saved = inv.getArgument(0);
            saved.setId(55L);
            return saved;
        });

        ApplicationResponse response = appService.submitApplication(request);

        ArgumentCaptor<SchemeApplication> captor = ArgumentCaptor.forClass(SchemeApplication.class);
        verify(applicationRepository).save(captor.capture());
        verify(applicationRepository, atLeast(2)).existsByTrackingReference(anyString());

        String assignedRef = captor.getValue().getTrackingReference();
        assertThat(TrackingReferenceGenerator.isValid(assignedRef)).isTrue();
        assertThat(response.getTrackingReference()).isEqualTo(assignedRef);
    }
}
