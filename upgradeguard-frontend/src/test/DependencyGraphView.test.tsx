// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, setAccessToken } from '../api/client';
import { DependencyGraphView } from '../components/graph/DependencyGraphView';
import { DependencyGraphPage } from '../pages/DependencyGraphPage';
import type { GraphEdgeDto, GraphNodeDto, ModuleSummaryDto, UpgradeCandidateDto } from '../types/api';

const MODULES: ModuleSummaryDto[] = [
  {
    sourceFile: 'pom.xml',
    moduleCoordinates: 'com.example:app:1.0.0',
    complete: false,
    nodeCount: 3,
    edgeCount: 3,
  },
];

const NODES: GraphNodeDto[] = [
  {
    id: 'n1',
    moduleSourceFile: 'pom.xml',
    nodeKey: 'com.example:direct-lib:jar:1.0.0',
    groupId: 'com.example',
    artifactId: 'direct-lib',
    version: '1.0.0',
    packaging: 'jar',
    classifier: '',
    scope: 'compile',
    optional: false,
    direct: true,
    depth: 1,
    resolutionStatus: 'RESOLVED',
  },
  {
    id: 'n2',
    moduleSourceFile: 'pom.xml',
    nodeKey: 'com.example:transitive-lib:jar:2.0.0',
    groupId: 'com.example',
    artifactId: 'transitive-lib',
    version: '2.0.0',
    packaging: 'jar',
    classifier: '',
    scope: 'runtime',
    optional: false,
    direct: false,
    depth: 2,
    resolutionStatus: 'RESOLVED',
  },
  {
    id: 'n3',
    moduleSourceFile: 'pom.xml',
    nodeKey: 'com.example:missing-lib:jar:9.9.9',
    groupId: 'com.example',
    artifactId: 'missing-lib',
    version: '9.9.9',
    packaging: 'jar',
    classifier: '',
    scope: 'compile',
    optional: false,
    direct: true,
    depth: 1,
    resolutionStatus: 'UNRESOLVED',
  },
];

const EDGES: GraphEdgeDto[] = [
  {
    moduleSourceFile: 'pom.xml',
    fromNodeKey: 'com.example:app:1.0.0',
    toNodeKey: 'com.example:direct-lib:jar:1.0.0',
    scope: 'compile',
    optional: false,
  },
  {
    moduleSourceFile: 'pom.xml',
    fromNodeKey: 'com.example:direct-lib:jar:1.0.0',
    toNodeKey: 'com.example:transitive-lib:jar:2.0.0',
    scope: 'runtime',
    optional: false,
  },
  {
    moduleSourceFile: 'pom.xml',
    fromNodeKey: 'com.example:app:1.0.0',
    toNodeKey: 'com.example:missing-lib:jar:9.9.9',
    scope: 'compile',
    optional: false,
  },
];

const CANDIDATES: UpgradeCandidateDto[] = [
  {
    moduleSourceFile: 'pom.xml',
    groupId: 'com.example',
    artifactId: 'direct-lib',
    classifier: '',
    currentVersion: '1.0.0',
    candidateVersion: '1.3.0',
    updateType: 'MINOR',
    metadataSource: 'https://repo.maven.apache.org/maven2/com/example/direct-lib/maven-metadata.xml',
    rationale: 'Stable MINOR upgrade from 1.0.0 to 1.3.0.',
  },
];

afterEach(() => {
  cleanup();
  setAccessToken(null);
  vi.restoreAllMocks();
});

describe('DependencyGraphView', () => {
  it('renders direct, transitive, and unresolved nodes with edges and opens details on selection', () => {
    const { container } = render(
      <DependencyGraphView
        modules={MODULES}
        nodes={NODES}
        edges={EDGES}
        pagination={{ page: 0, size: 50, totalElements: 3, totalPages: 1 }}
        selectedModule=""
        onModuleChange={vi.fn()}
        onPageChange={vi.fn()}
        upgradeCandidates={CANDIDATES}
      />,
    );

    expect(container.querySelectorAll('[data-node-kind="direct"]')).toHaveLength(1);
    expect(container.querySelectorAll('[data-node-kind="transitive"]')).toHaveLength(1);
    expect(container.querySelectorAll('[data-node-kind="unresolved"]')).toHaveLength(1);
    expect(container.querySelectorAll('[data-testid="graph-edge"]')).toHaveLength(3);

    fireEvent.click(screen.getByRole('button', { name: 'com.example:direct-lib 1.0.0' }));

    expect(screen.getByRole('complementary', { name: 'Selected dependency details' })).toBeTruthy();
    expect(screen.getByText(/Upgrade available \(MINOR\)/)).toBeTruthy();
    expect(screen.getByText(/1\.0\.0 → 1\.3\.0/)).toBeTruthy();
  });

  it('supports zoom controls, table view toggle, and large-graph notice', () => {
    render(
      <DependencyGraphView
        modules={MODULES}
        nodes={NODES}
        edges={EDGES}
        pagination={{ page: 0, size: 50, totalElements: 150, totalPages: 3 }}
        selectedModule=""
        onModuleChange={vi.fn()}
        onPageChange={vi.fn()}
      />,
    );

    expect(screen.getByRole('status').textContent).toContain('Large dependency graph detected');
    expect(screen.getByText('100%')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Zoom in' }));
    expect(screen.getByText('120%')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Fit view' }));
    expect(screen.getByText('100%')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Table' }));
    expect(screen.getByText('com.example:transitive-lib')).toBeTruthy();
  });

  it('fetches paginated dependencies using the existing /api/v1 envelope contract', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      json: async () => ({
        data: {
          analysisId: 'snap-1',
          contextKey: 'baseline-jdk21',
          status: 'COMPLETED',
          complete: true,
          modules: MODULES,
          nodes: NODES,
          edges: EDGES,
        },
        meta: {
          requestId: 'req-graph-1',
          pagination: { page: 1, size: 25, totalElements: 60, totalPages: 3 },
        },
      }),
    });
    vi.stubGlobal('fetch', fetchMock);
    setAccessToken('jwt-token');

    const result = await api.getAnalysisDependencies('snap-1', { module: 'pom.xml', page: 1, size: 25 });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toContain('/analyses/snap-1/dependencies?module=pom.xml&page=1&size=25');
    expect((init.headers as Headers).get('Authorization')).toBe('Bearer jwt-token');
    expect(result.data.analysisId).toBe('snap-1');
    expect(result.pagination?.totalPages).toBe(3);
  });
});

describe('DependencyGraphPage', () => {
  it('renders error with retry and displays diagnostics enriched from repository snapshot', async () => {
    const graphSpy = vi
      .spyOn(api, 'getAnalysisDependencies')
      .mockRejectedValueOnce(new Error('Temporary outage'))
      .mockResolvedValueOnce({
        data: {
          analysisId: 'snap-1',
          contextKey: 'baseline-jdk21',
          status: 'PARTIAL',
          complete: false,
          modules: MODULES,
          nodes: NODES,
          edges: EDGES,
        },
        pagination: { page: 0, size: 50, totalElements: 3, totalPages: 1 },
      });
    vi.spyOn(api, 'getAnalysisUpgradeCandidates').mockResolvedValue({
      analysisId: 'snap-1',
      candidates: CANDIDATES,
      diagnostics: [],
    });
    vi.spyOn(api, 'getSnapshotDetail').mockResolvedValue({
      id: 'snap-1',
      repositoryId: 'repo-1',
      commitSha: 'abc',
      contextKey: 'baseline-jdk21',
      status: 'PARTIAL',
      complete: false,
      diagnosticsJson: '["Offline metadata warning"]',
      createdAt: '2027-01-01T00:00:00Z',
      modules: [
        {
          id: 'm1',
          sourceFile: 'pom.xml',
          moduleCoordinates: 'com.example:app:1.0.0',
          complete: false,
          nodes: [],
          unresolvedJson: '["com.example:missing-lib:9.9.9"]',
          conflictsJson: '["com.example:shared 1.0.0 vs 2.0.0"]',
        },
      ],
    });

    render(
      <MemoryRouter initialEntries={['/analyses/snap-1/dependencies?repositoryId=repo-1']}>
        <Routes>
          <Route path="/analyses/:analysisId/dependencies" element={<DependencyGraphPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toContain('Failed to load dependency graph.');
    });

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    await waitFor(() => {
      expect(screen.getByText('PARTIAL')).toBeTruthy();
      expect(screen.getByText(/Offline metadata warning/)).toBeTruthy();
      expect(screen.getByText(/com\.example:missing-lib:9\.9\.9/)).toBeTruthy();
      expect(screen.getByText(/com\.example:shared 1\.0\.0 vs 2\.0\.0/)).toBeTruthy();
    });
    expect(graphSpy).toHaveBeenCalledTimes(2);
    expect(screen.getByRole('link', { name: 'Compare with another snapshot' }).getAttribute('href')).toBe(
      '/analyses/snap-1/compare?repositoryId=repo-1',
    );
  });
});
