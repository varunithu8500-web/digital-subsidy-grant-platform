import { useState, useEffect } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { API_BASE_URL, authFetch, getBeneficiaryToken } from '../services/api';
import './TrackApplication.css';

// ── Status & stage display helpers ────────────────────────────────────────────

const STATUS_LABELS = {
    PENDING:             'Submitted — Awaiting Review',
    UNDER_REVIEW:        'Under Field Officer Review',
    CORRECTION_REQUIRED: 'Correction Required',
    FIELD_APPROVED:      'Field Approved — Awaiting Next Review',
    ESCALATED:           'Escalated to District Officer',
    DISTRICT_REVIEW:     'Under District Officer Review',
    DISTRICT_APPROVED:   'District Approved — Awaiting Finance',
    APPROVED:            'Approved ✓',
    REJECTED:            'Rejected',
};

const STAGE_LABELS = {
    SUBMITTED:           'Submitted',
    FIELD_REVIEW:        'Field Verification',
    CORRECTION_REQUIRED: 'Correction Required',
    DISTRICT_REVIEW:     'District Review',
    FINANCE_REVIEW:      'Finance Review',
    APPROVED:            'Approved',
    REJECTED:            'Rejected',
    IN_PROGRESS:         'In Progress',
};

const STATUS_CLASS = {
    PENDING:             'status-badge status-pending',
    UNDER_REVIEW:        'status-badge status-review',
    CORRECTION_REQUIRED: 'status-badge status-escalated',
    FIELD_APPROVED:      'status-badge status-field',
    ESCALATED:           'status-badge status-escalated',
    DISTRICT_REVIEW:     'status-badge status-escalated',
    DISTRICT_APPROVED:   'status-badge status-district',
    APPROVED:            'status-badge status-approved',
    REJECTED:            'status-badge status-rejected',
};

const TRACKING_REF_PATTERN = /^DSGP(?:-[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{4}){7}$/;

function statusLabel(raw)  { return STATUS_LABELS[raw] || raw; }
function stageLabel(raw)   { return STAGE_LABELS[raw]  || raw || 'In Progress'; }
function statusClass(raw)  { return STATUS_CLASS[raw]  || 'status-badge'; }

function normalizeTrackingReference(value) {
    return String(value || '').trim().toUpperCase();
}

function formatDate(iso) {
    if (!iso) return '—';
    return new Date(iso).toLocaleString('en-IN', {
        day:    '2-digit',
        month:  'short',
        year:   'numeric',
        hour:   '2-digit',
        minute: '2-digit',
    });
}

function formatDateOnly(iso) {
    if (!iso) return '—';
    return new Date(iso).toLocaleDateString('en-IN', {
        day: '2-digit', month: 'long', year: 'numeric',
    });
}

function formatCurrency(amount) {
    if (amount == null) return null;
    return new Intl.NumberFormat('en-IN', {
        style:                 'currency',
        currency:              'INR',
        minimumFractionDigits: 2,
    }).format(amount);
}

// ── Component ─────────────────────────────────────────────────────────────────

function TrackApplication() {

    const [searchParams] = useSearchParams();
    const isAuthenticatedBeneficiary = Boolean(getBeneficiaryToken());

    const initialInput =
        searchParams.get('reference') ||
        (isAuthenticatedBeneficiary ? (searchParams.get('applicationId') || '') : '');

    const [trackingInput, setTrackingInput] = useState(initialInput);
    const [loading, setLoading] = useState(false);
    const [error, setError] = useState(null);
    const [publicData, setPublicData] = useState(null);
    const [detailedData, setDetailedData] = useState(null);

    const fetchPublicTracking = async (rawReference) => {
        const normalized = normalizeTrackingReference(rawReference);

        if (!TRACKING_REF_PATTERN.test(normalized)) {
            setError(
                'Please enter a valid Tracking Reference (format: DSGP-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX).'
            );
            setPublicData(null);
            setDetailedData(null);
            return;
        }

        setLoading(true);
        setError(null);
        setPublicData(null);
        setDetailedData(null);

        try {
            const res = await fetch(
                `${API_BASE_URL}/public/tracking/${encodeURIComponent(normalized)}`
            );

            if (res.status === 404) {
                setError(
                    'No application found for that tracking reference. Please check the reference and try again.'
                );
                return;
            }

            if (!res.ok) {
                const body = await res.json().catch(() => null);
                setError(
                    body?.message ||
                    `Server error (${res.status}). Please try again later.`
                );
                return;
            }

            const data = await res.json();
            setPublicData(data);
        } catch (err) {
            console.error('Public tracking error:', err);
            setError('Unable to reach the server. Please check your connection and try again.');
        } finally {
            setLoading(false);
        }
    };

    const fetchDetailedTracking = async (rawId) => {
        const trimmed = String(rawId || '').trim();

        if (!/^\d+$/.test(trimmed)) {
            setError('Application ID must be a number (e.g. 42).');
            setPublicData(null);
            setDetailedData(null);
            return;
        }

        setLoading(true);
        setError(null);
        setPublicData(null);
        setDetailedData(null);

        try {
            const res = await authFetch(
                `${API_BASE_URL}/verification/applications/${encodeURIComponent(trimmed)}`,
                {},
                'beneficiary'
            );

            if (res.status === 404) {
                setError(`No application found with ID ${trimmed}. Please check your ID and try again.`);
                return;
            }

            if (res.status === 403) {
                setError('You do not have permission to view this application.');
                return;
            }

            if (!res.ok) {
                const body = await res.json().catch(() => null);
                setError(body?.message || `Server error (${res.status}). Please try again later.`);
                return;
            }

            const data = await res.json();
            setDetailedData(data);
        } catch (err) {
            console.error('Detailed tracking error:', err);
            setError('Unable to reach the server. Please check your connection and try again.');
        } finally {
            setLoading(false);
        }
    };

    useEffect(() => {
        const refFromUrl = searchParams.get('reference');
        const idFromUrl = searchParams.get('applicationId');

        if (refFromUrl) {
            setTrackingInput(refFromUrl);
            fetchPublicTracking(refFromUrl);
            return;
        }

        if (idFromUrl) {
            if (isAuthenticatedBeneficiary) {
                setTrackingInput(idFromUrl);
                fetchDetailedTracking(idFromUrl);
            } else {
                setPublicData(null);
                setDetailedData(null);
                setError(
                    'Please sign in to view full details by Application ID, or enter your Tracking Reference above.'
                );
            }
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [searchParams, isAuthenticatedBeneficiary]);

    // ── Form submission ───────────────────────────────────────────────────────

    const handleSubmit = async (e) => {
        e.preventDefault();

        const trimmed = trackingInput.trim();

        if (!trimmed) {
            setError(
                isAuthenticatedBeneficiary
                    ? 'Please enter your Tracking Reference or Application ID.'
                    : 'Please enter your Tracking Reference.'
            );
            setPublicData(null);
            setDetailedData(null);
            return;
        }

        // Logged-in beneficiaries may look up their own application by numeric ID
        if (isAuthenticatedBeneficiary && /^\d+$/.test(trimmed)) {
            await fetchDetailedTracking(trimmed);
            return;
        }

        // Unauthenticated visitors (and anyone entering a DSGP-... reference)
        // always use the non-PII public tracking endpoint.
        await fetchPublicTracking(trimmed);
    };

    // ── Render ────────────────────────────────────────────────────────────────

    return (
        <div className="track-page">

            {/* Page Header */}
            <section className="track-hero">
                <div className="track-container">
                    <h1>Track Your Application</h1>
                    <p>
                        {isAuthenticatedBeneficiary
                            ? 'Enter your Tracking Reference for a quick status check, or your Application ID to view full details.'
                            : 'Enter your Tracking Reference below to check the current status of your government scheme application.'}
                    </p>
                </div>
            </section>


            {/* Tracking Section */}
            <section className="track-section">
                <div className="track-container">
                    <div className="track-card">

                        <div className="track-card-header">
                            <h2>Application Status</h2>
                            <p>
                                {isAuthenticatedBeneficiary
                                    ? 'You are signed in. Enter a numeric Application ID for full history or a DSGP tracking reference for summary status.'
                                    : 'Enter the opaque Tracking Reference shown on your application card in My Applications.'}
                            </p>
                        </div>


                        {/* Tracking Form */}
                        <form className="track-form" onSubmit={handleSubmit}>

                            <div className="track-form-group">
                                <label htmlFor="trackingInput">
                                    {isAuthenticatedBeneficiary
                                        ? 'Tracking Reference or Application ID'
                                        : 'Tracking Reference'}
                                </label>
                                <input
                                    id="trackingInput"
                                    type="text"
                                    inputMode="text"
                                    value={trackingInput}
                                    onChange={(e) => setTrackingInput(e.target.value)}
                                    placeholder={
                                        isAuthenticatedBeneficiary
                                            ? 'e.g. DSGP-XXXX-... or 42'
                                            : 'e.g. DSGP-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX'
                                    }
                                    aria-label={
                                        isAuthenticatedBeneficiary
                                            ? 'Tracking Reference or Application ID'
                                            : 'Tracking Reference'
                                    }
                                    disabled={loading}
                                />
                            </div>

                            <button
                                type="submit"
                                className="track-button"
                                disabled={loading}
                            >
                                {loading ? 'Searching…' : 'Track Status'}
                            </button>

                        </form>


                        {/* Loading state */}
                        {loading && (
                            <div className="track-result" style={{ textAlign: 'center', padding: 'var(--spacing-xl)' }}>
                                <div className="track-spinner" aria-label="Loading" />
                                <p style={{ marginTop: 'var(--spacing-md)', color: 'var(--color-text-secondary)' }}>
                                    Fetching application status…
                                </p>
                            </div>
                        )}


                        {/* Error state */}
                        {!loading && error && (
                            <div className="track-result error" role="alert">
                                <h3>Unable to Track Application</h3>
                                <p>{error}</p>
                                {!isAuthenticatedBeneficiary && searchParams.get('applicationId') && (
                                    <p style={{ marginTop: '0.5rem' }}>
                                        <Link to="/login">Sign in to your account</Link> to view detailed application information.
                                    </p>
                                )}
                            </div>
                        )}


                        {/* Public non-PII status panel */}
                        {!loading && publicData && (
                            <div className="track-detail-panel">

                                <div className="track-detail-status-row">
                                    <span className="track-detail-label">Current Status</span>
                                    <span className={statusClass(publicData.applicationStatus)}>
                                        {statusLabel(publicData.applicationStatus)}
                                    </span>
                                </div>

                                <div className="track-detail-grid">

                                    <div className="track-detail-field">
                                        <span className="track-detail-label">Tracking Reference</span>
                                        <span className="track-detail-value" style={{ fontFamily: 'monospace' }}>
                                            {publicData.trackingReference}
                                        </span>
                                    </div>

                                    <div className="track-detail-field">
                                        <span className="track-detail-label">Scheme</span>
                                        <span className="track-detail-value">
                                            {publicData.schemeName || '—'}
                                        </span>
                                    </div>

                                    <div className="track-detail-field">
                                        <span className="track-detail-label">Current Stage</span>
                                        <span className="track-detail-value">
                                            {stageLabel(publicData.currentStage)}
                                        </span>
                                    </div>

                                    <div className="track-detail-field">
                                        <span className="track-detail-label">Submitted On</span>
                                        <span className="track-detail-value">
                                            {formatDate(publicData.submittedAt)}
                                        </span>
                                    </div>

                                    <div className="track-detail-field">
                                        <span className="track-detail-label">Last Updated</span>
                                        <span className="track-detail-value">
                                            {formatDate(publicData.lastUpdatedAt)}
                                        </span>
                                    </div>

                                </div>

                                {publicData.statusMessage && (
                                    <div className="track-outcome-panel" style={{ marginTop: '1rem' }}>
                                        <div className="track-outcome-body">
                                            <p className="track-outcome-title">Status Update</p>
                                            <p className="track-outcome-note">{publicData.statusMessage}</p>
                                        </div>
                                    </div>
                                )}

                                {publicData.correctionRequired && (
                                    <div className="track-outcome-panel track-outcome-rejected" role="status">
                                        <div className="track-outcome-icon">!</div>
                                        <div className="track-outcome-body">
                                            <p className="track-outcome-title">Action Required — Corrections Needed</p>
                                            <p className="track-outcome-note">
                                                Please sign in to review the requested corrections and resubmit your application.
                                            </p>
                                            {!isAuthenticatedBeneficiary && (
                                                <p style={{ marginTop: '0.5rem' }}>
                                                    <Link to="/login">Sign in to continue →</Link>
                                                </p>
                                            )}
                                        </div>
                                    </div>
                                )}

                            </div>
                        )}


                        {/* Authenticated beneficiary detailed panel */}
                        {!loading && detailedData && (
                            <div className="track-detail-panel">

                                <div className="track-detail-status-row">
                                    <span className="track-detail-label">Current Status</span>
                                    <span className={statusClass(detailedData.applicationStatus)}>
                                        {statusLabel(detailedData.applicationStatus)}
                                    </span>
                                </div>

                                <div className="track-detail-grid">

                                    <div className="track-detail-field">
                                        <span className="track-detail-label">Application ID</span>
                                        <span className="track-detail-value">
                                            {detailedData.applicationId}
                                        </span>
                                    </div>

                                    <div className="track-detail-field">
                                        <span className="track-detail-label">Beneficiary</span>
                                        <span className="track-detail-value">
                                            {detailedData.beneficiaryName}
                                            <small> (ID: {detailedData.beneficiaryId})</small>
                                        </span>
                                    </div>

                                    <div className="track-detail-field">
                                        <span className="track-detail-label">Scheme</span>
                                        <span className="track-detail-value">
                                            {detailedData.schemeName}
                                        </span>
                                    </div>

                                    <div className="track-detail-field">
                                        <span className="track-detail-label">Submitted On</span>
                                        <span className="track-detail-value">
                                            {formatDate(detailedData.applicationDate)}
                                        </span>
                                    </div>

                                </div>

                                {/* APPROVED: sanctioned amount callout */}
                                {detailedData.applicationStatus === 'APPROVED' && (
                                    <div className="track-outcome-panel track-outcome-approved">
                                        <div className="track-outcome-icon">&#10003;</div>
                                        <div className="track-outcome-body">
                                            <p className="track-outcome-title">Application Approved</p>
                                            {detailedData.sanctionedAmount != null ? (
                                                <p className="track-outcome-amount">
                                                    Sanctioned Amount:&nbsp;
                                                    <strong>{formatCurrency(detailedData.sanctionedAmount)}</strong>
                                                </p>
                                            ) : (
                                                <p className="track-outcome-note">
                                                    Disbursement amount will be communicated separately.
                                                </p>
                                            )}
                                        </div>
                                    </div>
                                )}

                                {/* REJECTED: reason + date + reapply date */}
                                {detailedData.applicationStatus === 'REJECTED' && (() => {
                                    const rejEntry = detailedData.history
                                        ?.slice()
                                        .reverse()
                                        .find(e => e.action === 'REJECT');
                                    return (
                                        <div className="track-outcome-panel track-outcome-rejected">
                                            <div className="track-outcome-icon">&#10007;</div>
                                            <div className="track-outcome-body">
                                                <p className="track-outcome-title">Application Rejected</p>
                                                {rejEntry?.remarks && (
                                                    <p className="track-outcome-reason">
                                                        <span className="track-outcome-label">Reason:</span>&nbsp;
                                                        {rejEntry.remarks}
                                                    </p>
                                                )}
                                                {rejEntry?.performedAt && (
                                                    <p className="track-outcome-meta">
                                                        <span className="track-outcome-label">Rejected On:</span>&nbsp;
                                                        {formatDate(rejEntry.performedAt)}
                                                    </p>
                                                )}
                                                {detailedData.reapplyAfter && (
                                                    <p className="track-outcome-meta track-reapply">
                                                        <span className="track-outcome-label">Reapply After:</span>&nbsp;
                                                        {formatDateOnly(detailedData.reapplyAfter)}
                                                    </p>
                                                )}
                                            </div>
                                        </div>
                                    );
                                })()}

                                {detailedData.history && detailedData.history.length > 0 ? (
                                    <div className="track-history">
                                        <h3 className="track-history-title">
                                            Verification History
                                        </h3>
                                        <div className="track-history-table-wrap">
                                            <table className="track-history-table">
                                                <thead>
                                                    <tr>
                                                        <th>Stage</th>
                                                        <th>Action</th>
                                                        <th>Officer</th>
                                                        <th>Date &amp; Time</th>
                                                        <th>Remarks</th>
                                                    </tr>
                                                </thead>
                                                <tbody>
                                                    {detailedData.history.map((entry, idx) => (
                                                        <tr key={idx}>
                                                            <td>
                                                                <span className={`stage-badge stage-${entry.stage?.toLowerCase()}`}>
                                                                    {entry.stage}
                                                                </span>
                                                            </td>
                                                            <td>
                                                                <span className={`action-badge action-${entry.action?.toLowerCase()}`}>
                                                                    {entry.action}
                                                                </span>
                                                            </td>
                                                            <td>{entry.performedBy || '—'}</td>
                                                            <td>{formatDate(entry.performedAt)}</td>
                                                            <td className="track-history-remarks">
                                                                {entry.remarks || '—'}
                                                            </td>
                                                        </tr>
                                                    ))}
                                                </tbody>
                                            </table>
                                        </div>
                                    </div>
                                ) : (
                                    <div className="track-history">
                                        <p className="track-history-empty">
                                            No verification actions have been recorded yet.
                                            Your application is awaiting field officer assignment.
                                        </p>
                                    </div>
                                )}

                            </div>
                        )}


                        {/* Help Information */}
                        <div className="track-help">
                            <h3>Where can I find my Tracking Reference?</h3>
                            <p>
                                Your Tracking Reference (starting with <code>DSGP-</code>) is
                                displayed on each application in your <strong>My Applications</strong> page.
                                You can copy and use it here anytime without signing in to see high-level
                                status updates. For full verification details, please sign in first.
                            </p>
                        </div>

                    </div>
                </div>
            </section>


            {/* Status Information */}
            <section className="track-info-section">
                <div className="track-container">

                    <div className="track-section-header">
                        <h2>Application Process</h2>
                        <p>
                            Your application generally moves through
                            the following stages.
                        </p>
                    </div>

                    <div className="track-status-grid">

                        <div className="track-status-card">
                            <div className="track-status-number">01</div>
                            <h3>Submitted</h3>
                            <p>
                                Your application has been successfully
                                submitted and is awaiting field officer review.
                            </p>
                        </div>

                        <div className="track-status-card">
                            <div className="track-status-number">02</div>
                            <h3>Under Review</h3>
                            <p>
                                A Field Officer is reviewing your submitted
                                information and documents on the ground.
                            </p>
                        </div>

                        <div className="track-status-card">
                            <div className="track-status-number">03</div>
                            <h3>Approved</h3>
                            <p>
                                Your application has been approved
                                after successful multi-level verification.
                            </p>
                        </div>

                        <div className="track-status-card">
                            <div className="track-status-number">04</div>
                            <h3>Completed</h3>
                            <p>
                                The application process has been completed
                                and assistance can be processed.
                            </p>
                        </div>

                    </div>

                </div>
            </section>

        </div>
    );
}

export default TrackApplication;
