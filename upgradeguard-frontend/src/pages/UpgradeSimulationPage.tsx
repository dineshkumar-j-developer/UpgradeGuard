import { useEffect, useMemo, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { api, ApiClientError } from '../api/client';
import {
  Badge,
  Button,
  Card,
  CardBody,
  CardHeader,
  DataTable,
  DataTableContainer,
  EmptyState,
  ErrorBanner,
  ErrorState,
  LoadingState,
  PageHeader,
  SuccessBanner,
  type BadgeTone,
} from '../components/ui';
import type { SnapshotDetailDto, UpgradeCandidateDto } from '../types/api';

function updateTypeTone(updateType: UpgradeCandidateDto['updateType']): BadgeTone {
  switch (updateType) {
    case 'MAJOR':
      return 'danger';
    case 'MINOR':
      return 'warning';
    case 'PATCH':
      return 'success';
    default:
      return 'unknown';
  }
}

function snapshotTone(status: string): BadgeTone {
  if (status === 'COMPLETED') return 'success';
  if (status === 'PARTIAL') return 'warning';
  if (status === 'FAILED') return 'danger';
  return 'unknown';
}

function candidateKey(c: UpgradeCandidateDto): string {
  return `${c.moduleSourceFile ?? ''}|${c.groupId}:${c.artifactId}:${c.classifier ?? ''}|${c.currentVersion}->${c.candidateVersion}`;
}

export function UpgradeSimulationPage() {
  const { analysisId = '' } = useParams();
  const [searchParams] = useSearchParams();
  const repositoryId = searchParams.get('repositoryId');

  const [candidates, setCandidates] = useState<UpgradeCandidateDto[]>([]);
  const [diagnostics, setDiagnostics] = useState<string[]>([]);
  const [snapshotMeta, setSnapshotMeta] = useState<SnapshotDetailDto | null>(null);
  const [selectedKeys, setSelectedKeys] = useState<Set<string>>(new Set());

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [discovering, setDiscovering] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [discoverError, setDiscoverError] = useState<string | null>(null);
  const [reloadToken, setReloadToken] = useState(0);

  useEffect(() => {
    if (!analysisId) return;
    let active = true;

    Promise.all([
      api.getAnalysisUpgradeCandidates(analysisId),
      repositoryId ? api.getSnapshotDetail(repositoryId, analysisId).catch(() => null) : Promise.resolve(null),
    ])
      .then(([candRes, detailRes]) => {
        if (!active) return;
        setCandidates(candRes.candidates ?? []);
        setDiagnostics(candRes.diagnostics ?? []);
        setSnapshotMeta(detailRes);
        setError(null);
      })
      .catch((err) => {
        if (!active) return;
        setError(err instanceof ApiClientError ? err.message : 'Failed to load upgrade candidates.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [analysisId, reloadToken, repositoryId]);

  const handleDiscover = async () => {
    if (!analysisId || discovering) return;
    setDiscovering(true);
    setDiscoverError(null);
    setNotice(null);
    try {
      const res = await api.discoverAnalysisUpgradeCandidates(analysisId);
      setCandidates(res.candidates ?? []);
      setDiagnostics(res.diagnostics ?? []);
      setSelectedKeys(new Set());
      setNotice(
        `Discovered ${res.candidates.length} upgrade candidate(s)` +
          (res.diagnostics.length > 0 ? ` with ${res.diagnostics.length} diagnostic(s).` : '.'),
      );
    } catch (err) {
      setDiscoverError(
        err instanceof ApiClientError ? err.message : 'Failed to discover upgrade candidates.',
      );
    } finally {
      setDiscovering(false);
    }
  };

  const toggleCandidate = (key: string) => {
    setSelectedKeys((prev) => {
      const next = new Set(prev);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });
  };

  const selectedCandidates = useMemo(
    () => candidates.filter((c) => selectedKeys.has(candidateKey(c))),
    [candidates, selectedKeys],
  );

  const selectedBreakdown = useMemo(() => {
    let major = 0;
    let minor = 0;
    let patch = 0;
    for (const c of selectedCandidates) {
      if (c.updateType === 'MAJOR') major += 1;
      else if (c.updateType === 'MINOR') minor += 1;
      else if (c.updateType === 'PATCH') patch += 1;
    }
    return { major, minor, patch };
  }, [selectedCandidates]);

  const query = repositoryId ? `?repositoryId=${encodeURIComponent(repositoryId)}` : '';
  const graphHref = `/analyses/${encodeURIComponent(analysisId)}/dependencies${query}`;
  const compareHref = `/analyses/${encodeURIComponent(analysisId)}/compare${query}`;
  const impactHref = `/analyses/${encodeURIComponent(analysisId)}/impact${query}`;
  const detailHref = `/analyses/${encodeURIComponent(analysisId)}${query}`;

  const handleRetry = () => {
    setLoading(true);
    setError(null);
    setReloadToken((n) => n + 1);
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-5)' }}>
      <PageHeader
        title="Upgrade Simulation & Validation"
        eyebrow={
          <div style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap' }}>
            <Link to="/projects">← Back to Projects</Link>
            <Link to={detailHref}>Analysis Detail</Link>
            <Link to={graphHref}>Dependency Graph</Link>
            <Link to={compareHref}>Compare Snapshots</Link>
            <Link to={impactHref}>Impact &amp; Risk</Link>
          </div>
        }
        subtitle={`Baseline snapshot ${analysisId || '—'}`}
        actions={
          <Button
            variant="primary"
            size="sm"
            disabled={discovering || loading || !analysisId}
            onClick={() => void handleDiscover()}
          >
            {discovering ? 'Discovering...' : 'Discover Upgrade Candidates'}
          </Button>
        }
      />

      {notice && <SuccessBanner message={notice} onDismiss={() => setNotice(null)} />}
      {discoverError && <ErrorBanner message={discoverError} onDismiss={() => setDiscoverError(null)} />}

      {snapshotMeta && (
        <div className="ug-summary-grid" aria-label="Baseline snapshot context">
          <div className="ug-summary-card">
            <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
              Baseline Status
            </div>
            <div style={{ marginTop: '0.35rem', display: 'flex', gap: '0.4rem', flexWrap: 'wrap' }}>
              <Badge tone={snapshotTone(snapshotMeta.status)}>{snapshotMeta.status}</Badge>
              <Badge tone={snapshotMeta.complete ? 'success' : 'warning'}>
                {snapshotMeta.complete ? 'Complete' : 'Incomplete'}
              </Badge>
            </div>
          </div>
          <div className="ug-summary-card">
            <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
              Context Key
            </div>
            <div style={{ marginTop: '0.35rem' }}>
              <code>{snapshotMeta.contextKey}</code>
            </div>
          </div>
          <div className="ug-summary-card">
            <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
              Commit SHA
            </div>
            <div style={{ marginTop: '0.35rem' }}>
              <code>{snapshotMeta.commitSha ?? '—'}</code>
            </div>
          </div>
          <div className="ug-summary-card">
            <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
              Selected Upgrades
            </div>
            <div data-testid="selected-count" className="ug-summary-value" style={{ fontSize: '1.35rem' }}>
              {selectedCandidates.length}
            </div>
            <div style={{ fontSize: '0.75rem', color: 'var(--ug-text-secondary)' }}>
              {selectedBreakdown.major} major · {selectedBreakdown.minor} minor · {selectedBreakdown.patch} patch
            </div>
          </div>
        </div>
      )}

      {loading && <LoadingState message="Loading upgrade candidates..." />}
      {!loading && error && <ErrorState message={error} onRetry={handleRetry} />}

      {!loading && !error && (
        <>
          <Card>
            <CardHeader>
              <h2>Available Upgrade Candidates</h2>
              <div style={{ display: 'flex', gap: '0.4rem', flexWrap: 'wrap' }}>
                <Badge tone="neutral">{candidates.length} candidate(s)</Badge>
                {candidates.length > 0 && (
                  <>
                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => setSelectedKeys(new Set(candidates.map(candidateKey)))}
                    >
                      Select All
                    </Button>
                    <Button variant="ghost" size="sm" onClick={() => setSelectedKeys(new Set())}>
                      Clear Selection
                    </Button>
                  </>
                )}
              </div>
            </CardHeader>
            <CardBody>
              {candidates.length === 0 ? (
                <EmptyState
                  title="No upgrade candidates persisted yet"
                  description="Run Discover Upgrade Candidates to query Maven metadata for newer stable versions."
                  action={
                    <Button
                      variant="primary"
                      size="sm"
                      disabled={discovering}
                      onClick={() => void handleDiscover()}
                    >
                      {discovering ? 'Discovering...' : 'Discover Upgrade Candidates'}
                    </Button>
                  }
                />
              ) : (
                <DataTableContainer>
                  <DataTable>
                    <thead>
                      <tr>
                        <th>Select</th>
                        <th>Dependency</th>
                        <th>Module</th>
                        <th>Version Change</th>
                        <th>Type</th>
                        <th>Rationale</th>
                      </tr>
                    </thead>
                    <tbody>
                      {candidates.map((c) => {
                        const key = candidateKey(c);
                        const checked = selectedKeys.has(key);
                        const label = `${c.groupId}:${c.artifactId} ${c.currentVersion} to ${c.candidateVersion}`;
                        return (
                          <tr key={key} style={{ background: checked ? 'var(--ug-primary-50)' : undefined }}>
                            <td>
                              <input
                                type="checkbox"
                                aria-label={`Select ${label}`}
                                checked={checked}
                                onChange={() => toggleCandidate(key)}
                              />
                            </td>
                            <td style={{ fontWeight: 600 }}>
                              {c.groupId}:{c.artifactId}
                            </td>
                            <td>
                              <code>{c.moduleSourceFile ?? '—'}</code>
                            </td>
                            <td>
                              <code>
                                {c.currentVersion} → {c.candidateVersion}
                              </code>
                            </td>
                            <td>
                              <Badge tone={updateTypeTone(c.updateType)}>{c.updateType}</Badge>
                            </td>
                            <td style={{ fontSize: '0.825rem', color: 'var(--ug-text-secondary)' }}>
                              {c.rationale}
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </DataTable>
                </DataTableContainer>
              )}
            </CardBody>
          </Card>

          <div className="ug-compare-identities">
            <Card>
              <CardHeader>
                <h2>Simulation Execution</h2>
                <Badge tone="unknown">UNAVAILABLE</Badge>
              </CardHeader>
              <CardBody style={{ display: 'flex', flexDirection: 'column', gap: '0.75rem', fontSize: '0.875rem' }}>
                <p style={{ color: 'var(--ug-text-secondary)' }}>
                  Snapshot-scoped simulation (<code>POST /api/v1/analyses/{'{analysisId}'}/simulate</code>) is not yet
                  implemented in the backend. The existing <code>POST /api/upgrades/simulate</code> endpoint is a
                  stateless legacy endpoint requiring raw <code>buildFiles</code> or <code>repositoryUrl</code>.
                </p>
                <div>
                  <Button variant="secondary" disabled>
                    Run Simulation ({selectedCandidates.length} selected)
                  </Button>
                </div>
              </CardBody>
            </Card>

            <Card>
              <CardHeader>
                <h2>Isolated Build Validation (ADR-006)</h2>
                <Badge tone="unknown">DISABLED / BLOCKED</Badge>
              </CardHeader>
              <CardBody style={{ display: 'flex', flexDirection: 'column', gap: '0.75rem', fontSize: '0.875rem' }}>
                <p style={{ color: 'var(--ug-text-secondary)' }}>
                  Untrusted Maven build validation remains disabled (<code>upgradeguard.validation.enabled: false</code>)
                  until Docker worker isolation threat tests pass (ADR-006). Validation is never reported as passed
                  without isolated execution.
                </p>
                <div>
                  <Button variant="secondary" disabled>
                    Validation Disabled (Security Gate)
                  </Button>
                </div>
              </CardBody>
            </Card>
          </div>

          {diagnostics.length > 0 && (
            <Card>
              <CardHeader>
                <h2>Discovery Diagnostics</h2>
                <Badge tone="warning">{diagnostics.length}</Badge>
              </CardHeader>
              <CardBody style={{ fontSize: '0.85rem' }}>
                <ul style={{ margin: 0, paddingLeft: '1.25rem' }}>
                  {diagnostics.map((d, idx) => (
                    <li key={idx} style={{ wordBreak: 'break-word' }}>
                      {d}
                    </li>
                  ))}
                </ul>
              </CardBody>
            </Card>
          )}
        </>
      )}
    </div>
  );
}
