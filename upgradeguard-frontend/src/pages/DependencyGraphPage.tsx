import { useEffect, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { api, ApiClientError } from '../api/client';
import { DependencyGraphView } from '../components/graph/DependencyGraphView';
import {
  Badge,
  Card,
  CardBody,
  CardHeader,
  EmptyState,
  ErrorState,
  LoadingState,
  PageHeader,
  type BadgeTone,
} from '../components/ui';
import type {
  DependencyGraphResponseDto,
  PaginationMeta,
  SnapshotDetailDto,
  UpgradeCandidateDto,
} from '../types/api';

const PAGE_SIZE = 50;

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
  return 'neutral';
}

export function DependencyGraphPage() {
  const { analysisId = '' } = useParams();
  const [searchParams] = useSearchParams();
  const repositoryId = searchParams.get('repositoryId');

  const [graph, setGraph] = useState<DependencyGraphResponseDto | null>(null);
  const [pagination, setPagination] = useState<PaginationMeta | null>(null);
  const [selectedModule, setSelectedModule] = useState('');
  const [page, setPage] = useState(0);
  const [reloadToken, setReloadToken] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [upgradeCandidates, setUpgradeCandidates] = useState<UpgradeCandidateDto[]>([]);
  const [snapshotMeta, setSnapshotMeta] = useState<SnapshotDetailDto | null>(null);

  useEffect(() => {
    if (!analysisId) {
      return;
    }
    let active = true;
    api
      .getAnalysisDependencies(analysisId, {
        module: selectedModule || undefined,
        page,
        size: PAGE_SIZE,
      })
      .then((response) => {
        if (!active) return;
        setGraph(response.data);
        setPagination(response.pagination);
        setError(null);
      })
      .catch((err) => {
        if (!active) return;
        setError(err instanceof ApiClientError ? err.message : 'Failed to load dependency graph.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [analysisId, page, selectedModule, reloadToken]);

  useEffect(() => {
    if (!analysisId) return;
    let active = true;
    api
      .getAnalysisUpgradeCandidates(analysisId)
      .then((res) => {
        if (active) setUpgradeCandidates(res.candidates ?? []);
      })
      .catch(() => {
        // Optional enrichment: do not fail the graph view if upgrade candidates are unavailable.
      });
    return () => {
      active = false;
    };
  }, [analysisId]);

  useEffect(() => {
    if (!analysisId || !repositoryId) return;
    let active = true;
    api
      .getSnapshotDetail(repositoryId, analysisId)
      .then((detail) => {
        if (active) setSnapshotMeta(detail);
      })
      .catch(() => {
        // Optional diagnostics enrichment.
      });
    return () => {
      active = false;
    };
  }, [analysisId, repositoryId]);

  const handleRetry = () => {
    setLoading(true);
    setError(null);
    setReloadToken((n) => n + 1);
  };

  const diagnostics = snapshotMeta ? parseJsonArray(snapshotMeta.diagnosticsJson) : [];
  const unresolvedItems = snapshotMeta
    ? snapshotMeta.modules.flatMap((m) =>
        parseJsonArray(m.unresolvedJson).map((item) => `${m.sourceFile}: ${item}`),
      )
    : [];
  const conflictItems = snapshotMeta
    ? snapshotMeta.modules.flatMap((m) =>
        parseJsonArray(m.conflictsJson).map((item) => `${m.sourceFile}: ${item}`),
      )
    : [];

  const compareHref = `/analyses/${encodeURIComponent(analysisId)}/compare${repositoryId ? `?repositoryId=${encodeURIComponent(repositoryId)}` : ''}`;
  const impactHref = `/analyses/${encodeURIComponent(analysisId)}/impact${repositoryId ? `?repositoryId=${encodeURIComponent(repositoryId)}` : ''}`;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-5)' }}>
      <PageHeader
        title="Dependency Graph"
        eyebrow={
          <div style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap' }}>
            <Link to="/projects">← Back to Projects</Link>
            {analysisId && <Link to={compareHref}>Compare with another snapshot</Link>}
            {analysisId && <Link to={impactHref}>Impact &amp; Risk</Link>}
          </div>
        }
        subtitle={
          graph
            ? `Snapshot ${graph.analysisId} · Context: ${graph.contextKey}`
            : 'Inspect resolved Maven dependencies, edges, and upgrade candidates.'
        }
        actions={
          graph ? (
            <div style={{ display: 'flex', gap: '0.4rem', alignItems: 'center', flexWrap: 'wrap' }}>
              <Badge tone={statusTone(graph.status)}>{graph.status}</Badge>
              <Badge tone={graph.complete ? 'success' : 'warning'}>
                {graph.complete ? 'Complete' : 'Incomplete'}
              </Badge>
              <Badge tone="neutral">{graph.modules.length} module(s)</Badge>
              {upgradeCandidates.length > 0 && (
                <Badge tone="primary">{upgradeCandidates.length} upgrade candidate(s)</Badge>
              )}
            </div>
          ) : undefined
        }
      />

      {loading && <LoadingState message="Loading dependency graph..." />}

      {!loading && error && <ErrorState message={error} onRetry={handleRetry} />}

      {!loading && !error && graph && graph.nodes.length === 0 && (
        <EmptyState
          title="No dependencies found"
          description="No resolved dependencies were found for this analysis snapshot."
        />
      )}

      {!loading && !error && graph && graph.nodes.length > 0 && (
        <DependencyGraphView
          modules={graph.modules}
          nodes={graph.nodes}
          edges={graph.edges}
          pagination={pagination}
          selectedModule={selectedModule}
          onModuleChange={(mod) => {
            setLoading(true);
            setError(null);
            setSelectedModule(mod);
            setPage(0);
          }}
          onPageChange={(nextPage) => {
            setLoading(true);
            setError(null);
            setPage(nextPage);
          }}
          upgradeCandidates={upgradeCandidates}
        />
      )}

      {(diagnostics.length > 0 || unresolvedItems.length > 0 || conflictItems.length > 0) && (
        <Card aria-label="Analysis diagnostics and conflicts">
          <CardHeader>
            <h2>Diagnostics, Unresolved Artifacts &amp; Conflicts</h2>
            <div style={{ display: 'flex', gap: '0.4rem', flexWrap: 'wrap' }}>
              {unresolvedItems.length > 0 && <Badge tone="danger">{unresolvedItems.length} unresolved</Badge>}
              {conflictItems.length > 0 && <Badge tone="warning">{conflictItems.length} conflict(s)</Badge>}
              {diagnostics.length > 0 && <Badge tone="neutral">{diagnostics.length} diagnostic(s)</Badge>}
            </div>
          </CardHeader>
          <CardBody style={{ display: 'flex', flexDirection: 'column', gap: '0.75rem', fontSize: '0.875rem' }}>
            {unresolvedItems.length > 0 && (
              <div>
                <strong style={{ color: 'var(--ug-danger-700)' }}>Unresolved ({unresolvedItems.length}):</strong>
                <ul style={{ margin: '0.25rem 0 0', paddingLeft: '1.25rem' }}>
                  {unresolvedItems.map((item, idx) => (
                    <li key={idx} style={{ wordBreak: 'break-word' }}>
                      {item}
                    </li>
                  ))}
                </ul>
              </div>
            )}
            {conflictItems.length > 0 && (
              <div>
                <strong style={{ color: 'var(--ug-warning-700)' }}>Version Conflicts ({conflictItems.length}):</strong>
                <ul style={{ margin: '0.25rem 0 0', paddingLeft: '1.25rem' }}>
                  {conflictItems.map((item, idx) => (
                    <li key={idx} style={{ wordBreak: 'break-word' }}>
                      {item}
                    </li>
                  ))}
                </ul>
              </div>
            )}
            {diagnostics.length > 0 && (
              <div>
                <strong>Diagnostics ({diagnostics.length}):</strong>
                <ul style={{ margin: '0.25rem 0 0', paddingLeft: '1.25rem' }}>
                  {diagnostics.map((item, idx) => (
                    <li key={idx} style={{ wordBreak: 'break-word' }}>
                      {item}
                    </li>
                  ))}
                </ul>
              </div>
            )}
          </CardBody>
        </Card>
      )}
    </div>
  );
}
