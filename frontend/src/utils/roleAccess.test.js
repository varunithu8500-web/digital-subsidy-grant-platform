import test from 'node:test';
import assert from 'node:assert/strict';
import {
    ANALYTICS_ALLOWED_ROLES,
    canViewDisbursementAnalytics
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
