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
  Input,
  LoadingState,
  PageHeader,
  Select,
  SuccessBanner,
  type BadgeTone,
} from '../components/ui';
import type {
  DependencyGraphResponseDto,
  SnapshotDetailDto,
  UpgradeCandidatesResponseDto,
} from '../types/api';

type FindingSeverity = 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW' | 'UNKNOWN';
type FindingCategory =
  | 'DEPENDENCY_GRAPH'
  | 'UPGRADE_CANDIDATE'
  | 'VERSION_CONFLICT'
  | 'API_COMPATIBILITY'
  | 'SOURCE_USAGE'
  | 'VALIDATION';

type FindingConfidence = 'HIGH' | 'MEDIUM' | 'LOW' | 'UNKNOWN';
type EnrichmentStatus = 'AVAILABLE' | 'UNAVAILABLE' | 'SKIPPED';

interface DependencyCoverage {
  loadedNodes: number;
  totalElements: number;
  loadedPages: number;
  totalPages: number;
  incomplete: boolean;
  reason: string | null;
}

interface ImpactFindingRow {
  id: string;
  severity: FindingSeverity;
  confidence: FindingConfidence;
  category: FindingCategory;
  dependency: string;
  version: string;
  moduleSourceFile: string;
  title: string;
  explanation: string;
  source: string;
}

const PAGE_SIZE = 200;
const MAX_DEPENDENCY_PAGES = 20;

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

function severityTone(severity: FindingSeverity): BadgeTone {
  switch (severity) {
    case 'CRITICAL':
    case 'HIGH':
      return 'danger';
    case 'MEDIUM':
      return 'warning';
    case 'LOW':
      return 'success';
    case 'UNKNOWN':
      return 'unknown';
  }
}

function confidenceTone(confidence: FindingConfidence): BadgeTone {
  switch (confidence) {
    case 'HIGH':
      return 'success';
    case 'MEDIUM':
      return 'warning';
    case 'LOW':
      return 'danger';
    case 'UNKNOWN':
      return 'unknown';
  }
}

function snapshotTone(status: string): BadgeTone {
  if (status === 'COMPLETED') return 'success';
  if (status === 'PARTIAL') return 'warning';
  if (status === 'FAILED') return 'danger';
  return 'unknown';
}

function categoryLabel(category: FindingCategory): string {
  switch (category) {
    case 'DEPENDENCY_GRAPH':
      return 'Dependency Graph';
    case 'UPGRADE_CANDIDATE':
      return 'Upgrade Candidate';
    case 'VERSION_CONFLICT':
      return 'Version Conflict';
    case 'API_COMPATIBILITY':
      return 'API Compatibility';
    case 'SOURCE_USAGE':
      return 'Source Usage';
    case 'VALIDATION':
      return 'Build Validation';
  }
}

async function fetchAllDependencies(analysisId: string): Promise<{
  graph: DependencyGraphResponseDto;
  coverage: DependencyCoverage;
}> {
  const firstPage = await api.getAnalysisDependencies(analysisId, { page: 0, size: PAGE_SIZE });
  const totalPages = firstPage.pagination?.totalPages ?? 1;
  const totalElements = firstPage.pagination?.totalElements ?? firstPage.data.nodes.length;

  const allNodes = [...firstPage.data.nodes];
  const allEdges = [...firstPage.data.edges];
  let loadedPages = 1;
  let incomplete = false;
  let reason: string | null = null;

  const targetPages = Math.min(totalPages, MAX_DEPENDENCY_PAGES);
  for (let nextPage = 1; nextPage < targetPages; nextPage += 1) {
    try {
      const pageResp = await api.getAnalysisDependencies(analysisId, { page: nextPage, size: PAGE_SIZE });
      allNodes.push(...pageResp.data.nodes);
      allEdges.push(...pageResp.data.edges);
      loadedPages += 1;
    } catch (err) {
      incomplete = true;
      reason =
        err instanceof ApiClientError
          ? `Failed to fetch dependency page ${nextPage + 1} of ${totalPages}: ${err.message}`
          : `Failed to fetch dependency page ${nextPage + 1} of ${totalPages}.`;
      break;
    }
  }

  if (!incomplete && totalPages > MAX_DEPENDENCY_PAGES) {
    incomplete = true;
    reason = `Dependency graph exceeds client fetch limit (${MAX_DEPENDENCY_PAGES} pages / ${MAX_DEPENDENCY_PAGES * PAGE_SIZE} nodes).`;
  } else if (!incomplete && allNodes.length < totalElements) {
    incomplete = true;
    reason = `Loaded ${allNodes.length} of ${totalElements} reported dependencies.`;
  }

  return {
    graph: {
      ...firstPage.data,
      nodes: allNodes,
      edges: allEdges,
    },
    coverage: {
      loadedNodes: allNodes.length,
      totalElements,
      loadedPages,
      totalPages,
      incomplete,
      reason,
    },
  };
}

function buildFindings(
  graph: DependencyGraphResponseDto | null,
  coverage: DependencyCoverage | null,
  candidatesResponse: UpgradeCandidatesResponseDto | null,
  candidatesStatus: EnrichmentStatus,
  snapshotMeta: SnapshotDetailDto | null,
  snapshotDetailStatus: EnrichmentStatus,
): ImpactFindingRow[] {
  const rows: ImpactFindingRow[] = [];

  if (coverage?.incomplete) {
    rows.push({
      id: 'dim-dependency-coverage-incomplete',
      severity: 'UNKNOWN',
      confidence: 'UNKNOWN',
      category: 'DEPENDENCY_GRAPH',
      dependency: 'All dependencies',
      version: '—',
      moduleSourceFile: '—',
      title: 'Dependency graph coverage incomplete',
      explanation: `${coverage.reason ?? 'Not all dependency pages were loaded.'} Loaded ${coverage.loadedNodes} of ${coverage.totalElements} dependencies.`,
      source: 'GET /api/v1/analyses/{id}/dependencies',
    });
  }

  if (graph) {
    for (const node of graph.nodes) {
      if (node.resolutionStatus === 'UNRESOLVED') {
        rows.push({
          id: `unresolved-${node.id}`,
          severity: 'HIGH',
          confidence: 'UNKNOWN',
          category: 'DEPENDENCY_GRAPH',
          dependency: `${node.groupId}:${node.artifactId}`,
          version: node.version ?? '—',
          moduleSourceFile: node.moduleSourceFile,
          title: 'Unresolved dependency artifact',
          explanation:
            'This dependency could not be resolved during snapshot analysis. Compatibility cannot be verified (confidence UNKNOWN).',
          source: 'GET /api/v1/analyses/{id}/dependencies',
        });
      }
    }
  }

  if (candidatesStatus === 'UNAVAILABLE') {
    rows.push({
      id: 'dim-upgrade-candidates-unavailable',
      severity: 'UNKNOWN',
      confidence: 'UNKNOWN',
      category: 'UPGRADE_CANDIDATE',
      dependency: 'All dependencies',
      version: '—',
      moduleSourceFile: '—',
      title: 'Upgrade candidate lookup unavailable',
      explanation:
        'Failed to retrieve persisted upgrade candidates. Do not interpret missing candidate data as zero available upgrades.',
      source: 'GET /api/v1/analyses/{id}/upgrade-candidates',
    });
  } else if (candidatesResponse) {
    for (const candidate of candidatesResponse.candidates) {
      const severity: FindingSeverity =
        candidate.updateType === 'MAJOR'
          ? 'HIGH'
          : candidate.updateType === 'MINOR'
            ? 'MEDIUM'
            : 'UNKNOWN';
      rows.push({
        id: `candidate-${candidate.moduleSourceFile ?? ''}-${candidate.groupId}:${candidate.artifactId}:${candidate.classifier ?? ''}-${candidate.currentVersion}-${candidate.candidateVersion}`,
        severity,
        confidence: 'UNKNOWN',
        category: 'UPGRADE_CANDIDATE',
        dependency: `${candidate.groupId}:${candidate.artifactId}`,
        version: `${candidate.currentVersion} → ${candidate.candidateVersion}`,
        moduleSourceFile: candidate.moduleSourceFile ?? '—',
        title: `${candidate.updateType} upgrade candidate available`,
        explanation: `${candidate.rationale} (API compatibility and source usage have not been analyzed yet.)`,
        source: candidate.metadataSource,
      });
    }
  }

  if (snapshotDetailStatus === 'UNAVAILABLE') {
    rows.push({
      id: 'dim-snapshot-details-unavailable',
      severity: 'UNKNOWN',
      confidence: 'UNKNOWN',
      category: 'VERSION_CONFLICT',
      dependency: 'All modules',
      version: '—',
      moduleSourceFile: '—',
      title: 'Snapshot conflict and diagnostic details unavailable',
      explanation:
        'Failed to retrieve snapshot detail enrichment (conflicts, unresolved diagnostics). Do not interpret missing details as zero conflicts.',
      source: 'GET /api/v1/repositories/{repositoryId}/analyses/{snapshotId}',
    });
  } else if (snapshotMeta) {
    for (const mod of snapshotMeta.modules) {
      const conflicts = parseJsonArray(mod.conflictsJson);
      conflicts.forEach((conflict, idx) => {
        rows.push({
          id: `conflict-${mod.id}-${idx}`,
          severity: 'MEDIUM',
          confidence: 'MEDIUM',
          category: 'VERSION_CONFLICT',
          dependency: mod.moduleCoordinates ?? mod.sourceFile,
          version: '—',
          moduleSourceFile: mod.sourceFile,
          title: 'Maven dependency version conflict',
          explanation: conflict,
          source: 'GET /api/v1/repositories/{repositoryId}/analyses/{snapshotId}',
        });
      });

      const unresolved = parseJsonArray(mod.unresolvedJson);
      unresolved.forEach((item, idx) => {
        rows.push({
          id: `mod-unresolved-${mod.id}-${idx}`,
          severity: 'HIGH',
          confidence: 'UNKNOWN',
          category: 'DEPENDENCY_GRAPH',
          dependency: mod.moduleCoordinates ?? mod.sourceFile,
          version: '—',
          moduleSourceFile: mod.sourceFile,
          title: 'Unresolved artifact diagnostic',
          explanation: item,
          source: 'GET /api/v1/repositories/{repositoryId}/analyses/{snapshotId}',
        });
      });
    }
  }

  // Explicit UNAVAILABLE/UNKNOWN rows for dimensions without persisted /api/v1 endpoints yet.
  rows.push(
    {
      id: 'dim-api-compat-unavailable',
      severity: 'UNKNOWN',
      confidence: 'UNKNOWN',
      category: 'API_COMPATIBILITY',
      dependency: 'All dependencies',
      version: '—',
      moduleSourceFile: '—',
      title: 'Java API compatibility analysis unavailable',
      explanation:
        'Backend ApiUsageAnalyzer (UG-027) is not yet implemented. Binary/source breaking changes cannot be confirmed or ruled out.',
      source: 'ADR-009 dimension status',
    },
    {
      id: 'dim-source-usage-unavailable',
      severity: 'UNKNOWN',
      confidence: 'UNKNOWN',
      category: 'SOURCE_USAGE',
      dependency: 'All dependencies',
      version: '—',
      moduleSourceFile: '—',
      title: 'Source-code usage mapping unavailable',
      explanation:
        'Backend SourceCodeAnalyzer and ImpactMapper (UG-028) are not yet implemented. Consumer symbol references have not been mapped.',
      source: 'ADR-009 dimension status',
    },
    {
      id: 'dim-validation-disabled',
      severity: 'UNKNOWN',
      confidence: 'UNKNOWN',
      category: 'VALIDATION',
      dependency: 'All modules',
      version: '—',
      moduleSourceFile: '—',
      title: 'Isolated build validation not performed',
      explanation:
        'Untrusted Maven build execution remains disabled by security gate (ADR-006) until isolated worker threat tests pass.',
      source: 'ADR-006 security gate',
    },
  );

  return rows;
}

export function ImpactRiskPage() {
  const { analysisId = '' } = useParams();
  const [searchParams] = useSearchParams();
  const repositoryId = searchParams.get('repositoryId');

  const [graph, setGraph] = useState<DependencyGraphResponseDto | null>(null);
  const [coverage, setCoverage] = useState<DependencyCoverage | null>(null);
  const [candidatesResponse, setCandidatesResponse] = useState<UpgradeCandidatesResponseDto | null>(null);
  const [candidatesStatus, setCandidatesStatus] = useState<EnrichmentStatus>('UNAVAILABLE');
  const [snapshotMeta, setSnapshotMeta] = useState<SnapshotDetailDto | null>(null);
  const [snapshotDetailStatus, setSnapshotDetailStatus] = useState<EnrichmentStatus>(
    repositoryId ? 'UNAVAILABLE' : 'SKIPPED',
  );
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [discovering, setDiscovering] = useState(false);
  const [discoveryNotice, setDiscoveryNotice] = useState<string | null>(null);
  const [discoveryError, setDiscoveryError] = useState<string | null>(null);
  const [reloadToken, setReloadToken] = useState(0);

  const [severityFilter, setSeverityFilter] = useState<string>('ALL');
  const [categoryFilter, setCategoryFilter] = useState<string>('ALL');
  const [dependencyFilter, setDependencyFilter] = useState<string>('ALL');
  const [searchQuery, setSearchQuery] = useState('');

  useEffect(() => {
    if (!analysisId) {
      return;
    }
    let active = true;

    const candidatesPromise = api
      .getAnalysisUpgradeCandidates(analysisId)
      .then((data) => ({ status: 'AVAILABLE' as const, data }))
      .catch(() => ({ status: 'UNAVAILABLE' as const, data: null }));

    const detailPromise = repositoryId
      ? api
          .getSnapshotDetail(repositoryId, analysisId)
          .then((data) => ({ status: 'AVAILABLE' as const, data }))
          .catch(() => ({ status: 'UNAVAILABLE' as const, data: null }))
      : Promise.resolve({ status: 'SKIPPED' as const, data: null });

    Promise.all([fetchAllDependencies(analysisId), candidatesPromise, detailPromise])
      .then(([graphResult, candResult, detailResult]) => {
        if (!active) return;
        setGraph(graphResult.graph);
        setCoverage(graphResult.coverage);
        setCandidatesStatus(candResult.status);
        setCandidatesResponse(candResult.data);
        setSnapshotDetailStatus(detailResult.status);
        setSnapshotMeta(detailResult.data);
        setError(null);
      })
      .catch((err) => {
        if (!active) return;
        setError(err instanceof ApiClientError ? err.message : 'Failed to load impact analysis data.');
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

  const handleDiscoverCandidates = async () => {
    if (!analysisId || discovering) return;
    setDiscovering(true);
    setDiscoveryError(null);
    setDiscoveryNotice(null);
    try {
      const result = await api.discoverAnalysisUpgradeCandidates(analysisId);
      setCandidatesStatus('AVAILABLE');
      setCandidatesResponse(result);
      setDiscoveryNotice(
        `Discovered ${result.candidates.length} upgrade candidate(s)` +
          (result.diagnostics.length > 0 ? ` with ${result.diagnostics.length} diagnostic(s).` : '.'),
      );
    } catch (err) {
      setDiscoveryError(
        err instanceof ApiClientError ? err.message : 'Failed to discover upgrade candidates from Maven metadata.',
      );
    } finally {
      setDiscovering(false);
    }
  };

  const findings = useMemo(
    () => buildFindings(graph, coverage, candidatesResponse, candidatesStatus, snapshotMeta, snapshotDetailStatus),
    [candidatesResponse, candidatesStatus, coverage, graph, snapshotDetailStatus, snapshotMeta],
  );

  const uniqueDependencies = useMemo(() => {
    const set = new Set<string>();
    for (const f of findings) {
      set.add(f.dependency);
    }
    return [...set].sort((a, b) => a.localeCompare(b));
  }, [findings]);

  const filteredFindings = useMemo(() => {
    const query = searchQuery.trim().toLowerCase();
    return findings.filter((f) => {
      if (severityFilter !== 'ALL' && f.severity !== severityFilter) return false;
      if (categoryFilter !== 'ALL' && f.category !== categoryFilter) return false;
      if (dependencyFilter !== 'ALL' && f.dependency !== dependencyFilter) return false;
      if (!query) return true;
      return `${f.dependency} ${f.version} ${f.moduleSourceFile} ${f.title} ${f.explanation}`
        .toLowerCase()
        .includes(query);
    });
  }, [categoryFilter, dependencyFilter, findings, searchQuery, severityFilter]);

  const counts = useMemo(() => {
    const unresolvedNodes = graph?.nodes.filter((n) => n.resolutionStatus === 'UNRESOLVED').length ?? 0;
    const candidates = candidatesResponse?.candidates ?? [];
    const major = candidates.filter((c) => c.updateType === 'MAJOR').length;
    const minor = candidates.filter((c) => c.updateType === 'MINOR').length;
    const patch = candidates.filter((c) => c.updateType === 'PATCH').length;
    return {
      unresolvedNodes,
      totalCandidates: candidates.length,
      major,
      minor,
      patch,
    };
  }, [candidatesResponse, graph]);

  const snapshotDiagnostics = snapshotMeta ? parseJsonArray(snapshotMeta.diagnosticsJson) : [];
  const candidateDiagnostics = candidatesResponse?.diagnostics ?? [];

  const querySuffix = repositoryId ? `?repositoryId=${encodeURIComponent(repositoryId)}` : '';
  const graphHref = `/analyses/${encodeURIComponent(analysisId)}/dependencies${querySuffix}`;
  const compareHref = `/analyses/${encodeURIComponent(analysisId)}/compare${querySuffix}`;

  const graphDimensionTone: BadgeTone =
    !graph || coverage?.incomplete
      ? 'warning'
      : graph.complete
        ? 'success'
        : graph.status === 'FAILED'
          ? 'danger'
          : 'warning';
  const graphDimensionLabel = !graph
    ? 'UNAVAILABLE'
    : coverage?.incomplete
      ? 'PARTIAL (TRUNCATED)'
      : graph.complete
        ? 'FULL'
        : 'PARTIAL';

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-5)' }}>
      <PageHeader
        title="Impact & Risk Dashboard"
        eyebrow={
          <div style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap' }}>
            <Link to="/projects">← Back to Projects</Link>
            {analysisId && <Link to={graphHref}>Dependency Graph</Link>}
            {analysisId && <Link to={compareHref}>Compare Snapshots</Link>}
            {analysisId && (
              <Link to={`/analyses/${encodeURIComponent(analysisId)}/simulate${querySuffix}`}>
                Simulate Upgrades
              </Link>
            )}
          </div>
        }
        subtitle={
          graph
            ? `Evidence inventory for snapshot ${graph.analysisId} · Context: ${graph.contextKey}`
            : 'Evidence-based upgrade impact, confidence semantics (ADR-009), and known analysis gaps.'
        }
        actions={
          <Button
            variant="primary"
            size="sm"
            disabled={discovering || loading || !analysisId}
            onClick={() => void handleDiscoverCandidates()}
          >
            {discovering ? 'Discovering...' : 'Discover Upgrade Candidates'}
          </Button>
        }
      />

      {discoveryNotice && <SuccessBanner message={discoveryNotice} onDismiss={() => setDiscoveryNotice(null)} />}
      {discoveryError && <ErrorBanner message={discoveryError} onDismiss={() => setDiscoveryError(null)} />}

      {loading && <LoadingState message="Loading impact and risk evidence..." />}
      {!loading && error && <ErrorState message={error} onRetry={handleRetry} />}

      {!loading && !error && graph && (
        <>
          <div
            role="status"
            className="ug-banner"
            style={{
              background: 'var(--ug-unknown-50)',
              borderColor: 'var(--ug-unknown-200)',
              color: 'var(--ug-unknown-700)',
            }}
          >
            <span>
              <strong>No Calculated Risk Assessment Available — Overall Risk: UNKNOWN / INSUFFICIENT_EVIDENCE.</strong>{' '}
              This page shows an evidence inventory from available endpoints only. Missing API compatibility (UG-027),
              source usage (UG-028), persisted impact signatures API (UG-026), and disabled build validation (ADR-006)
              are never collapsed into <code>LOW</code> risk.
            </span>
          </div>

          {coverage?.incomplete && (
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
                <strong>Incomplete dependency coverage:</strong> Loaded {coverage.loadedNodes} of{' '}
                {coverage.totalElements} dependencies ({coverage.loadedPages}/{coverage.totalPages} pages).{' '}
                {coverage.reason}
              </span>
            </div>
          )}

          <div className="ug-summary-grid" aria-label="Evidence inventory overview">
            <div
              className="ug-summary-card"
              style={{ borderColor: 'var(--ug-unknown-200)', background: 'var(--ug-unknown-50)' }}
            >
              <div className="ug-summary-label" style={{ color: 'var(--ug-unknown-700)' }}>
                Overall Risk
              </div>
              <div
                data-testid="overall-risk"
                className="ug-summary-value"
                style={{ color: 'var(--ug-unknown-700)', fontSize: '1.2rem' }}
              >
                UNKNOWN
              </div>
              <div style={{ marginTop: '0.25rem' }}>
                <Badge tone="unknown">INSUFFICIENT_EVIDENCE</Badge>
              </div>
            </div>

            <div className="ug-summary-card">
              <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
                Snapshot Status
              </div>
              <div className="ug-summary-value" style={{ fontSize: '1.2rem' }}>
                <Badge tone={snapshotTone(graph.status)}>{graph.status}</Badge>
              </div>
              <div style={{ marginTop: '0.25rem', fontSize: '0.8rem', color: 'var(--ug-text-muted)' }}>
                Completeness: {graphDimensionLabel}
              </div>
            </div>

            <div className="ug-summary-card">
              <div className="ug-summary-label" style={{ color: 'var(--ug-danger-700)' }}>
                Unresolved Artifacts
              </div>
              <div data-testid="unresolved-count" className="ug-summary-value" style={{ color: 'var(--ug-danger-700)' }}>
                {coverage?.incomplete ? `≥ ${counts.unresolvedNodes}` : counts.unresolvedNodes}
              </div>
              {coverage?.incomplete && (
                <div style={{ marginTop: '0.25rem', fontSize: '0.75rem', color: 'var(--ug-warning-700)' }}>
                  Partial ({coverage.loadedNodes}/{coverage.totalElements} loaded)
                </div>
              )}
            </div>

            <div className="ug-summary-card">
              <div className="ug-summary-label" style={{ color: 'var(--ug-primary-700)' }}>
                Upgrade Candidates
              </div>
              <div
                data-testid="candidates-count"
                className="ug-summary-value"
                style={{
                  color: candidatesStatus === 'UNAVAILABLE' ? 'var(--ug-unknown-700)' : 'var(--ug-primary-700)',
                  fontSize: candidatesStatus === 'UNAVAILABLE' ? '1.15rem' : undefined,
                }}
              >
                {candidatesStatus === 'UNAVAILABLE' ? 'UNAVAILABLE' : counts.totalCandidates}
              </div>
              <div style={{ marginTop: '0.25rem', fontSize: '0.78rem', color: 'var(--ug-text-secondary)' }}>
                {candidatesStatus === 'UNAVAILABLE'
                  ? 'Lookup failed — count unknown'
                  : `${counts.major} major · ${counts.minor} minor · ${counts.patch} patch`}
              </div>
            </div>
          </div>

          <Card>
            <CardHeader>
              <h2>Evidence Completeness Matrix (ADR-009)</h2>
              <Badge tone="unknown">Persisted /impact endpoint pending</Badge>
            </CardHeader>
            <CardBody>
              <DataTableContainer>
                <DataTable>
                  <thead>
                    <tr>
                      <th>Impact Dimension</th>
                      <th>Status</th>
                      <th>Confidence</th>
                      <th>Backend Source / Limitation</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr>
                      <td style={{ fontWeight: 600 }}>Dependency Graph</td>
                      <td>
                        <Badge tone={graphDimensionTone}>{graphDimensionLabel}</Badge>
                      </td>
                      <td>
                        <Badge tone={graph.complete && !coverage?.incomplete ? 'success' : 'warning'}>
                          {graph.complete && !coverage?.incomplete ? 'HIGH' : 'MEDIUM'}
                        </Badge>
                      </td>
                      <td>
                        <code>GET /api/v1/analyses/{'{id}'}/dependencies</code>
                        {coverage && (
                          <span style={{ marginLeft: '0.4rem', fontSize: '0.78rem', color: 'var(--ug-text-muted)' }}>
                            ({coverage.loadedNodes}/{coverage.totalElements} nodes)
                          </span>
                        )}
                      </td>
                    </tr>
                    <tr>
                      <td style={{ fontWeight: 600 }}>Upgrade Candidates</td>
                      <td>
                        <Badge tone={candidatesStatus === 'AVAILABLE' ? 'success' : 'unknown'}>
                          {candidatesStatus}
                        </Badge>
                      </td>
                      <td>
                        <Badge tone={candidatesStatus === 'AVAILABLE' ? 'success' : 'unknown'}>
                          {candidatesStatus === 'AVAILABLE' ? 'HIGH' : 'UNKNOWN'}
                        </Badge>
                      </td>
                      <td>
                        <code>GET /api/v1/analyses/{'{id}'}/upgrade-candidates</code>
                      </td>
                    </tr>
                    <tr>
                      <td style={{ fontWeight: 600 }}>Snapshot Details (Conflicts &amp; Diagnostics)</td>
                      <td>
                        <Badge tone={snapshotDetailStatus === 'AVAILABLE' ? 'success' : 'unknown'}>
                          {snapshotDetailStatus === 'SKIPPED' ? 'NOT LOADED' : snapshotDetailStatus}
                        </Badge>
                      </td>
                      <td>
                        <Badge tone={snapshotDetailStatus === 'AVAILABLE' ? 'success' : 'unknown'}>
                          {snapshotDetailStatus === 'AVAILABLE' ? 'HIGH' : 'UNKNOWN'}
                        </Badge>
                      </td>
                      <td>
                        {snapshotDetailStatus === 'SKIPPED'
                          ? 'Requires ?repositoryId= query parameter'
                          : <code>GET /api/v1/repositories/{'{repoId}'}/analyses/{'{id}'}</code>}
                      </td>
                    </tr>
                    <tr>
                      <td style={{ fontWeight: 600 }}>Impact Signatures</td>
                      <td>
                        <Badge tone="unknown">NOT EXPOSED</Badge>
                      </td>
                      <td>
                        <Badge tone="unknown">UNKNOWN</Badge>
                      </td>
                      <td>
                        Persisted in V8 (UG-026); no <code>GET /api/v1/analyses/{'{id}'}/impact</code> controller yet
                      </td>
                    </tr>
                    <tr>
                      <td style={{ fontWeight: 600 }}>Java API Compatibility</td>
                      <td>
                        <Badge tone="unknown">UNAVAILABLE</Badge>
                      </td>
                      <td>
                        <Badge tone="unknown">UNKNOWN</Badge>
                      </td>
                      <td>
                        <code>ApiUsageAnalyzer</code> stub (planned in UG-027)
                      </td>
                    </tr>
                    <tr>
                      <td style={{ fontWeight: 600 }}>Source-Code Usage</td>
                      <td>
                        <Badge tone="unknown">UNAVAILABLE</Badge>
                      </td>
                      <td>
                        <Badge tone="unknown">UNKNOWN</Badge>
                      </td>
                      <td>
                        <code>SourceCodeAnalyzer</code> / <code>ImpactMapper</code> stub (planned in UG-028)
                      </td>
                    </tr>
                    <tr>
                      <td style={{ fontWeight: 600 }}>Build Validation</td>
                      <td>
                        <Badge tone="unknown">DISABLED</Badge>
                      </td>
                      <td>
                        <Badge tone="unknown">UNKNOWN</Badge>
                      </td>
                      <td>
                        Blocked by ADR-006 security gate (<code>upgradeguard.validation.enabled: false</code>)
                      </td>
                    </tr>
                  </tbody>
                </DataTable>
              </DataTableContainer>
            </CardBody>
          </Card>

          <Card>
            <CardHeader>
              <h2>Evidence &amp; Findings Inventory</h2>
              <Badge tone="neutral">{filteredFindings.length} shown</Badge>
            </CardHeader>
            <CardBody style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-4)' }}>
              <div className="ug-graph-toolbar">
                <div className="ug-graph-controls">
                  <div style={{ minWidth: '150px' }}>
                    <Select
                      id="impact-severity"
                      label="Severity"
                      value={severityFilter}
                      onChange={(e) => setSeverityFilter(e.target.value)}
                    >
                      <option value="ALL">All severities</option>
                      <option value="CRITICAL">CRITICAL</option>
                      <option value="HIGH">HIGH</option>
                      <option value="MEDIUM">MEDIUM</option>
                      <option value="LOW">LOW</option>
                      <option value="UNKNOWN">UNKNOWN</option>
                    </Select>
                  </div>
                  <div style={{ minWidth: '180px' }}>
                    <Select
                      id="impact-category"
                      label="Category"
                      value={categoryFilter}
                      onChange={(e) => setCategoryFilter(e.target.value)}
                    >
                      <option value="ALL">All categories</option>
                      <option value="DEPENDENCY_GRAPH">Dependency Graph</option>
                      <option value="UPGRADE_CANDIDATE">Upgrade Candidate</option>
                      <option value="VERSION_CONFLICT">Version Conflict</option>
                      <option value="API_COMPATIBILITY">API Compatibility</option>
                      <option value="SOURCE_USAGE">Source Usage</option>
                      <option value="VALIDATION">Build Validation</option>
                    </Select>
                  </div>
                  <div style={{ minWidth: '200px' }}>
                    <Select
                      id="impact-dependency"
                      label="Dependency"
                      value={dependencyFilter}
                      onChange={(e) => setDependencyFilter(e.target.value)}
                    >
                      <option value="ALL">All dependencies</option>
                      {uniqueDependencies.map((dep) => (
                        <option key={dep} value={dep}>
                          {dep}
                        </option>
                      ))}
                    </Select>
                  </div>
                </div>
                <div style={{ minWidth: '240px' }}>
                  <Input
                    type="search"
                    label="Search findings"
                    placeholder="Search title, module, evidence..."
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                  />
                </div>
              </div>

              {filteredFindings.length === 0 ? (
                <EmptyState
                  title="No matching findings"
                  description="Adjust your severity, category, dependency, or search filters."
                />
              ) : (
                <DataTableContainer>
                  <DataTable>
                    <thead>
                      <tr>
                        <th>Severity</th>
                        <th>Confidence</th>
                        <th>Category</th>
                        <th>Dependency / Version</th>
                        <th>Module</th>
                        <th>Evidence &amp; Explanation</th>
                      </tr>
                    </thead>
                    <tbody>
                      {filteredFindings.map((finding) => (
                        <tr key={finding.id}>
                          <td>
                            <Badge tone={severityTone(finding.severity)}>{finding.severity}</Badge>
                          </td>
                          <td>
                            <Badge tone={confidenceTone(finding.confidence)}>{finding.confidence}</Badge>
                          </td>
                          <td>{categoryLabel(finding.category)}</td>
                          <td>
                            <div style={{ fontWeight: 600 }}>{finding.dependency}</div>
                            {finding.version !== '—' && (
                              <code style={{ fontSize: '0.75rem' }}>{finding.version}</code>
                            )}
                          </td>
                          <td>
                            <code style={{ fontSize: '0.78rem' }}>{finding.moduleSourceFile}</code>
                          </td>
                          <td>
                            <div style={{ fontWeight: 600 }}>{finding.title}</div>
                            <div style={{ fontSize: '0.8rem', color: 'var(--ug-text-secondary)', marginTop: '0.15rem' }}>
                              {finding.explanation}
                            </div>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </DataTable>
                </DataTableContainer>
              )}
            </CardBody>
          </Card>

          <Card>
            <CardHeader>
              <h2>Graph Impact Summary</h2>
              <div style={{ display: 'flex', gap: '0.75rem', fontSize: '0.85rem' }}>
                <Link to={graphHref}>Open Graph View</Link>
                <Link to={compareHref}>Open Comparison View</Link>
              </div>
            </CardHeader>
            <CardBody>
              {graph.modules.length === 0 ? (
                <EmptyState title="No modules in snapshot" />
              ) : (
                <DataTableContainer>
                  <DataTable>
                    <thead>
                      <tr>
                        <th>Module</th>
                        <th>Coordinates</th>
                        <th>Nodes</th>
                        <th>Edges</th>
                        <th>Complete</th>
                      </tr>
                    </thead>
                    <tbody>
                      {graph.modules.map((m) => (
                        <tr key={m.sourceFile}>
                          <td>
                            <code>{m.sourceFile}</code>
                          </td>
                          <td>{m.moduleCoordinates ?? '—'}</td>
                          <td>{m.nodeCount}</td>
                          <td>{m.edgeCount}</td>
                          <td>
                            <Badge tone={m.complete ? 'success' : 'warning'}>
                              {m.complete ? 'Complete' : 'Incomplete'}
                            </Badge>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </DataTable>
                </DataTableContainer>
              )}
            </CardBody>
          </Card>

          {(snapshotDiagnostics.length > 0 || candidateDiagnostics.length > 0) && (
            <Card>
              <CardHeader>
                <h2>Diagnostics</h2>
              </CardHeader>
              <CardBody style={{ fontSize: '0.85rem' }}>
                <ul style={{ margin: 0, paddingLeft: '1.25rem' }}>
                  {[...snapshotDiagnostics, ...candidateDiagnostics].map((d, idx) => (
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
