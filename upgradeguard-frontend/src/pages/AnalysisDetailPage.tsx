import { useEffect, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { api, ApiClientError } from '../api/client';
import {
  Badge,
  Card,
  CardBody,
  CardHeader,
  DataTable,
  DataTableContainer,
  EmptyState,
  ErrorState,
  LoadingState,
  PageHeader,
  type BadgeTone,
} from '../components/ui';
import type { SnapshotDetailDto } from '../types/api';

function parseJsonArray(raw: string | null | undefined): string[] {
  if (!raw || raw.trim().length === 0) return [];
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed.map((item) => (typeof item === 'string' ? item : JSON.stringify(item)));
  } catch {
    return [raw];
  }
}

function statusTone(status: string): BadgeTone {
  if (status === 'COMPLETED') return 'success';
  if (status === 'PARTIAL') return 'warning';
  if (status === 'FAILED') return 'danger';
  return 'unknown';
}

export function AnalysisDetailPage() {
  const { analysisId = '' } = useParams();
  const [searchParams] = useSearchParams();
  const repositoryId = searchParams.get('repositoryId');

  const [detail, setDetail] = useState<SnapshotDetailDto | null>(null);
  const [loading, setLoading] = useState(Boolean(analysisId && repositoryId));
  const [error, setError] = useState<string | null>(null);
  const [reloadToken, setReloadToken] = useState(0);

  useEffect(() => {
    if (!analysisId || !repositoryId) {
      return;
    }
    let active = true;
    api
      .getSnapshotDetail(repositoryId, analysisId)
      .then((data) => {
        if (!active) return;
        setDetail(data);
        setError(null);
      })
      .catch((err) => {
        if (!active) return;
        setError(err instanceof ApiClientError ? err.message : 'Failed to load analysis details.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [analysisId, repositoryId, reloadToken]);

  const handleRetry = () => {
    setLoading(true);
    setError(null);
    setReloadToken((n) => n + 1);
  };

  const query = repositoryId ? `?repositoryId=${encodeURIComponent(repositoryId)}` : '';
  const diagnostics = detail ? parseJsonArray(detail.diagnosticsJson) : [];
  const totalNodes = detail ? detail.modules.reduce((sum, m) => sum + m.nodes.length, 0) : 0;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-5)' }}>
      <PageHeader
        title="Analysis Detail & Report"
        eyebrow={
          <div style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap' }}>
            <Link to="/analyses">← Back to Analysis History</Link>
            <Link to={`/analyses/${encodeURIComponent(analysisId)}/dependencies${query}`}>Dependency Graph</Link>
            <Link to={`/analyses/${encodeURIComponent(analysisId)}/compare${query}`}>Compare Snapshots</Link>
            <Link to={`/analyses/${encodeURIComponent(analysisId)}/impact${query}`}>Impact &amp; Risk</Link>
          </div>
        }
        subtitle={`Snapshot ${analysisId || '—'}`}
        actions={
          detail ? (
            <div style={{ display: 'flex', gap: '0.4rem', flexWrap: 'wrap' }}>
              <Badge tone={statusTone(detail.status)}>{detail.status}</Badge>
              <Badge tone={detail.complete ? 'success' : 'warning'}>
                {detail.complete ? 'Complete' : 'Incomplete'}
              </Badge>
            </div>
          ) : undefined
        }
      />

      {!repositoryId && (
        <EmptyState
          title="Repository context required"
          description="Open this snapshot from Analysis History or Projects so repository ownership can be verified."
          action={<Link to="/analyses">Go to Analysis History</Link>}
        />
      )}

      {repositoryId && loading && <LoadingState message="Loading analysis snapshot..." />}
      {repositoryId && !loading && error && <ErrorState message={error} onRetry={handleRetry} />}

      {detail && (
        <>
          {(!detail.complete || detail.status !== 'COMPLETED') && (
            <div
              role="status"
              className="ug-banner"
              style={{
                background: 'var(--ug-warning-50)',
                borderColor: 'var(--ug-warning-200)',
                color: 'var(--ug-warning-700)',
              }}
            >
              <span>
                This analysis snapshot is <strong>{detail.status}</strong> (
                {detail.complete ? 'complete' : 'incomplete'}). Review diagnostics and unresolved artifacts below before
                drawing conclusions.
              </span>
            </div>
          )}

          <div className="ug-summary-grid" aria-label="Snapshot metadata">
            <div className="ug-summary-card">
              <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
                Commit SHA
              </div>
              <div style={{ marginTop: '0.35rem' }}>
                <code>{detail.commitSha ?? '—'}</code>
              </div>
            </div>
            <div className="ug-summary-card">
              <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
                Context Key
              </div>
              <div style={{ marginTop: '0.35rem' }}>
                <code>{detail.contextKey}</code>
              </div>
            </div>
            <div className="ug-summary-card">
              <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
                Modules / Nodes
              </div>
              <div className="ug-summary-value" style={{ fontSize: '1.25rem' }}>
                {detail.modules.length} / {totalNodes}
              </div>
            </div>
            <div className="ug-summary-card">
              <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
                Created
              </div>
              <div style={{ marginTop: '0.35rem', fontSize: '0.875rem', fontWeight: 500 }}>
                {new Date(detail.createdAt).toLocaleString()}
              </div>
            </div>
          </div>

          <Card>
            <CardHeader>
              <h2>PDF Report</h2>
              <Badge tone="unknown">UNAVAILABLE</Badge>
            </CardHeader>
            <CardBody style={{ display: 'flex', flexDirection: 'column', gap: '0.5rem', fontSize: '0.875rem' }}>
              <p style={{ color: 'var(--ug-text-secondary)' }}>
                PDF report generation and download (<code>GET /api/v1/analyses/{'{analysisId}'}/report</code>) are not
                yet implemented in the backend. No report file is available for preview or download.
              </p>
            </CardBody>
          </Card>

          <Card>
            <CardHeader>
              <h2>Modules &amp; Findings</h2>
              <Badge tone="neutral">{detail.modules.length} module(s)</Badge>
            </CardHeader>
            <CardBody>
              {detail.modules.length === 0 ? (
                <EmptyState title="No modules recorded in this snapshot" />
              ) : (
                <DataTableContainer>
                  <DataTable>
                    <thead>
                      <tr>
                        <th>Source File</th>
                        <th>Coordinates</th>
                        <th>Nodes</th>
                        <th>Unresolved</th>
                        <th>Conflicts</th>
                        <th>Status</th>
                      </tr>
                    </thead>
                    <tbody>
                      {detail.modules.map((mod) => {
                        const unresolved = parseJsonArray(mod.unresolvedJson);
                        const conflicts = parseJsonArray(mod.conflictsJson);
                        return (
                          <tr key={mod.id}>
                            <td>
                              <code>{mod.sourceFile}</code>
                            </td>
                            <td>{mod.moduleCoordinates ?? '—'}</td>
                            <td>{mod.nodes.length}</td>
                            <td>
                              <Badge tone={unresolved.length > 0 ? 'danger' : 'neutral'}>
                                {unresolved.length}
                              </Badge>
                            </td>
                            <td>
                              <Badge tone={conflicts.length > 0 ? 'warning' : 'neutral'}>
                                {conflicts.length}
                              </Badge>
                            </td>
                            <td>
                              <Badge tone={mod.complete ? 'success' : 'warning'}>
                                {mod.complete ? 'Complete' : 'Incomplete'}
                              </Badge>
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

          <Card>
            <CardHeader>
              <h2>Diagnostics</h2>
              <Badge tone="neutral">{diagnostics.length}</Badge>
            </CardHeader>
            <CardBody style={{ fontSize: '0.875rem' }}>
              {diagnostics.length === 0 ? (
                <p style={{ color: 'var(--ug-text-muted)' }}>No snapshot-level diagnostics recorded.</p>
              ) : (
                <ul style={{ margin: 0, paddingLeft: '1.25rem' }}>
                  {diagnostics.map((item, idx) => (
                    <li key={idx} style={{ wordBreak: 'break-word' }}>
                      {item}
                    </li>
                  ))}
                </ul>
              )}
            </CardBody>
          </Card>
        </>
      )}
    </div>
  );
}
