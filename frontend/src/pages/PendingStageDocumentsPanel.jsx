import { useEffect, useState } from 'react';
import { API_BASE_URL, authFetch } from '../services/api';
import { getPendingStageDocsViewState } from '../utils/notificationState';

/**
 * Displays unverified Stage 2 and Stage 3 disbursement compliance documents
 * awaiting Finance Approver review. Shows strictly non-PII operational fields.
 */
function PendingStageDocumentsPanel({ onSelectApplication }) {
    const [items, setItems] = useState([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState('');
    const [selectionNotice, setSelectionNotice] = useState('');

    useEffect(() => {
        let cancelled = false;

        const loadPending = async () => {
            setLoading(true);
            setError('');
            try {
                const response = await authFetch(
                    `${API_BASE_URL}/disbursements/stages/pending-documents`,
                    {},
                    'officer'
                );
                if (!response.ok) {
                    throw new Error(`Failed to load pending stage documents (HTTP ${response.status}).`);
                }
                const data = await response.json();
                if (!cancelled) {
                    setItems(Array.isArray(data) ? data : []);
                }
            } catch (err) {
                if (!cancelled) {
                    setError(err.message || 'Unable to load pending stage documents.');
                }
            } finally {
                if (!cancelled) {
                    setLoading(false);
                }
            }
        };

        loadPending();
        return () => {
            cancelled = true;
        };
    }, []);

    const viewState = getPendingStageDocsViewState({ loading, error, items });

    return (
        <section
            style={{
                background: '#ffffff',
                border: '1px solid #e2e8f0',
                borderRadius: '10px',
                padding: '18px 20px',
                marginTop: '20px'
            }}
        >
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: '12px' }}>
                <h2 style={{ margin: 0, fontSize: '1.1rem', color: '#1e293b' }}>
                    Pending Stage Documents ({viewState.count})
                </h2>
                <span style={{ fontSize: '0.82rem', color: '#64748b' }}>
                    Unverified Stage 2 &amp; Stage 3 submissions
                </span>
            </div>

            {selectionNotice && (
                <p style={{ color: '#92400e', background: '#fef3c7', padding: '8px 10px', borderRadius: '6px', margin: '0 0 10px 0', fontSize: '0.85rem' }}>
                    {selectionNotice}
                </p>
            )}

            {viewState.mode === 'loading' && <p style={{ color: '#64748b', margin: 0 }}>Loading pending stage documents...</p>}
            {viewState.mode === 'error' && <p style={{ color: '#b91c1c', margin: 0 }}>{viewState.message}</p>}
            {viewState.mode === 'empty' && (
                <p style={{ color: '#64748b', margin: 0 }}>
                    No unverified Stage 2 or Stage 3 documents are awaiting review.
                </p>
            )}

            {viewState.mode === 'ready' && (
                <div style={{ overflowX: 'auto' }}>
                    <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: '0.9rem' }}>
                        <thead>
                            <tr style={{ borderBottom: '1px solid #e2e8f0', textAlign: 'left', color: '#475569' }}>
                                <th style={{ padding: '8px' }}>Application</th>
                                <th style={{ padding: '8px' }}>Scheme</th>
                                <th style={{ padding: '8px' }}>Stage</th>
                                <th style={{ padding: '8px' }}>Document Type</th>
                                <th style={{ padding: '8px' }}>Uploaded</th>
                                <th style={{ padding: '8px' }}>Action</th>
                            </tr>
                        </thead>
                        <tbody>
                            {items.map((item) => (
                                <tr key={item.documentId} style={{ borderBottom: '1px solid #f1f5f9' }}>
                                    <td style={{ padding: '8px', fontWeight: 600 }}>#{item.applicationId}</td>
                                    <td style={{ padding: '8px' }}>{item.schemeName || '—'}</td>
                                    <td style={{ padding: '8px' }}>Stage {item.stageNumber}</td>
                                    <td style={{ padding: '8px' }}>{item.documentType}</td>
                                    <td style={{ padding: '8px' }}>
                                        {item.uploadedAt ? new Date(item.uploadedAt).toLocaleDateString('en-IN') : '—'}
                                    </td>
                                    <td style={{ padding: '8px' }}>
                                        <button
                                            type="button"
                                            onClick={() => {
                                                setSelectionNotice('');
                                                const found = onSelectApplication ? onSelectApplication(item.applicationId) : false;
                                                if (found === false) {
                                                    setSelectionNotice(
                                                        `Application #${item.applicationId} is not currently loaded in your dashboard list. Refresh applications or adjust filters to review Stage ${item.stageNumber}.`
                                                    );
                                                }
                                            }}
                                            style={{
                                                padding: '5px 10px',
                                                borderRadius: '6px',
                                                border: '1px solid #1d4ed8',
                                                background: '#eff6ff',
                                                color: '#1d4ed8',
                                                cursor: 'pointer',
                                                fontSize: '0.82rem'
                                            }}
                                        >
                                            Review Stage
                                        </button>
                                    </td>
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </div>
            )}
        </section>
    );
}

export default PendingStageDocumentsPanel;
