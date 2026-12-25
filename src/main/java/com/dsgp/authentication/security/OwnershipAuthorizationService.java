package com.dsgp.authentication.security;

import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.repository.OfficerRepository;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.beneficiary.repository.SchemeApplicationRepository;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.notification.entity.Notification;
import com.dsgp.notification.repository.NotificationRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Centralized ownership and role-specific access checks for Stage 1D-4B.
 *
 * <p>Prevents horizontal privilege escalation (IDOR) across beneficiary-owned
 * resources while enforcing least-privilege officer boundaries:
 * <ul>
 *   <li>{@code by-email}: authenticated beneficiary self-lookup only.</li>
 *   <li>{@code gov-id}: authenticated beneficiary self-lookup or {@code ADMIN}.</li>
 *   <li>{@code FINANCE_APPROVER}: restricted to applications/beneficiaries in
 *       finance-stage or approved statuses ({@code FIELD_APPROVED},
 *       {@code DISTRICT_APPROVED}, {@code APPROVED}).</li>
 *   <li>Notifications and application resubmission: owning {@code BENEFICIARY} only.</li>
 * </ul>
 *
 * <p>When {@code app.security.require-authentication=false} (Option B transition mode),
 * checks are bypassed to preserve existing unauthenticated local testing.
 */
@Service
@Transactional(readOnly = true)
public class OwnershipAuthorizationService {

    private static final Set<String> REVIEW_OFFICER_ROLES = Set.of(
            "FIELD_OFFICER",
            "DISTRICT_OFFICER",
            "ADMIN"
    );

    private static final Set<String> FINANCE_ACCESSIBLE_STATUSES = Set.of(
            "FIELD_APPROVED",
            "DISTRICT_APPROVED",
            "APPROVED"
    );

    private final BeneficiaryRepository beneficiaryRepository;
    private final SchemeApplicationRepository schemeApplicationRepository;
    private final DisbursementPlanRepository disbursementPlanRepository;
    private final NotificationRepository notificationRepository;
    private final OfficerRepository officerRepository;
    private final boolean requireAuthentication;

    public OwnershipAuthorizationService(
            BeneficiaryRepository beneficiaryRepository,
            SchemeApplicationRepository schemeApplicationRepository,
            DisbursementPlanRepository disbursementPlanRepository,
            NotificationRepository notificationRepository,
            OfficerRepository officerRepository,
            @Value("${app.security.require-authentication:true}") boolean requireAuthentication) {
        this.beneficiaryRepository = beneficiaryRepository;
        this.schemeApplicationRepository = schemeApplicationRepository;
        this.disbursementPlanRepository = disbursementPlanRepository;
        this.notificationRepository = notificationRepository;
        this.officerRepository = officerRepository;
        this.requireAuthentication = requireAuthentication;
    }

    /**
     * Beneficiary profile/document/application list access:
     * owning BENEFICIARY, FIELD_OFFICER, DISTRICT_OFFICER, ADMIN,
     * or FINANCE_APPROVER only when the beneficiary has a finance-stage/approved application.
     */
    public void requireBeneficiaryReviewAccess(Integer beneficiaryId) {
        if (!requireAuthentication || beneficiaryId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (isOwner(principal, beneficiaryId) || isAdmin(principal)) {
            return;
        }
        if (isDistrictScopedOfficer(principal)) {
            requireDistrictMatchForBeneficiary(principal, beneficiaryId);
            return;
        }
        if (isFinanceApprover(principal) && beneficiaryHasFinanceAccessibleApplication(beneficiaryId)) {
            return;
        }
        throw new AccessDeniedException("You do not have permission to access this beneficiary's records.");
    }

    /**
     * Document upload access:
     * owning BENEFICIARY or FIELD_OFFICER / DISTRICT_OFFICER / ADMIN.
     * When {@code applicationId} is provided, verifies it belongs to {@code beneficiaryId}.
     */
    public void requireDocumentUploadAccess(Integer beneficiaryId, Long applicationId) {
        if (!requireAuthentication || beneficiaryId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (!isOwner(principal, beneficiaryId) && !hasRole(principal, REVIEW_OFFICER_ROLES)) {
            throw new AccessDeniedException("You do not have permission to upload documents for this beneficiary.");
        }
        if (isDistrictScopedOfficer(principal)) {
            requireDistrictMatchForBeneficiary(principal, beneficiaryId);
        }
        if (applicationId != null) {
            requireApplicationBelongsToBeneficiary(applicationId, beneficiaryId);
        }
    }

    /**
     * Stage-specific document access: verifies both role/ownership and that the
     * application belongs to the requested beneficiary.
     */
    public void requireStageDocumentAccess(Integer beneficiaryId, Long applicationId) {
        if (!requireAuthentication || beneficiaryId == null || applicationId == null) {
            return;
        }
        requireApplicationAccess(applicationId);
        requireApplicationBelongsToBeneficiary(applicationId, beneficiaryId);
    }

    /**
     * Self-service beneficiary-or-ADMIN check (profile PUT/PATCH, application POST).
     */
    public void requireSelfOrAdmin(Integer beneficiaryId) {
        if (!requireAuthentication || beneficiaryId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (isOwner(principal, beneficiaryId) || isAdmin(principal)) {
            return;
        }
        throw new AccessDeniedException("You do not have permission to modify this beneficiary's records.");
    }

    /**
     * Self-service beneficiary-only check (notifications read/unread-count).
     */
    public void requireSelfBeneficiaryOnly(Integer beneficiaryId) {
        if (!requireAuthentication || beneficiaryId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (isOwner(principal, beneficiaryId)) {
            return;
        }
        throw new AccessDeniedException("You do not have permission to access another beneficiary's notifications.");
    }

    /**
     * Email lookup ({@code GET /beneficiaries/by-email}): strictly authenticated
     * beneficiary retrieving their own profile.
     */
    public void requireSelfEmailOnly(String email) {
        if (!requireAuthentication) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (principal.isBeneficiary()
                && email != null
                && principal.getSubject().equalsIgnoreCase(email.trim())) {
            return;
        }
        throw new AccessDeniedException("You may only look up your own beneficiary profile by email.");
    }

    /**
     * Government-ID lookup ({@code GET /beneficiaries/gov-id/{govId}}):
     * owning beneficiary or ADMIN only. Nonexistent govId is allowed to pass
     * through so the service returns its normal 404.
     */
    public void requireGovIdOwnerOrAdmin(String govId) {
        if (!requireAuthentication || govId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (isAdmin(principal)) {
            return;
        }
        Beneficiary beneficiary = beneficiaryRepository.findByGovId(govId).orElse(null);
        if (beneficiary == null) {
            return; // preserve existing 404 behavior
        }
        if (isOwner(principal, beneficiary.getId())) {
            return;
        }
        throw new AccessDeniedException("You do not have permission to look up this government ID.");
    }

    /**
     * Eligibility check/read access:
     * owning BENEFICIARY or FIELD_OFFICER / DISTRICT_OFFICER / ADMIN.
     * FINANCE_APPROVER is not granted broad eligibility access to unrelated beneficiaries.
     */
    public void requireEligibilityAccess(Integer beneficiaryId) {
        if (!requireAuthentication || beneficiaryId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (isOwner(principal, beneficiaryId) || isAdmin(principal)) {
            return;
        }
        if (isDistrictScopedOfficer(principal)) {
            requireDistrictMatchForBeneficiary(principal, beneficiaryId);
            return;
        }
        throw new AccessDeniedException("You do not have permission to access this beneficiary's eligibility records.");
    }

    /**
     * Application read / tracking / document access resolved via DB relationship:
     * owning BENEFICIARY, FIELD_OFFICER, DISTRICT_OFFICER, ADMIN,
     * or FINANCE_APPROVER only when the application is in a finance-stage/approved status.
     * Nonexistent applicationId passes through to preserve 404.
     */
    public void requireApplicationAccess(Long applicationId) {
        if (!requireAuthentication || applicationId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        SchemeApplication app = schemeApplicationRepository.findById(applicationId).orElse(null);
        if (app == null) {
            return; // preserve existing 404 behavior
        }
        checkApplicationPrincipal(principal, app);
    }

    /**
     * Application resubmission: strictly the owning BENEFICIARY.
     * Nonexistent applicationId passes through to preserve 404.
     */
    public void requireApplicationOwnerOnly(Long applicationId) {
        if (!requireAuthentication || applicationId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        SchemeApplication app = schemeApplicationRepository.findById(applicationId).orElse(null);
        if (app == null) {
            return; // preserve existing 404 behavior
        }
        Integer ownerId = app.getBeneficiary() != null ? app.getBeneficiary().getId() : null;
        if (isOwner(principal, ownerId)) {
            return;
        }
        throw new AccessDeniedException("Only the owning beneficiary may resubmit this application.");
    }

    /**
     * Disbursement stages read access resolved via {@code plan -> application -> beneficiary}.
     * Nonexistent planId passes through to preserve 404.
     */
    @Transactional(readOnly = true)
    public void requirePlanAccess(Long planId) {
        if (!requireAuthentication || planId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        DisbursementPlan plan = disbursementPlanRepository.findById(planId).orElse(null);
        if (plan == null || plan.getApplication() == null) {
            return; // preserve existing 404 behavior
        }
        checkApplicationPrincipal(principal, plan.getApplication());
    }

    /**
     * Notification mark-as-read: strictly the owning BENEFICIARY.
     * Nonexistent notificationId passes through to preserve 404.
     */
    public void requireNotificationOwner(Long notificationId) {
        if (!requireAuthentication || notificationId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        Notification notification = notificationRepository.findById(notificationId).orElse(null);
        if (notification == null) {
            return; // preserve existing 404 behavior
        }
        if (isOwner(principal, notification.getBeneficiaryId())) {
            return;
        }
        throw new AccessDeniedException("You do not have permission to update this notification.");
    }

    /**
     * Enforces district scoping for FIELD_OFFICER and DISTRICT_OFFICER on
     * verification reads, criteria updates, and approve/reject/escalate actions.
     * ADMIN and FINANCE_APPROVER bypass district scoping.
     */
    public void requireOfficerDistrictAccessForApplication(Long applicationId) {
        if (!requireAuthentication || applicationId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (!isDistrictScopedOfficer(principal)) {
            return;
        }
        SchemeApplication app = schemeApplicationRepository.findById(applicationId).orElse(null);
        if (app == null) {
            return; // preserve existing 404 behavior
        }
        String beneficiaryDistrict = app.getBeneficiary() != null ? app.getBeneficiary().getDistrict() : null;
        requireDistrictMatch(principal, beneficiaryDistrict);
    }

    /**
     * Enforces district scoping for FIELD_OFFICER and DISTRICT_OFFICER on
     * beneficiary identity verification ({@code PATCH /beneficiaries/{id}/verify-identity}).
     */
    public void requireOfficerDistrictAccessForBeneficiary(Integer beneficiaryId) {
        if (!requireAuthentication || beneficiaryId == null) {
            return;
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (!isDistrictScopedOfficer(principal)) {
            return;
        }
        requireDistrictMatchForBeneficiary(principal, beneficiaryId);
    }

    /**
     * Returns the assigned district for district-scoped officers (FIELD_OFFICER, DISTRICT_OFFICER)
     * so queue/list endpoints filter at the repository level when enforcement is enabled.
     * Returns {@link Optional#empty()} for ADMIN, FINANCE_APPROVER, or transition mode.
     */
    public Optional<String> resolveDistrictFilterForCurrentOfficer() {
        if (!requireAuthentication) {
            return Optional.empty();
        }
        DsgpUserPrincipal principal = requireAuthenticatedPrincipal();
        if (!isDistrictScopedOfficer(principal)) {
            return Optional.empty();
        }
        return Optional.of(requireAssignedDistrict(principal));
    }

    /**
     * Repository-level district filter for application queue/list endpoints.
     * Returns empty Optional when no district filter applies (transition mode, ADMIN, FINANCE_APPROVER).
     */
    public Optional<Set<Long>> resolveAllowedApplicationIdsForCurrentOfficer(String status) {
        return resolveDistrictFilterForCurrentOfficer().map(district -> {
            List<SchemeApplication> matches = (status != null && !status.isBlank())
                    ? schemeApplicationRepository.findByApplicationStatusAndBeneficiary_DistrictIgnoreCase(
                            status.toUpperCase(), district)
                    : schemeApplicationRepository.findByBeneficiary_DistrictIgnoreCase(district);
            return matches.stream()
                    .map(SchemeApplication::getId)
                    .collect(Collectors.toSet());
        });
    }

    /**
     * Repository-level district filter for beneficiary listing endpoint.
     * Returns empty Optional when no district filter applies (transition mode, ADMIN, FINANCE_APPROVER).
     */
    public Optional<Set<Integer>> resolveAllowedBeneficiaryIdsForCurrentOfficer() {
        return resolveDistrictFilterForCurrentOfficer().map(district ->
                beneficiaryRepository.findByDistrictIgnoreCase(district).stream()
                        .map(Beneficiary::getId)
                        .collect(Collectors.toSet())
        );
    }

    private void checkApplicationPrincipal(DsgpUserPrincipal principal, SchemeApplication app) {
        Integer ownerId = app.getBeneficiary() != null ? app.getBeneficiary().getId() : null;
        if (isOwner(principal, ownerId) || isAdmin(principal)) {
            return;
        }
        if (isDistrictScopedOfficer(principal)) {
            String beneficiaryDistrict = app.getBeneficiary() != null ? app.getBeneficiary().getDistrict() : null;
            requireDistrictMatch(principal, beneficiaryDistrict);
            return;
        }
        String status = app.getApplicationStatus();
        if (isFinanceApprover(principal)
                && status != null
                && FINANCE_ACCESSIBLE_STATUSES.contains(status.toUpperCase())) {
            return;
        }
        throw new AccessDeniedException("You do not have permission to access this application.");
    }

    private void requireDistrictMatchForBeneficiary(DsgpUserPrincipal principal, Integer beneficiaryId) {
        Beneficiary beneficiary = beneficiaryRepository.findById(beneficiaryId).orElse(null);
        if (beneficiary == null) {
            return; // preserve existing 404 behavior
        }
        requireDistrictMatch(principal, beneficiary.getDistrict());
    }

    private void requireDistrictMatch(DsgpUserPrincipal principal, String beneficiaryDistrict) {
        String officerDistrict = requireAssignedDistrict(principal);
        if (beneficiaryDistrict == null || beneficiaryDistrict.isBlank()) {
            throw new AccessDeniedException("Beneficiary district is missing; cross-district access denied.");
        }
        if (!officerDistrict.equalsIgnoreCase(beneficiaryDistrict.trim())) {
            throw new AccessDeniedException("You do not have permission to access records outside your assigned district.");
        }
    }

    private String requireAssignedDistrict(DsgpUserPrincipal principal) {
        Officer officer = officerRepository.findById(principal.getUserId()).orElse(null);
        if (officer == null || officer.getDistrict() == null || officer.getDistrict().isBlank()) {
            throw new AccessDeniedException("Officer does not have an assigned district.");
        }
        return officer.getDistrict().trim();
    }

    private boolean isDistrictScopedOfficer(DsgpUserPrincipal principal) {
        return principal.isOfficer()
                && ("FIELD_OFFICER".equals(principal.getRole())
                || "DISTRICT_OFFICER".equals(principal.getRole()));
    }

    private void requireApplicationBelongsToBeneficiary(Long applicationId, Integer beneficiaryId) {
        SchemeApplication app = schemeApplicationRepository.findById(applicationId).orElse(null);
        if (app == null) {
            return; // preserve existing 404 behavior
        }
        Integer ownerId = app.getBeneficiary() != null ? app.getBeneficiary().getId() : null;
        if (!beneficiaryId.equals(ownerId)) {
            throw new AccessDeniedException("The specified application does not belong to this beneficiary.");
        }
    }

    private boolean beneficiaryHasFinanceAccessibleApplication(Integer beneficiaryId) {
        List<SchemeApplication> apps = schemeApplicationRepository.findByBeneficiaryId(beneficiaryId);
        if (apps == null) {
            return false;
        }
        return apps.stream()
                .map(SchemeApplication::getApplicationStatus)
                .filter(s -> s != null)
                .map(String::toUpperCase)
                .anyMatch(FINANCE_ACCESSIBLE_STATUSES::contains);
    }

    private DsgpUserPrincipal requireAuthenticatedPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof DsgpUserPrincipal principal) {
            return principal;
        }
        throw new AccessDeniedException("Authenticated DSGP principal is required.");
    }

    private boolean isOwner(DsgpUserPrincipal principal, Integer beneficiaryId) {
        return principal.isBeneficiary()
                && beneficiaryId != null
                && principal.getUserId().equals(beneficiaryId.longValue());
    }

    private boolean isAdmin(DsgpUserPrincipal principal) {
        return principal.isOfficer() && "ADMIN".equals(principal.getRole());
    }

    private boolean isFinanceApprover(DsgpUserPrincipal principal) {
        return principal.isOfficer() && "FINANCE_APPROVER".equals(principal.getRole());
    }

    private boolean hasRole(DsgpUserPrincipal principal, Set<String> roles) {
        return principal.isOfficer() && roles.contains(principal.getRole());
    }
}
