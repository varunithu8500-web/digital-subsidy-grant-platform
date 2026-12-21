const DEFAULT_API_BASE_URL = 'http://localhost:8080/api/v1';

export const normalizeApiBaseUrl = (rawUrl) => {
    const trimmed = typeof rawUrl === 'string' ? rawUrl.trim() : '';
    if (!trimmed) {
        return DEFAULT_API_BASE_URL;
    }
    const withoutTrailingSlashes = trimmed.replace(/\/+$/, '');
    if (!withoutTrailingSlashes) {
        return DEFAULT_API_BASE_URL;
    }
    return withoutTrailingSlashes.replace(/(\/api\/v1)+$/i, '/api/v1');
};

export const API_BASE_URL = normalizeApiBaseUrl(import.meta.env.VITE_API_BASE_URL);

// ============================================================
// JWT SESSION STORAGE & AUTH FETCH HELPERS (Stage 1D-3A)
// ============================================================

const BENEFICIARY_KEYS = [
    'isLoggedIn',
    'beneficiaryId',
    'beneficiaryName',
    'beneficiaryToken',
    'beneficiaryTokenExpiresAt'
];

const OFFICER_KEYS = [
    'officerLoggedIn',
    'officerId',
    'officerUsername',
    'officerName',
    'officerRole',
    'officerDistrict',
    'officerToken',
    'officerTokenExpiresAt'
];

const PUBLIC_AUTH_PATH_PATTERN = /\/auth\//i;

const computeExpiryTimestamp = (expiresInSeconds) => {
    const seconds = Number(expiresInSeconds);
    if (!Number.isFinite(seconds) || seconds <= 0) {
        return null;
    }
    return String(Date.now() + seconds * 1000);
};

export const setBeneficiaryToken = (token, expiresInSeconds) => {
    if (!token || typeof token !== 'string') {
        return;
    }
    sessionStorage.setItem('beneficiaryToken', token);
    const expiresAt = computeExpiryTimestamp(expiresInSeconds);
    if (expiresAt) {
        sessionStorage.setItem('beneficiaryTokenExpiresAt', expiresAt);
    } else {
        sessionStorage.removeItem('beneficiaryTokenExpiresAt');
    }
};

export const getBeneficiaryToken = () =>
    sessionStorage.getItem('beneficiaryToken') || '';

export const getBeneficiaryTokenExpiresAt = () => {
    const raw = sessionStorage.getItem('beneficiaryTokenExpiresAt');
    const parsed = raw ? Number(raw) : NaN;
    return Number.isFinite(parsed) ? parsed : null;
};

export const clearBeneficiarySession = () => {
    BENEFICIARY_KEYS.forEach((key) => sessionStorage.removeItem(key));
};

export const setOfficerToken = (token, expiresInSeconds) => {
    if (!token || typeof token !== 'string') {
        return;
    }
    sessionStorage.setItem('officerToken', token);
    const expiresAt = computeExpiryTimestamp(expiresInSeconds);
    if (expiresAt) {
        sessionStorage.setItem('officerTokenExpiresAt', expiresAt);
    } else {
        sessionStorage.removeItem('officerTokenExpiresAt');
    }
};

export const getOfficerToken = () =>
    sessionStorage.getItem('officerToken') || '';

export const getOfficerTokenExpiresAt = () => {
    const raw = sessionStorage.getItem('officerTokenExpiresAt');
    const parsed = raw ? Number(raw) : NaN;
    return Number.isFinite(parsed) ? parsed : null;
};

export const clearOfficerSession = () => {
    OFFICER_KEYS.forEach((key) => sessionStorage.removeItem(key));
};

const getTokenForSession = (sessionType) => {
    if (sessionType === 'officer') {
        return getOfficerToken();
    }
    if (sessionType === 'beneficiary') {
        return getBeneficiaryToken();
    }
    return '';
};

const clearSessionByType = (sessionType) => {
    if (sessionType === 'officer') {
        clearOfficerSession();
    } else if (sessionType === 'beneficiary') {
        clearBeneficiarySession();
    }
};

const handleUnauthorizedSession = (url, sessionType) => {
    if (!sessionType || PUBLIC_AUTH_PATH_PATTERN.test(String(url || ''))) {
        return;
    }

    const hadToken = Boolean(getTokenForSession(sessionType));
    const isMarkedLoggedIn = sessionType === 'officer'
        ? sessionStorage.getItem('officerLoggedIn') === 'true'
        : sessionStorage.getItem('isLoggedIn') === 'true';

    if (!hadToken && !isMarkedLoggedIn) {
        return;
    }

    clearSessionByType(sessionType);

    if (typeof window !== 'undefined') {
        window.dispatchEvent(
            new CustomEvent('dsgp:auth-expired', { detail: { sessionType } })
        );

        const loginPath = sessionType === 'officer' ? '/officer/login' : '/login';
        if (window.location.pathname !== loginPath) {
            window.location.assign(loginPath);
        }
    }
};

/**
 * Authenticated fetch wrapper that attaches Authorization: Bearer <token>
 * for the specified sessionType ('beneficiary' | 'officer').
 *
 * Preserves browser-generated multipart boundaries when body is FormData.
 * Clears only the matching session and redirects on 401 for protected endpoints.
 */
export const authFetch = async (url, options = {}, sessionType = 'beneficiary') => {
    const token = getTokenForSession(sessionType);
    const headers = new Headers(options.headers || {});

    if (token && !headers.has('Authorization')) {
        headers.set('Authorization', `Bearer ${token}`);
    }

    if (options.body instanceof FormData) {
        headers.delete('Content-Type');
    }

    const response = await fetch(url, {
        ...options,
        headers
    });

    if (response.status === 401) {
        handleUnauthorizedSession(url, sessionType);
    }

    return response;
};

/**
 * Downloads or previews a protected file endpoint using Authorization: Bearer.
 * Uses Blob + object URL so authenticated downloads work without exposing tokens
 * in query strings or relying on raw <a href> / window.open requests.
 */
export const downloadProtectedFile = async (
    url,
    {
        sessionType = 'beneficiary',
        fallbackFileName = 'document',
        openInNewTab = false
    } = {}
) => {
    const previewWindow = openInNewTab ? window.open('', '_blank') : null;

    if (previewWindow) {
        try {
            previewWindow.opener = null;
        } catch {
            // Ignore cross-origin opener restriction if thrown
        }
    }

    try {
        const response = await authFetch(url, { method: 'GET' }, sessionType);

        if (!response.ok) {
            if (previewWindow) {
                previewWindow.close();
            }
            const errBody = await response.json().catch(() => ({}));
            throw new Error(
                errBody.message || `Unable to download file (HTTP ${response.status}).`
            );
        }

        const blob = await response.blob();
        const blobUrl = URL.createObjectURL(blob);

        if (openInNewTab) {
            if (previewWindow && !previewWindow.closed) {
                previewWindow.location.href = blobUrl;
            } else {
                const opened = window.open(blobUrl, '_blank', 'noopener,noreferrer');
                if (!opened) {
                    const link = document.createElement('a');
                    link.href = blobUrl;
                    link.download = fallbackFileName;
                    document.body.appendChild(link);
                    link.click();
                    link.remove();
                }
            }
            setTimeout(() => URL.revokeObjectURL(blobUrl), 60_000);
            return;
        }

        const link = document.createElement('a');
        link.href = blobUrl;
        link.download = fallbackFileName;
        document.body.appendChild(link);
        link.click();
        link.remove();
        URL.revokeObjectURL(blobUrl);
    } catch (err) {
        if (previewWindow && !previewWindow.closed) {
            previewWindow.close();
        }
        throw err;
    }
};


// ============================================================
// SCHEMES
// ============================================================

export const getAllSchemes = async () => {
    const response = await fetch(`${API_BASE_URL}/schemes`);

    if (!response.ok) {
        throw new Error(`Failed to fetch schemes. Status: ${response.status}`);
    }

    return await response.json();
};


export const getSchemeById = async (schemeId) => {
    const response = await fetch(
        `${API_BASE_URL}/schemes/${schemeId}`
    );

    if (!response.ok) {
        throw new Error(`Failed to fetch scheme. Status: ${response.status}`);
    }

    return await response.json();
};


// ============================================================
// ELIGIBILITY
// ============================================================

export const checkEligibility = async (eligibilityData) => {
    const response = await authFetch(
        `${API_BASE_URL}/eligibility/check`,
        {
            method: 'POST',

            headers: {
                'Content-Type': 'application/json'
            },

            body: JSON.stringify(eligibilityData)
        },
        'beneficiary'
    );

    if (!response.ok) {
        throw new Error(
            `Eligibility check failed. Status: ${response.status}`
        );
    }

    return await response.json();
};


// ============================================================
// BENEFICIARY / REGISTRATION
// ============================================================

export const registerBeneficiary = async (beneficiaryData) => {
    const response = await fetch(
        `${API_BASE_URL}/beneficiaries`,
        {
            method: 'POST',

            headers: {
                'Content-Type': 'application/json'
            },

            body: JSON.stringify(beneficiaryData)
        }
    );

    const data = await response.json();

    if (!response.ok) {
        throw new Error(
            data.message || 'Beneficiary registration failed.'
        );
    }

    return data;
};


export const getBeneficiaryById = async (id) => {
    const response = await authFetch(
        `${API_BASE_URL}/beneficiaries/${id}`,
        {},
        'beneficiary'
    );

    if (!response.ok) {
        throw new Error(
            `Failed to fetch beneficiary. Status: ${response.status}`
        );
    }

    return await response.json();
};


export const getBeneficiaryByGovId = async (govId) => {
    const response = await authFetch(
        `${API_BASE_URL}/beneficiaries/gov-id/${govId}`,
        {},
        'beneficiary'
    );

    if (!response.ok) {
        throw new Error(
            `Failed to fetch beneficiary. Status: ${response.status}`
        );
    }

    return await response.json();
};


// ============================================================
// APPLICATIONS
// ============================================================

export const submitApplication = async (applicationData) => {
    const response = await authFetch(
        `${API_BASE_URL}/applications`,
        {
            method: 'POST',

            headers: {
                'Content-Type': 'application/json'
            },

            body: JSON.stringify(applicationData)
        },
        'beneficiary'
    );

    const data = await response.json();

    if (!response.ok) {
        throw new Error(
            data.message || 'Application submission failed.'
        );
    }

    return data;
};


export const getApplicationById = async (applicationId) => {
    const response = await authFetch(
        `${API_BASE_URL}/applications/${applicationId}`,
        {},
        'beneficiary'
    );

    if (!response.ok) {
        throw new Error(
            `Application not found. Status: ${response.status}`
        );
    }

    return await response.json();
};


// ============================================================
// DOCUMENTS
// ============================================================

/**
 * Uploads a single document file for a beneficiary.
 * Calls POST /beneficiaries/{beneficiaryId}/documents (multipart/form-data).
 *
 * @param {number} beneficiaryId  - the beneficiary's primary key
 * @param {File}   file           - the File object from an <input type="file">
 * @param {string} documentType   - one of AADHAAR | PAN | LAND_RECORD | INCOME_CERTIFICATE | PHOTO | OTHER
 * @param {string} [uploadedBy]   - optional username of the uploader
 * @returns {Promise<DocumentResponse>}
 */
export const uploadBeneficiaryDocument = async (
    beneficiaryId,
    file,
    documentType,
    uploadedBy = ''
) => {
    const form = new FormData();
    form.append('file', file);
    form.append('documentType', documentType);
    if (uploadedBy) form.append('uploadedBy', uploadedBy);

    const response = await authFetch(
        `${API_BASE_URL}/beneficiaries/${beneficiaryId}/documents`,
        { method: 'POST', body: form },
        'beneficiary'
    );

    const data = await response.json().catch(() => ({}));

    if (!response.ok) {
        throw new Error(
            data.message || `Document upload failed. Status: ${response.status}`
        );
    }

    return data;
};


/**
 * Returns all documents submitted for the beneficiary who owns the given application.
 * Calls GET /applications/{applicationId}/documents.
 * Used by the officer dashboard to review supporting documents.
 *
 * @param {number} applicationId
 * @returns {Promise<DocumentResponse[]>}
 */
export const getApplicationDocuments = async (applicationId) => {
    const response = await authFetch(
        `${API_BASE_URL}/applications/${applicationId}/documents`,
        {},
        'officer'
    );

    if (!response.ok) {
        throw new Error(
            `Failed to fetch documents for application ${applicationId}. Status: ${response.status}`
        );
    }

    return await response.json();
};


/**
 * Returns the URL to stream/download a specific document file.
 * Points to GET /beneficiaries/{beneficiaryId}/documents/{documentId}/download.
 * Open this URL in a new tab or use it as an anchor href so the browser
 * applies the Content-Disposition header set by the backend.
 *
 * @param {number} beneficiaryId
 * @param {number} documentId
 * @returns {string} absolute URL
 */
export const downloadDocumentUrl = (beneficiaryId, documentId) =>
    `${API_BASE_URL}/beneficiaries/${beneficiaryId}/documents/${documentId}/download`;


// ============================================================
// EMAIL OTP VERIFICATION  (beneficiary registration flow)
// ============================================================

/**
 * Submits the 6-digit OTP entered by the user to verify their email.
 * Calls POST /auth/verify-email.
 *
 * @param {string} email  - the email address used during registration
 * @param {string} otp    - the 6-digit code entered by the user
 * @returns {Promise<{ success: boolean, message: string }>}
 */
export const verifyRegistrationOtp = async (email, otp) => {
    const response = await fetch(
        `${API_BASE_URL}/auth/verify-email`,
        {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ email, otp })
        }
    );

    const data = await response.json().catch(() => ({}));

    // Return the body regardless of HTTP status so the caller
    // can display the exact server message (e.g. "OTP expired").
    return data;
};


/**
 * Requests a new OTP to be sent to the given email address.
 * Calls POST /auth/resend-email-otp.
 * Subject to a server-side cooldown (default 60 seconds).
 *
 * @param {string} email - the email address used during registration
 * @returns {Promise<{ success: boolean, message: string }>}
 */
export const resendRegistrationOtp = async (email) => {
    const response = await fetch(
        `${API_BASE_URL}/auth/resend-email-otp`,
        {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ email })
        }
    );

    const data = await response.json().catch(() => ({}));

    return data;
};


// ============================================================
// OFFICER OTP (officer login second factor)
// ============================================================

/**
 * Submits the 6-digit OTP entered by an officer to complete step-2 login.
 * Calls POST /auth/officer-verify-otp.
 *
 * @param {number} officerId - the officer's primary key (from step-1 response)
 * @param {string} otp       - the 6-digit code entered by the officer
 * @returns {Promise<{ success: boolean, message: string }>}
 */
export const verifyOfficerOtp = async (officerId, otp) => {
    const response = await fetch(
        `${API_BASE_URL}/auth/officer-verify-otp`,
        {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ officerId, otp })
        }
    );

    const data = await response.json().catch(() => ({}));

    return data;
};


/**
 * Requests a fresh OTP to be sent to the officer's registered email.
 * Calls POST /auth/officer-resend-otp.
 * The previous OTP is always invalidated before the new one is dispatched.
 *
 * @param {number} officerId - the officer's primary key
 * @returns {Promise<{ success: boolean, message: string }>}
 */
export const resendOfficerOtp = async (officerId) => {
    const response = await fetch(
        `${API_BASE_URL}/auth/officer-resend-otp`,
        {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ officerId })
        }
    );

    const data = await response.json().catch(() => ({}));

    return data;
};


// ============================================================
// BENEFICIARY PASSWORD RESET
// ============================================================

/**
 * Requests a 6-digit password reset OTP for a beneficiary email.
 * Calls POST /auth/forgot-password.
 * Always returns a generic success message on HTTP 200 to prevent account enumeration.
 *
 * @param {string} email
 * @returns {Promise<{ ok: boolean, status: number, data: { success?: boolean, message?: string } }>}
 */
export const requestPasswordReset = async (email) => {
    const response = await fetch(
        `${API_BASE_URL}/auth/forgot-password`,
        {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ email: String(email || '').trim() })
        }
    );

    const data = await response.json().catch(() => ({}));
    return { ok: response.ok, status: response.status, data };
};


/**
 * Verifies the password reset OTP and sets a new beneficiary password.
 * Calls POST /auth/reset-password.
 * On success, backend increments tokenVersion to revoke existing beneficiary JWTs.
 *
 * @param {string} email
 * @param {string} otp
 * @param {string} newPassword
 * @returns {Promise<{ ok: boolean, status: number, data: { success?: boolean, message?: string } }>}
 */
export const resetPassword = async (email, otp, newPassword) => {
    const response = await fetch(
        `${API_BASE_URL}/auth/reset-password`,
        {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                email: String(email || '').trim(),
                otp: String(otp || '').trim(),
                newPassword
            })
        }
    );

    const data = await response.json().catch(() => ({}));
    return { ok: response.ok, status: response.status, data };
};

