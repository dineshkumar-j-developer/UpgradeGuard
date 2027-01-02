import { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, ApiClientError } from '../api/client';
import { DependencyDiffView } from '../components/comparison/DependencyDiffView';
import {
  Badge,
  Button,
  Card,
  CardBody,
  EmptyState,
  ErrorState,
  Input,
  LoadingState,
  PageHeader,
  Select,
  type BadgeTone,
} from '../components/ui';
import type { DependencyDiffResponseDto, PaginationMeta, SnapshotSummaryDto } from '../types/api';

const PAGE_SIZE = 50;

function statusTone(status: string): BadgeTone {
  if (status === 'COMPLETED') return 'success';
  if (status === 'PARTIAL') return 'warning';
  if (status === 'FAILED') return 'danger';
  return 'unknown';
}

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
  const impactHref = repositoryId
    ? `/analyses/${encodeURIComponent(analysisId)}/impact?repositoryId=${encodeURIComponent(repositoryId)}`
    : `/analyses/${encodeURIComponent(analysisId)}/impact`;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-5)' }}>
      <PageHeader
        title="Dependency Comparison"
        eyebrow={
          <div style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap' }}>
            <Link to="/projects">← Back to Projects</Link>
            {analysisId && <Link to={graphHref}>View Baseline Graph</Link>}
            {analysisId && <Link to={impactHref}>Impact &amp; Risk</Link>}
          </div>
        }
        subtitle="Compare added, removed, and changed dependencies between two persisted Maven snapshots."
      />

      <div className="ug-compare-identities" aria-label="Compared snapshot identities">
        <Card>
          <CardBody style={{ display: 'flex', flexDirection: 'column', gap: '0.4rem' }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '0.5rem' }}>
              <Badge tone="neutral">Baseline Snapshot</Badge>
              {diff && <Badge tone={statusTone(diff.baselineStatus)}>{diff.baselineStatus}</Badge>}
            </div>
            <code style={{ wordBreak: 'break-all' }}>{analysisId || '—'}</code>
          </CardBody>
        </Card>
        <Card>
          <CardBody style={{ display: 'flex', flexDirection: 'column', gap: '0.4rem' }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '0.5rem' }}>
              <Badge tone="primary">Candidate Snapshot</Badge>
              {diff && <Badge tone={statusTone(diff.candidateStatus)}>{diff.candidateStatus}</Badge>}
            </div>
            <code style={{ wordBreak: 'break-all' }}>{diff?.candidateAnalysisId ?? (compareToParam || 'Not selected')}</code>
          </CardBody>
        </Card>
      </div>

      <Card>
        <CardBody>
          <form onSubmit={handleSubmit} className="ug-compare-form">
            {snapshots.length > 0 ? (
              <>
                <div style={{ minWidth: '240px', flex: 1 }}>
                  <Select
                    id="baseline-select"
                    label="Baseline"
                    value={analysisId}
                    onChange={(e) => navigateToComparison(e.target.value, compareToParam)}
                  >
                    {snapshots.map((s) => (
                      <option key={s.id} value={s.id}>
                        {s.status} — {s.moduleCount}m / {s.nodeCount}n ({new Date(s.createdAt).toLocaleString()})
                      </option>
                    ))}
                  </Select>
                </div>

                <div style={{ minWidth: '240px', flex: 1 }}>
                  <Select
                    id="candidate-select"
                    label="Compare to"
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
                  </Select>
                </div>
              </>
            ) : (
              <>
                <div style={{ minWidth: '260px', flex: 1 }}>
                  <Input
                    id="candidate-uuid"
                    label="Compare to snapshot ID"
                    type="text"
                    placeholder="Candidate snapshot UUID"
                    value={candidateInput}
                    onChange={(e) => setCandidateInput(e.target.value)}
                  />
                </div>
                <Button variant="primary" type="submit">
                  Compare
                </Button>
              </>
            )}

            {compareToParam && (
              <Button variant="secondary" onClick={() => navigateToComparison(compareToParam, analysisId)}>
                Swap
              </Button>
            )}
          </form>
        </CardBody>
      </Card>

      {!compareToParam && !loading && !error && (
        <EmptyState
          title="Select a candidate snapshot"
          description="Select or enter a second analysis snapshot to compare dependencies."
        />
      )}

      {loading && <LoadingState message="Comparing dependency snapshots..." />}

      {!loading && error && (
        <ErrorState message={error} onRetry={compareToParam ? handleRetry : undefined} />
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
