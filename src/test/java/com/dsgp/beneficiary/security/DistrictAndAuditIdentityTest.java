package com.dsgp.beneficiary.security;

import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.audit.service.AuditLogService;
import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.repository.OfficerRepository;
import com.dsgp.authentication.security.AuditIdentityService;
import com.dsgp.authentication.security.DsgpUserPrincipal;
import com.dsgp.authentication.security.OwnershipAuthorizationService;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.beneficiary.repository.SchemeApplicationRepository;
import com.dsgp.disbursement.controller.DisbursementController;
import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.disbursement.service.DisbursementPlanService;
import com.dsgp.disbursement.service.DisbursementStageService;
import com.dsgp.notification.repository.NotificationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
@DisplayName("Stage 1D-4C District Authorization & Trusted Audit Identity")
class DistrictAndAuditIdentityTest {

    @Mock private BeneficiaryRepository beneficiaryRepository;
    @Mock private SchemeApplicationRepository schemeApplicationRepository;
    @Mock private DisbursementPlanRepository disbursementPlanRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private OfficerRepository officerRepository;
    @Mock private DisbursementStageService disbursementStageService;
    @Mock private DisbursementPlanService disbursementPlanService;
    @Mock private AuditLogService auditLogService;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private OwnershipAuthorizationService ownershipService(boolean requireAuth) {
        return new OwnershipAuthorizationService(
                beneficiaryRepository,
                schemeApplicationRepository,
                disbursementPlanRepository,
                notificationRepository,
                officerRepository,
                requireAuth
        );
    }

    private void authenticate(DsgpUserPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())
        );
    }

    private DsgpUserPrincipal officer(long id, String username, String role) {
        return new DsgpUserPrincipal(id, DsgpUserPrincipal.USER_TYPE_OFFICER, username, role);
    }

    private DsgpUserPrincipal beneficiary(long id, String email) {
        return new DsgpUserPrincipal(id, DsgpUserPrincipal.USER_TYPE_BENEFICIARY, email, "BENEFICIARY");
    }

    private SchemeApplication appInDistrict(long appId, int beneficiaryId, String district, String status) {
        Beneficiary b = Beneficiary.builder()
                .id(beneficiaryId)
                .email("b" + beneficiaryId + "@example.com")
                .district(district)
                .build();
        return SchemeApplication.builder()
                .id(appId)
                .beneficiary(b)
                .applicationStatus(status)
                .build();
    }

    @Nested
    @DisplayName("District-level authorization")
    class DistrictAuthorization {

        @Test
        @DisplayName("FIELD_OFFICER allowed in same district and denied (403) in different district")
        void fieldOfficer_districtBoundaries() {
            OwnershipAuthorizationService authz = ownershipService(true);
            authenticate(officer(10L, "field.pune", "FIELD_OFFICER"));

            given(officerRepository.findById(10L))
                    .willReturn(Optional.of(Officer.builder().id(10L).district("Pune").build()));
            given(schemeApplicationRepository.findById(1L))
                    .willReturn(Optional.of(appInDistrict(1L, 100, "pune", "UNDER_REVIEW")));
            given(schemeApplicationRepository.findById(2L))
                    .willReturn(Optional.of(appInDistrict(2L, 101, "Nashik", "UNDER_REVIEW")));

            assertThatCode(() -> authz.requireApplicationAccess(1L)).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireOfficerDistrictAccessForApplication(1L)).doesNotThrowAnyException();

            assertThatThrownBy(() -> authz.requireApplicationAccess(2L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireOfficerDistrictAccessForApplication(2L))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("DISTRICT_OFFICER allowed to approve in same district and denied (403) in different district")
        void districtOfficer_districtBoundaries() {
            OwnershipAuthorizationService authz = ownershipService(true);
            authenticate(officer(20L, "district.pune", "DISTRICT_OFFICER"));

            given(officerRepository.findById(20L))
                    .willReturn(Optional.of(Officer.builder().id(20L).district("Pune").build()));
            given(schemeApplicationRepository.findById(10L))
                    .willReturn(Optional.of(appInDistrict(10L, 100, "Pune", "ESCALATED")));
            given(schemeApplicationRepository.findById(20L))
                    .willReturn(Optional.of(appInDistrict(20L, 101, "Nagpur", "ESCALATED")));

            assertThatCode(() -> authz.requireOfficerDistrictAccessForApplication(10L)).doesNotThrowAnyException();
            assertThatThrownBy(() -> authz.requireOfficerDistrictAccessForApplication(20L))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("Missing officer district or missing beneficiary district fails closed (403)")
        void missingDistricts_denied() {
            OwnershipAuthorizationService authz = ownershipService(true);
            authenticate(officer(30L, "field.unassigned", "FIELD_OFFICER"));

            given(officerRepository.findById(30L))
                    .willReturn(Optional.of(Officer.builder().id(30L).district("  ").build()));
            given(schemeApplicationRepository.findById(30L))
                    .willReturn(Optional.of(appInDistrict(30L, 100, "Pune", "PENDING")));

            assertThatThrownBy(() -> authz.requireOfficerDistrictAccessForApplication(30L))
                    .isInstanceOf(AccessDeniedException.class);

            given(officerRepository.findById(30L))
                    .willReturn(Optional.of(Officer.builder().id(30L).district("Pune").build()));
            given(schemeApplicationRepository.findById(31L))
                    .willReturn(Optional.of(appInDistrict(31L, 102, null, "PENDING")));

            assertThatThrownBy(() -> authz.requireOfficerDistrictAccessForApplication(31L))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("ADMIN and FINANCE_APPROVER retain cross-district access (with finance status restrictions)")
        void adminAndFinance_crossDistrict() {
            OwnershipAuthorizationService authz = ownershipService(true);
            given(schemeApplicationRepository.findById(40L))
                    .willReturn(Optional.of(appInDistrict(40L, 200, "Nashik", "PENDING")));
            given(schemeApplicationRepository.findById(41L))
                    .willReturn(Optional.of(appInDistrict(41L, 201, "Nashik", "FIELD_APPROVED")));

            authenticate(officer(1L, "admin", "ADMIN"));
            assertThatCode(() -> authz.requireApplicationAccess(40L)).doesNotThrowAnyException();
            assertThat(authz.resolveAllowedApplicationIdsForCurrentOfficer("PENDING")).isEmpty();

            authenticate(officer(5L, "finance", "FINANCE_APPROVER"));
            assertThatThrownBy(() -> authz.requireApplicationAccess(40L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatCode(() -> authz.requireApplicationAccess(41L)).doesNotThrowAnyException();
            assertThat(authz.resolveAllowedApplicationIdsForCurrentOfficer("FIELD_APPROVED")).isEmpty();
        }

        @Test
        @DisplayName("Queue/list filtering delegates to repository district queries for district-scoped officers")
        void queueFiltering_usesRepositoryDistrictQueries() {
            OwnershipAuthorizationService authz = ownershipService(true);
            authenticate(officer(10L, "field.pune", "FIELD_OFFICER"));

            given(officerRepository.findById(10L))
                    .willReturn(Optional.of(Officer.builder().id(10L).district("Pune").build()));
            given(schemeApplicationRepository.findByApplicationStatusAndBeneficiary_DistrictIgnoreCase("PENDING", "Pune"))
                    .willReturn(List.of(appInDistrict(101L, 10, "Pune", "PENDING")));
            given(beneficiaryRepository.findByDistrictIgnoreCase("Pune"))
                    .willReturn(List.of(Beneficiary.builder().id(10).district("Pune").build()));

            Optional<Set<Long>> appIds = authz.resolveAllowedApplicationIdsForCurrentOfficer("PENDING");
            Optional<Set<Integer>> benIds = authz.resolveAllowedBeneficiaryIdsForCurrentOfficer();

            assertThat(appIds).contains(Set.of(101L));
            assertThat(benIds).contains(Set.of(10));
        }

        @Test
        @DisplayName("Transition mode (require-authentication=false) skips district restrictions")
        void transitionMode_skipsDistrictChecks() {
            OwnershipAuthorizationService authz = ownershipService(false);
            assertThatCode(() -> authz.requireOfficerDistrictAccessForApplication(999L)).doesNotThrowAnyException();
            assertThat(authz.resolveAllowedApplicationIdsForCurrentOfficer("PENDING")).isEmpty();
        }
    }

    @Nested
    @DisplayName("Trusted audit identity")
    class TrustedAuditIdentity {

        @Test
        @DisplayName("ignores spoofed officerId, performedBy, verifiedBy, and uploadedBy when enforced")
        void enforcedMode_ignoresClientSpoofing() {
            AuditIdentityService identity = new AuditIdentityService(true);
            authenticate(officer(77L, "real.finance", "FINANCE_APPROVER"));

            assertThat(identity.resolveOfficerId(999L)).isEqualTo(77L);
            assertThat(identity.resolveOfficerActorIdentifier("spoofed.admin")).isEqualTo("real.finance");
            assertThat(identity.resolveActorIdentifier("spoofed.user")).isEqualTo("real.finance");
        }

        @Test
        @DisplayName("prevents beneficiary from impersonating officers while retaining beneficiary identity")
        void beneficiary_cannotImpersonateOfficer() {
            AuditIdentityService identity = new AuditIdentityService(true);
            authenticate(beneficiary(15L, "citizen15@example.com"));

            assertThat(identity.resolveOfficerId(1L)).isNull();
            assertThat(identity.resolveActorIdentifier("spoofed@example.com"))
                    .isEqualTo("citizen15@example.com");
            assertThatThrownBy(() -> identity.resolveOfficerActorIdentifier("admin"))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("DisbursementController persists authenticated officerId and verifiedBy in audit records")
        void disbursementController_persistsAuthenticatedOfficerIdentity() {
            AuditIdentityService identity = new AuditIdentityService(true);
            OwnershipAuthorizationService authz = ownershipService(true);
            DisbursementController controller = new DisbursementController(
                    disbursementStageService,
                    disbursementPlanRepository,
                    disbursementPlanService,
                    schemeApplicationRepository,
                    org.mockito.Mockito.mock(com.dsgp.beneficiary.repository.BeneficiaryDocumentRepository.class),
                    auditLogService,
                    authz,
                    identity
            );

            authenticate(officer(42L, "actual.finance", "FINANCE_APPROVER"));
            DisbursementStage saved = DisbursementStage.builder().id(88L).build();
            given(disbursementStageService.updateComplianceStatus(
                    88L, ComplianceStatus.COMPLETED, "Docs checked", "actual.finance"))
                    .willReturn(saved);

            controller.updateComplianceStatus(
                    88L, ComplianceStatus.COMPLETED, "Docs checked", "spoofed.officer", 999L);

            then(disbursementStageService).should().updateComplianceStatus(
                    eq(88L), eq(ComplianceStatus.COMPLETED), eq("Docs checked"), eq("actual.finance"));
            then(auditLogService).should().createAuditLog(
                    eq(42L), eq("COMPLIANCE_STATUS_UPDATED"), eq("DISBURSEMENT_STAGE"), eq(88L),
                    eq("Compliance status updated to COMPLETED"));
        }

        @Test
        @DisplayName("transition mode (require-authentication=false) preserves fallback parameters")
        void transitionMode_preservesFallback() {
            AuditIdentityService identity = new AuditIdentityService(false);

            assertThat(identity.resolveOfficerId(123L)).isEqualTo(123L);
            assertThat(identity.resolveActorIdentifier("client.actor")).isEqualTo("client.actor");
            assertThat(identity.resolveOfficerActorIdentifier("client.officer")).isEqualTo("client.officer");
        }
    }
}
