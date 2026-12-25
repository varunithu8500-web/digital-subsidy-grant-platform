export const ANALYTICS_ALLOWED_ROLES = Object.freeze([
    'ADMIN',
    'FINANCE_APPROVER',
    'DISTRICT_OFFICER'
]);

export const DISTRICT_APPROVAL_STATUSES = Object.freeze([
    'ESCALATED',
    'DISTRICT_REVIEW'
]);

/**
 * Matches backend SecurityConfig rule for /disbursements/analytics/**:
 * allowed for ADMIN, FINANCE_APPROVER, and DISTRICT_OFFICER only.
 */
export function canViewDisbursementAnalytics(role) {
    return typeof role === 'string' && ANALYTICS_ALLOWED_ROLES.includes(role);
}

/**
 * Matches backend SecurityConfig rule for GET /disbursements/stages/pending-documents:
 * allowed for FINANCE_APPROVER only.
 */
export function canViewPendingStageDocuments(role) {
    return role === 'FINANCE_APPROVER';
}

/**
 * Matches backend VerificationServiceImpl.approveAtDistrict rules:
 * DISTRICT_OFFICER only, status in [ESCALATED, DISTRICT_REVIEW],
 * and all verification criteria completed (totalCriteria > 0 && verifiedCount === totalCriteria).
 */
export function canDistrictOfficerApprove({
    officerRole,
    applicationStatus,
    totalCriteria,
    verifiedCount
}) {
    return (
        officerRole === 'DISTRICT_OFFICER' &&
        DISTRICT_APPROVAL_STATUSES.includes(applicationStatus) &&
        totalCriteria > 0 &&
        verifiedCount === totalCriteria
    );
}
