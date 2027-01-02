// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import { ImpactRiskPage } from '../pages/ImpactRiskPage';

const GRAPH_RESPONSE = {
  data: {
    analysisId: 'snap-1',
    contextKey: 'baseline-jdk21',
    status: 'PARTIAL',
    complete: false,
    modules: [
      {
        sourceFile: 'pom.xml',
        moduleCoordinates: 'com.example:app:1.0.0',
        complete: false,
        nodeCount: 2,
        edgeCount: 2,
      },
    ],
    nodes: [
      {
        id: 'n1',
        moduleSourceFile: 'pom.xml',
        nodeKey: 'com.example:core:jar:1.0.0',
        groupId: 'com.example',
        artifactId: 'core',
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
        nodeKey: 'com.example:missing:jar:9.9.9',
        groupId: 'com.example',
        artifactId: 'missing',
        version: '9.9.9',
        packaging: 'jar',
        classifier: '',
        scope: 'compile',
        optional: false,
        direct: true,
        depth: 1,
        resolutionStatus: 'UNRESOLVED',
      },
    ],
    edges: [],
  },
  pagination: { page: 0, size: 200, totalElements: 2, totalPages: 1 },
};

const CANDIDATES_RESPONSE = {
  analysisId: 'snap-1',
  candidates: [
    {
      moduleSourceFile: 'pom.xml',
      groupId: 'com.example',
      artifactId: 'core',
      classifier: '',
      currentVersion: '1.0.0',
      candidateVersion: '2.0.0',
      updateType: 'MAJOR' as const,
      metadataSource: 'https://repo.maven.apache.org/maven2/com/example/core/maven-metadata.xml',
      rationale: 'Stable MAJOR upgrade from 1.0.0 to 2.0.0.',
    },
  ],
  diagnostics: [],
};

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe('ImpactRiskPage', () => {
  it('renders UNKNOWN overall risk (never LOW), evidence matrix, findings, and filtering', async () => {
    vi.spyOn(api, 'getAnalysisDependencies').mockResolvedValueOnce(GRAPH_RESPONSE);
    vi.spyOn(api, 'getAnalysisUpgradeCandidates').mockResolvedValueOnce(CANDIDATES_RESPONSE);

    render(
      <MemoryRouter initialEntries={['/analyses/snap-1/impact?repositoryId=repo-1']}>
        <Routes>
          <Route path="/analyses/:analysisId/impact" element={<ImpactRiskPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByTestId('overall-risk').textContent).toBe('UNKNOWN');
    });

    expect(screen.getByText('INSUFFICIENT_EVIDENCE')).toBeTruthy();
    expect(screen.getByTestId('unresolved-count').textContent).toBe('1');
    expect(screen.getByTestId('candidates-count').textContent).toBe('1');
    expect(screen.getByText('Unresolved dependency artifact')).toBeTruthy();
    expect(screen.getByText('MAJOR upgrade candidate available')).toBeTruthy();
    expect(screen.getByText('Java API compatibility analysis unavailable')).toBeTruthy();

    fireEvent.change(screen.getByLabelText('Category'), { target: { value: 'UPGRADE_CANDIDATE' } });
    expect(screen.getByText('MAJOR upgrade candidate available')).toBeTruthy();
    expect(screen.queryByText('Unresolved dependency artifact')).toBeNull();
  });

  it('handles error state with retry and triggers upgrade candidate discovery', async () => {
    const graphSpy = vi
      .spyOn(api, 'getAnalysisDependencies')
      .mockRejectedValueOnce(new Error('Backend unreachable'))
      .mockResolvedValueOnce(GRAPH_RESPONSE);
    vi.spyOn(api, 'getAnalysisUpgradeCandidates').mockResolvedValue({
      analysisId: 'snap-1',
      candidates: [],
      diagnostics: [],
    });
    const discoverSpy = vi
      .spyOn(api, 'discoverAnalysisUpgradeCandidates')
      .mockResolvedValueOnce(CANDIDATES_RESPONSE);

    render(
      <MemoryRouter initialEntries={['/analyses/snap-1/impact']}>
        <Routes>
          <Route path="/analyses/:analysisId/impact" element={<ImpactRiskPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toContain('Failed to load impact analysis data.');
    });

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => {
      expect(screen.getByTestId('overall-risk').textContent).toBe('UNKNOWN');
    });
    expect(graphSpy).toHaveBeenCalledTimes(2);

    fireEvent.click(screen.getByRole('button', { name: 'Discover Upgrade Candidates' }));
    await waitFor(() => {
      expect(discoverSpy).toHaveBeenCalledWith('snap-1');
      expect(screen.getByText(/Discovered 1 upgrade candidate/)).toBeTruthy();
    });
  });

  it('fetches multiple dependency pages and marks coverage incomplete if a later page fails', async () => {
    const graphSpy = vi
      .spyOn(api, 'getAnalysisDependencies')
      .mockResolvedValueOnce({
        data: {
          ...GRAPH_RESPONSE.data,
          nodes: [GRAPH_RESPONSE.data.nodes[0]],
        },
        pagination: { page: 0, size: 200, totalElements: 201, totalPages: 2 },
      })
      .mockRejectedValueOnce(new Error('Page 2 failed'));
    vi.spyOn(api, 'getAnalysisUpgradeCandidates').mockResolvedValueOnce({
      analysisId: 'snap-1',
      candidates: [],
      diagnostics: [],
    });

    render(
      <MemoryRouter initialEntries={['/analyses/snap-1/impact']}>
        <Routes>
          <Route path="/analyses/:analysisId/impact" element={<ImpactRiskPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText(/Incomplete dependency coverage/i)).toBeTruthy();
      expect(screen.getByText('Dependency graph coverage incomplete')).toBeTruthy();
      expect(screen.getByTestId('unresolved-count').textContent).toBe('≥ 0');
    });
    expect(graphSpy).toHaveBeenCalledTimes(2);
    expect(graphSpy).toHaveBeenNthCalledWith(2, 'snap-1', { page: 1, size: 200 });
  });

  it('never interprets failed optional upgrade-candidate or snapshot-detail calls as zero findings', async () => {
    vi.spyOn(api, 'getAnalysisDependencies').mockResolvedValueOnce(GRAPH_RESPONSE);
    vi.spyOn(api, 'getAnalysisUpgradeCandidates').mockRejectedValueOnce(new Error('Candidates unavailable'));
    vi.spyOn(api, 'getSnapshotDetail').mockRejectedValueOnce(new Error('Snapshot detail unavailable'));

    render(
      <MemoryRouter initialEntries={['/analyses/snap-1/impact?repositoryId=repo-1']}>
        <Routes>
          <Route path="/analyses/:analysisId/impact" element={<ImpactRiskPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByTestId('candidates-count').textContent).toBe('UNAVAILABLE');
      expect(screen.getByText('Lookup failed — count unknown')).toBeTruthy();
      expect(screen.getByText('Upgrade candidate lookup unavailable')).toBeTruthy();
      expect(screen.getByText('Snapshot conflict and diagnostic details unavailable')).toBeTruthy();
    });
    expect(screen.getByText(/No Calculated Risk Assessment Available/i)).toBeTruthy();
  });
});
