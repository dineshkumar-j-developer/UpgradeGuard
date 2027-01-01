import { useEffect, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { api, ApiClientError } from '../api/client';
import { DependencyGraphView } from '../components/graph/DependencyGraphView';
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

  const handleRetry = () => {
    setLoading(true);
    setError(null);
    setReloadToken((n) => n + 1);
  };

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

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '0.5rem' }}>
        <div>
          <div style={{ display: 'flex', gap: '1rem', fontSize: '0.875rem' }}>
            <Link to="/projects" style={{ color: '#2563eb' }}>
              ← Back to Projects
            </Link>
            {analysisId && (
              <Link
                to={`/analyses/${encodeURIComponent(analysisId)}/compare${repositoryId ? `?repositoryId=${encodeURIComponent(repositoryId)}` : ''}`}
                style={{ color: '#2563eb' }}
              >
                Compare with another snapshot
              </Link>
            )}
          </div>
          <h1 style={{ margin: '0.25rem 0 0' }}>Dependency Graph</h1>
          {graph && (
            <p style={{ margin: '0.25rem 0 0', fontSize: '0.875rem', color: '#475569' }}>
              Snapshot <code>{graph.analysisId}</code> · Context: <strong>{graph.contextKey}</strong> · Status:{' '}
              <strong>{graph.status}</strong> · Complete: <strong>{String(graph.complete)}</strong>
            </p>
          )}
        </div>
      </div>

      {loading && (
        <div role="status" style={{ padding: '1.5rem', border: '1px solid #e2e8f0', borderRadius: '8px' }}>
          Loading dependency graph...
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
          <button type="button" onClick={handleRetry}>
            Retry
          </button>
        </div>
      )}

      {!loading && !error && graph && graph.nodes.length === 0 && (
        <div style={{ padding: '2rem', border: '1px solid #e2e8f0', borderRadius: '8px', textAlign: 'center', color: '#475569' }}>
          No resolved dependencies were found for this analysis snapshot.
        </div>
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
        <section
          aria-label="Analysis diagnostics and conflicts"
          style={{
            padding: '1rem',
            border: '1px solid #e2e8f0',
            borderRadius: '8px',
            background: '#f8fafc',
            display: 'flex',
            flexDirection: 'column',
            gap: '0.75rem',
            fontSize: '0.875rem',
          }}
        >
          <h2 style={{ margin: 0, fontSize: '1rem' }}>Diagnostics, Unresolved Artifacts & Conflicts</h2>
          {unresolvedItems.length > 0 && (
            <div>
              <strong style={{ color: '#b91c1c' }}>Unresolved ({unresolvedItems.length}):</strong>
              <ul style={{ margin: '0.25rem 0 0' }}>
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
              <strong style={{ color: '#92400e' }}>Version Conflicts ({conflictItems.length}):</strong>
              <ul style={{ margin: '0.25rem 0 0' }}>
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
              <ul style={{ margin: '0.25rem 0 0' }}>
                {diagnostics.map((item, idx) => (
                  <li key={idx} style={{ wordBreak: 'break-word' }}>
                    {item}
                  </li>
                ))}
              </ul>
            </div>
          )}
        </section>
      )}
    </div>
  );
}
