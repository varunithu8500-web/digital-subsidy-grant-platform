package com.dsgp.beneficiary.security;

import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.repository.OfficerRepository;
import com.dsgp.authentication.security.DsgpUserPrincipal;
import com.dsgp.authentication.security.OwnershipAuthorizationService;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.beneficiary.repository.SchemeApplicationRepository;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.notification.entity.Notification;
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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
@DisplayName("Stage 1D-4B OwnershipAuthorizationService")
class OwnershipAuthorizationTest {

    @Mock private BeneficiaryRepository beneficiaryRepository;
    @Mock private SchemeApplicationRepository schemeApplicationRepository;
    @Mock private DisbursementPlanRepository disbursementPlanRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private OfficerRepository officerRepository;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private OwnershipAuthorizationService service(boolean requireAuth) {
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

    private DsgpUserPrincipal beneficiary(long id, String email) {
        return new DsgpUserPrincipal(id, DsgpUserPrincipal.USER_TYPE_BENEFICIARY, email, "BENEFICIARY");
    }

    private DsgpUserPrincipal officer(long id, String role) {
        return new DsgpUserPrincipal(id, DsgpUserPrincipal.USER_TYPE_OFFICER, role.toLowerCase(), role);
    }

    private SchemeApplication application(long appId, int ownerId, String status) {
        Beneficiary b = Beneficiary.builder().id(ownerId).email("b" + ownerId + "@example.com").district("Pune").build();
        return SchemeApplication.builder().id(appId).beneficiary(b).applicationStatus(status).build();
    }

    @Nested
    @DisplayName("Profile, email, and government-ID lookups")
    class ProfileLookups {

        @Test
        @DisplayName("BENEFICIARY can read/update own profile and is denied on another beneficiary")
        void profileAccess_selfAllowed_otherDenied() {
            OwnershipAuthorizationService authz = service(true);
            authenticate(beneficiary(10L, "a@example.com"));

            assertThatCode(() -> authz.requireBeneficiaryReviewAccess(10)).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireSelfOrAdmin(10)).doesNotThrowAnyException();

            assertThatThrownBy(() -> authz.requireBeneficiaryReviewAccess(20))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireSelfOrAdmin(20))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("by-email allows only the authenticated beneficiary looking up own email")
        void byEmail_selfBeneficiaryOnly() {
            OwnershipAuthorizationService authz = service(true);
            authenticate(beneficiary(10L, "a@example.com"));

            assertThatCode(() -> authz.requireSelfEmailOnly("A@example.com")).doesNotThrowAnyException();
            assertThatThrownBy(() -> authz.requireSelfEmailOnly("b@example.com"))
                    .isInstanceOf(AccessDeniedException.class);

            authenticate(officer(1L, "ADMIN"));
            assertThatThrownBy(() -> authz.requireSelfEmailOnly("a@example.com"))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("gov-id allows only owning beneficiary or ADMIN and preserves 404 for nonexistent ID")
        void govId_ownerOrAdminOnly_nonexistentPassesThrough() {
            OwnershipAuthorizationService authz = service(true);
            given(beneficiaryRepository.findByGovId("GOV-A"))
                    .willReturn(Optional.of(Beneficiary.builder().id(10).build()));
            given(beneficiaryRepository.findByGovId("GOV-B"))
                    .willReturn(Optional.of(Beneficiary.builder().id(20).build()));
            given(beneficiaryRepository.findByGovId("MISSING"))
                    .willReturn(Optional.empty());

            authenticate(beneficiary(10L, "a@example.com"));
            assertThatCode(() -> authz.requireGovIdOwnerOrAdmin("GOV-A")).doesNotThrowAnyException();
            assertThatThrownBy(() -> authz.requireGovIdOwnerOrAdmin("GOV-B"))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatCode(() -> authz.requireGovIdOwnerOrAdmin("MISSING")).doesNotThrowAnyException();

            authenticate(officer(2L, "FIELD_OFFICER"));
            assertThatThrownBy(() -> authz.requireGovIdOwnerOrAdmin("GOV-B"))
                    .isInstanceOf(AccessDeniedException.class);

            authenticate(officer(1L, "ADMIN"));
            assertThatCode(() -> authz.requireGovIdOwnerOrAdmin("GOV-B")).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("Applications, verification, documents, and disbursements")
    class WorkflowOwnership {

        @Test
        @DisplayName("FINANCE_APPROVER denied on unrelated beneficiary/application, allowed on finance/approved status")
        void financeApprover_scopedToFinanceStatuses() {
            OwnershipAuthorizationService authz = service(true);
            authenticate(officer(5L, "FINANCE_APPROVER"));

            given(schemeApplicationRepository.findById(100L))
                    .willReturn(Optional.of(application(100L, 10, "PENDING")));
            given(schemeApplicationRepository.findById(101L))
                    .willReturn(Optional.of(application(101L, 10, "FIELD_APPROVED")));
            given(schemeApplicationRepository.findById(102L))
                    .willReturn(Optional.of(application(102L, 10, "APPROVED")));

            assertThatThrownBy(() -> authz.requireApplicationAccess(100L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatCode(() -> authz.requireApplicationAccess(101L)).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireApplicationAccess(102L)).doesNotThrowAnyException();

            given(schemeApplicationRepository.findByBeneficiaryId(20))
                    .willReturn(List.of(application(200L, 20, "UNDER_REVIEW")));
            assertThatThrownBy(() -> authz.requireBeneficiaryReviewAccess(20))
                    .isInstanceOf(AccessDeniedException.class);

            given(schemeApplicationRepository.findByBeneficiaryId(30))
                    .willReturn(List.of(application(300L, 30, "DISTRICT_APPROVED")));
            assertThatCode(() -> authz.requireBeneficiaryReviewAccess(30)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("cross-beneficiary document upload, stage docs, eligibility, and resubmission denied")
        void crossBeneficiaryWorkflowOperations_denied() {
            OwnershipAuthorizationService authz = service(true);
            authenticate(beneficiary(10L, "a@example.com"));

            given(schemeApplicationRepository.findById(200L))
                    .willReturn(Optional.of(application(200L, 20, "CORRECTION_REQUIRED")));

            assertThatThrownBy(() -> authz.requireDocumentUploadAccess(20, null))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireDocumentUploadAccess(10, 200L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireStageDocumentAccess(10, 200L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireEligibilityAccess(20))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireApplicationOwnerOnly(200L))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("disbursement plan read checks plan -> application -> beneficiary relationship")
        void planAccess_checksRelationship() {
            OwnershipAuthorizationService authz = service(true);
            DisbursementPlan planB = DisbursementPlan.builder()
                    .id(77L)
                    .application(application(200L, 20, "APPROVED"))
                    .build();
            given(disbursementPlanRepository.findById(77L)).willReturn(Optional.of(planB));
            given(disbursementPlanRepository.findById(999L)).willReturn(Optional.empty());

            authenticate(beneficiary(10L, "a@example.com"));
            assertThatThrownBy(() -> authz.requirePlanAccess(77L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatCode(() -> authz.requirePlanAccess(999L)).doesNotThrowAnyException();

            authenticate(beneficiary(20L, "b@example.com"));
            assertThatCode(() -> authz.requirePlanAccess(77L)).doesNotThrowAnyException();

            authenticate(officer(5L, "FINANCE_APPROVER"));
            assertThatCode(() -> authz.requirePlanAccess(77L)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("notifications allow only owning beneficiary and preserve 404 on missing notification")
        void notifications_ownerOnly() {
            OwnershipAuthorizationService authz = service(true);
            given(notificationRepository.findById(50L))
                    .willReturn(Optional.of(Notification.builder().id(50L).beneficiaryId(20).build()));
            given(notificationRepository.findById(404L))
                    .willReturn(Optional.empty());

            authenticate(beneficiary(10L, "a@example.com"));
            assertThatThrownBy(() -> authz.requireSelfBeneficiaryOnly(20))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireNotificationOwner(50L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatCode(() -> authz.requireNotificationOwner(404L)).doesNotThrowAnyException();

            authenticate(officer(1L, "ADMIN"));
            assertThatThrownBy(() -> authz.requireSelfBeneficiaryOnly(20))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireNotificationOwner(50L))
                    .isInstanceOf(AccessDeniedException.class);

            authenticate(beneficiary(20L, "b@example.com"));
            assertThatCode(() -> authz.requireSelfBeneficiaryOnly(20)).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireNotificationOwner(50L)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("FIELD_OFFICER, DISTRICT_OFFICER, and ADMIN retain legitimate review access")
        void reviewOfficers_allowed() {
            OwnershipAuthorizationService authz = service(true);
            given(schemeApplicationRepository.findById(100L))
                    .willReturn(Optional.of(application(100L, 10, "UNDER_REVIEW")));
            given(beneficiaryRepository.findById(10))
                    .willReturn(Optional.of(Beneficiary.builder().id(10).district("Pune").build()));
            given(officerRepository.findById(1L))
                    .willReturn(Optional.of(Officer.builder().id(1L).district("Pune").build()));

            for (String role : List.of("FIELD_OFFICER", "DISTRICT_OFFICER", "ADMIN")) {
                authenticate(officer(1L, role));
                assertThatCode(() -> authz.requireBeneficiaryReviewAccess(10)).doesNotThrowAnyException();
                assertThatCode(() -> authz.requireEligibilityAccess(10)).doesNotThrowAnyException();
                assertThatCode(() -> authz.requireApplicationAccess(100L)).doesNotThrowAnyException();
            }

            authenticate(officer(1L, "ADMIN"));
            assertThatCode(() -> authz.requireSelfOrAdmin(10)).doesNotThrowAnyException();
            authenticate(officer(2L, "FIELD_OFFICER"));
            assertThatThrownBy(() -> authz.requireSelfOrAdmin(10))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("transition mode (require-authentication=false) skips ownership checks")
        void transitionMode_allowsUnauthenticated() {
            OwnershipAuthorizationService authz = service(false);

            assertThatCode(() -> authz.requireBeneficiaryReviewAccess(20)).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireSelfEmailOnly("anyone@example.com")).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireGovIdOwnerOrAdmin("GOV-B")).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireApplicationAccess(200L)).doesNotThrowAnyException();
            assertThatCode(() -> authz.requirePlanAccess(77L)).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireNotificationOwner(50L)).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("Read-only transaction boundary & district access regression tests")
    class ReadOnlyTransactionAndDistrictRegression {

        @Test
        @DisplayName("OwnershipAuthorizationService declares class-level @Transactional(readOnly = true)")
        void serviceDeclaresReadOnlyTransactionAtClassLevel() {
            org.springframework.transaction.annotation.Transactional tx =
                    OwnershipAuthorizationService.class.getAnnotation(
                            org.springframework.transaction.annotation.Transactional.class);

            org.assertj.core.api.Assertions.assertThat(tx).isNotNull();
            org.assertj.core.api.Assertions.assertThat(tx.readOnly()).isTrue();
        }

        @Test
        @DisplayName("requireApplicationAccess and requireOfficerDistrictAccessForApplication allow matching district")
        void matchingDistrict_allowed() {
            OwnershipAuthorizationService authz = service(true);
            SchemeApplication app = SchemeApplication.builder()
                    .id(100L)
                    .beneficiary(Beneficiary.builder().id(10).district("Salem").build())
                    .applicationStatus("DISTRICT_REVIEW")
                    .build();
            given(schemeApplicationRepository.findById(100L))
                    .willReturn(Optional.of(app));
            given(officerRepository.findById(3L))
                    .willReturn(Optional.of(Officer.builder().id(3L).district("Salem").build()));

            authenticate(officer(3L, "DISTRICT_OFFICER"));
            assertThatCode(() -> authz.requireApplicationAccess(100L)).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireOfficerDistrictAccessForApplication(100L)).doesNotThrowAnyException();
            assertThatCode(() -> authz.requireStageDocumentAccess(10, 100L)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("requireApplicationAccess and requireOfficerDistrictAccessForApplication deny district mismatch")
        void districtMismatch_denied() {
            OwnershipAuthorizationService authz = service(true);
            SchemeApplication app = SchemeApplication.builder()
                    .id(100L)
                    .beneficiary(Beneficiary.builder().id(10).district("Salem").build())
                    .applicationStatus("DISTRICT_REVIEW")
                    .build();
            given(schemeApplicationRepository.findById(100L))
                    .willReturn(Optional.of(app));
            given(officerRepository.findById(7L))
                    .willReturn(Optional.of(Officer.builder().id(7L).district("Tiruvallur").build()));

            authenticate(officer(7L, "FIELD_OFFICER"));
            assertThatThrownBy(() -> authz.requireApplicationAccess(100L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireOfficerDistrictAccessForApplication(100L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> authz.requireStageDocumentAccess(10, 100L))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("requireApplicationAccess denies unauthorized beneficiary and finance approver on non-finance status")
        void unauthorizedAccess_denied() {
            OwnershipAuthorizationService authz = service(true);
            given(schemeApplicationRepository.findById(100L))
                    .willReturn(Optional.of(application(100L, 10, "DISTRICT_REVIEW")));

            authenticate(beneficiary(99L, "other@example.com"));
            assertThatThrownBy(() -> authz.requireApplicationAccess(100L))
                    .isInstanceOf(AccessDeniedException.class);

            authenticate(officer(5L, "FINANCE_APPROVER"));
            assertThatThrownBy(() -> authz.requireApplicationAccess(100L))
                    .isInstanceOf(AccessDeniedException.class);
        }
    }
}
