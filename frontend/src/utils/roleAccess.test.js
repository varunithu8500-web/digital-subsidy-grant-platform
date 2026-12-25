import test from 'node:test';
import assert from 'node:assert/strict';
import {
    ANALYTICS_ALLOWED_ROLES,
    DISTRICT_APPROVAL_STATUSES,
    canViewDisbursementAnalytics,
    canViewPendingStageDocuments,
    canDistrictOfficerApprove
} from './roleAccess.js';

test('allows exactly ADMIN, FINANCE_APPROVER, and DISTRICT_OFFICER', () => {
    assert.deepEqual(ANALYTICS_ALLOWED_ROLES, [
        'ADMIN',
        'FINANCE_APPROVER',
        'DISTRICT_OFFICER'
    ]);
    assert.equal(canViewDisbursementAnalytics('ADMIN'), true);
    assert.equal(canViewDisbursementAnalytics('FINANCE_APPROVER'), true);
    assert.equal(canViewDisbursementAnalytics('DISTRICT_OFFICER'), true);
});

test('denies FIELD_OFFICER', () => {
    assert.equal(canViewDisbursementAnalytics('FIELD_OFFICER'), false);
});

test('denies BENEFICIARY, null, undefined, empty, and unknown roles', () => {
    assert.equal(canViewDisbursementAnalytics('BENEFICIARY'), false);
    assert.equal(canViewDisbursementAnalytics(''), false);
    assert.equal(canViewDisbursementAnalytics(null), false);
    assert.equal(canViewDisbursementAnalytics(undefined), false);
    assert.equal(canViewDisbursementAnalytics('field_officer'), false);
});

test('allows District Approve for DISTRICT_OFFICER on DISTRICT_REVIEW when all criteria verified', () => {
    assert.deepEqual(DISTRICT_APPROVAL_STATUSES, ['ESCALATED', 'DISTRICT_REVIEW']);
    assert.equal(
        canDistrictOfficerApprove({
            officerRole: 'DISTRICT_OFFICER',
            applicationStatus: 'DISTRICT_REVIEW',
            totalCriteria: 5,
            verifiedCount: 5
        }),
        true
    );
});

test('allows District Approve for DISTRICT_OFFICER on ESCALATED when all criteria verified', () => {
    assert.equal(
        canDistrictOfficerApprove({
            officerRole: 'DISTRICT_OFFICER',
            applicationStatus: 'ESCALATED',
            totalCriteria: 5,
            verifiedCount: 5
        }),
        true
    );
});

test('hides District Approve for DISTRICT_OFFICER on DISTRICT_REVIEW with incomplete or zero criteria', () => {
    assert.equal(
        canDistrictOfficerApprove({
            officerRole: 'DISTRICT_OFFICER',
            applicationStatus: 'DISTRICT_REVIEW',
            totalCriteria: 5,
            verifiedCount: 4
        }),
        false
    );
    assert.equal(
        canDistrictOfficerApprove({
            officerRole: 'DISTRICT_OFFICER',
            applicationStatus: 'DISTRICT_REVIEW',
            totalCriteria: 0,
            verifiedCount: 0
        }),
        false
    );
});

test('hides District Approve for FIELD_OFFICER on DISTRICT_REVIEW', () => {
    assert.equal(
        canDistrictOfficerApprove({
            officerRole: 'FIELD_OFFICER',
            applicationStatus: 'DISTRICT_REVIEW',
            totalCriteria: 5,
            verifiedCount: 5
        }),
        false
    );
});

test('hides District Approve for ADMIN on DISTRICT_REVIEW', () => {
    assert.equal(
        canDistrictOfficerApprove({
            officerRole: 'ADMIN',
            applicationStatus: 'DISTRICT_REVIEW',
            totalCriteria: 5,
            verifiedCount: 5
        }),
        false
    );
});

test('allows Pending Stage Documents queue for FINANCE_APPROVER only', () => {
    assert.equal(canViewPendingStageDocuments('FINANCE_APPROVER'), true);
    assert.equal(canViewPendingStageDocuments('ADMIN'), false);
    assert.equal(canViewPendingStageDocuments('DISTRICT_OFFICER'), false);
    assert.equal(canViewPendingStageDocuments('FIELD_OFFICER'), false);
    assert.equal(canViewPendingStageDocuments('BENEFICIARY'), false);
    assert.equal(canViewPendingStageDocuments(null), false);
    assert.equal(canViewPendingStageDocuments(undefined), false);
});
