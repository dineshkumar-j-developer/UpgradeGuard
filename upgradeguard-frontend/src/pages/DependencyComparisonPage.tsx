import { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, ApiClientError } from '../api/client';
import { DependencyDiffView } from '../components/comparison/DependencyDiffView';
import type { DependencyDiffResponseDto, PaginationMeta, SnapshotSummaryDto } from '../types/api';

const PAGE_SIZE = 50;

export function DependencyComparisonPage() {
  const { analysisId = '' } = useParams();
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();

  const repositoryId = searchParams.get('repositoryId');
  const compareToParam = searchParams.get('compareTo') ?? '';

  const [snapshots, setSnapshots] = useState<SnapshotSummaryDto[]>([]);
  const [candidateInput, setCandidateInput] = useState(compareToParam);
  const [diff, setDiff] = useState<DependencyDiffResponseDto | null>(null);
  const [pagination, setPagination] = useState<PaginationMeta | null>(null);
  const [page, setPage] = useState(0);
  const [reloadToken, setReloadToken] = useState(0);
  const [loading, setLoading] = useState(Boolean(analysisId && compareToParam));
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!repositoryId) return;
    let active = true;
    api
      .listRepositorySnapshots(repositoryId)
      .then((list) => {
        if (active) setSnapshots(list);
      })
      .catch(() => {
        // Snapshot list enrichment is optional; manual UUID entry still works.
      });
    return () => {
      active = false;
    };
  }, [repositoryId]);

  useEffect(() => {
    if (!analysisId || !compareToParam) {
      return;
    }
    let active = true;
    api
      .getAnalysisDiff(analysisId, compareToParam, { page, size: PAGE_SIZE })
      .then((response) => {
        if (!active) return;
        setDiff(response.data);
        setPagination(response.pagination);
        setError(null);
      })
      .catch((err) => {
        if (!active) return;
        setDiff(null);
        setPagination(null);
        setError(err instanceof ApiClientError ? err.message : 'Failed to compare dependency snapshots.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [analysisId, compareToParam, page, reloadToken]);

  const navigateToComparison = (baselineId: string, candidateId: string) => {
    const params = new URLSearchParams();
    if (candidateId) {
      params.set('compareTo', candidateId);
    }
    if (repositoryId) {
      params.set('repositoryId', repositoryId);
    }
    const query = params.toString();
    setPage(0);
    setCandidateInput(candidateId);
    setDiff(null);
    setPagination(null);
    setError(null);
    if (baselineId && candidateId) {
      setLoading(true);
    }
    navigate(`/analyses/${encodeURIComponent(baselineId)}/compare${query ? `?${query}` : ''}`);
  };

  const handleSubmit = (event: FormEvent) => {
    event.preventDefault();
    const trimmed = candidateInput.trim();
    if (!trimmed) {
      setError('Select or enter a candidate snapshot ID to compare.');
      return;
    }
    navigateToComparison(analysisId, trimmed);
  };

  const handleRetry = () => {
    setLoading(true);
    setError(null);
    setReloadToken((n) => n + 1);
  };

  const graphHref = repositoryId
    ? `/analyses/${encodeURIComponent(analysisId)}/dependencies?repositoryId=${encodeURIComponent(repositoryId)}`
    : `/analyses/${encodeURIComponent(analysisId)}/dependencies`;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', flexWrap: 'wrap', gap: '0.5rem' }}>
        <div>
          <div style={{ display: 'flex', gap: '1rem', fontSize: '0.875rem' }}>
            <Link to="/projects" style={{ color: '#2563eb' }}>
              ← Back to Projects
            </Link>
            {analysisId && (
              <Link to={graphHref} style={{ color: '#2563eb' }}>
                View Baseline Graph
              </Link>
            )}
          </div>
          <h1 style={{ margin: '0.25rem 0 0' }}>Dependency Comparison</h1>
          <p style={{ margin: '0.25rem 0 0', fontSize: '0.875rem', color: '#475569' }}>
            Baseline: <code>{analysisId || '—'}</code>
            {diff && (
              <>
                {' '}
                (<strong>{diff.baselineStatus}</strong>) → Candidate: <code>{diff.candidateAnalysisId}</code> (
                <strong>{diff.candidateStatus}</strong>)
              </>
            )}
          </p>
        </div>
      </div>

      <form
        onSubmit={handleSubmit}
        style={{
          display: 'flex',
          flexWrap: 'wrap',
          gap: '0.5rem',
          alignItems: 'center',
          padding: '0.75rem 1rem',
          border: '1px solid #e2e8f0',
          borderRadius: '8px',
          background: '#f8fafc',
        }}
      >
        {snapshots.length > 0 ? (
          <>
            <label htmlFor="baseline-select" style={{ fontSize: '0.875rem', fontWeight: 500 }}>
              Baseline:
            </label>
            <select
              id="baseline-select"
              value={analysisId}
              onChange={(e) => navigateToComparison(e.target.value, compareToParam)}
            >
              {snapshots.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.status} — {s.moduleCount}m / {s.nodeCount}n ({new Date(s.createdAt).toLocaleString()})
                </option>
              ))}
            </select>

            <label htmlFor="candidate-select" style={{ fontSize: '0.875rem', fontWeight: 500 }}>
              Compare to:
            </label>
            <select
              id="candidate-select"
              value={candidateInput}
              onChange={(e) => {
                setCandidateInput(e.target.value);
                if (e.target.value) {
                  navigateToComparison(analysisId, e.target.value);
                }
              }}
            >
              <option value="">Select candidate snapshot...</option>
              {snapshots.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.status} — {s.moduleCount}m / {s.nodeCount}n ({new Date(s.createdAt).toLocaleString()})
                </option>
              ))}
            </select>
          </>
        ) : (
          <>
            <label htmlFor="candidate-uuid" style={{ fontSize: '0.875rem', fontWeight: 500 }}>
              Compare to snapshot ID:
            </label>
            <input
              id="candidate-uuid"
              type="text"
              placeholder="Candidate snapshot UUID"
              value={candidateInput}
              onChange={(e) => setCandidateInput(e.target.value)}
              style={{ minWidth: '280px', flex: 1 }}
            />
            <button type="submit">Compare</button>
          </>
        )}

        {compareToParam && (
          <button
            type="button"
            onClick={() => navigateToComparison(compareToParam, analysisId)}
          >
            Swap
          </button>
        )}
      </form>

      {!compareToParam && !loading && !error && (
        <div
          style={{
            padding: '2rem',
            border: '1px solid #e2e8f0',
            borderRadius: '8px',
            textAlign: 'center',
            color: '#475569',
          }}
        >
          Select or enter a second analysis snapshot to compare dependencies.
        </div>
      )}

      {loading && (
        <div role="status" style={{ padding: '1.5rem', border: '1px solid #e2e8f0', borderRadius: '8px' }}>
          Comparing dependency snapshots...
        </div>
      )}

      {!loading && error && (
        <div
          role="alert"
          style={{
            padding: '1rem',
            border: '1px solid #fca5a5',
            background: '#fef2f2',
            color: '#b91c1c',
            borderRadius: '8px',
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
          }}
        >
          <span>{error}</span>
          {compareToParam && (
            <button type="button" onClick={handleRetry}>
              Retry
            </button>
          )}
        </div>
      )}

      {!loading && !error && diff && (
        <DependencyDiffView
          diff={diff}
          pagination={pagination}
          onPageChange={(nextPage) => {
            setLoading(true);
            setError(null);
            setPage(nextPage);
          }}
        />
      )}
    </div>
  );
}
