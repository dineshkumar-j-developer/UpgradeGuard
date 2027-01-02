// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import { UpgradeSimulationPage } from '../pages/UpgradeSimulationPage';

const CANDIDATES = {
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
    {
      moduleSourceFile: 'pom.xml',
      groupId: 'com.example',
      artifactId: 'util',
      classifier: '',
      currentVersion: '1.2.0',
      candidateVersion: '1.2.3',
      updateType: 'PATCH' as const,
      metadataSource: 'https://repo.maven.apache.org/maven2/com/example/util/maven-metadata.xml',
      rationale: 'Stable PATCH upgrade from 1.2.0 to 1.2.3.',
    },
  ],
  diagnostics: ['Metadata check completed'],
};

const SNAPSHOT_DETAIL = {
  id: 'snap-1',
  repositoryId: 'repo-1',
  commitSha: 'abc12345',
  contextKey: 'baseline-jdk21',
  status: 'COMPLETED' as const,
  complete: true,
  diagnosticsJson: '[]',
  createdAt: '2027-01-02T00:00:00Z',
  modules: [],
};

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe('UpgradeSimulationPage', () => {
  it('displays candidates, supports selection, and marks simulation & ADR-006 validation honestly', async () => {
    vi.spyOn(api, 'getAnalysisUpgradeCandidates').mockResolvedValueOnce(CANDIDATES);
    vi.spyOn(api, 'getSnapshotDetail').mockResolvedValueOnce(SNAPSHOT_DETAIL);

    render(
      <MemoryRouter initialEntries={['/analyses/snap-1/simulate?repositoryId=repo-1']}>
        <Routes>
          <Route path="/analyses/:analysisId/simulate" element={<UpgradeSimulationPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText('com.example:core')).toBeTruthy();
      expect(screen.getByText('com.example:util')).toBeTruthy();
    });

    expect(screen.getByText('DISABLED / BLOCKED')).toBeTruthy();
    expect(screen.getByText('UNAVAILABLE')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Validation Disabled (Security Gate)' }).hasAttribute('disabled')).toBe(
      true,
    );

    fireEvent.click(screen.getByLabelText(/Select com\.example:core/));
    expect(screen.getByTestId('selected-count').textContent).toBe('1');
    expect(screen.getByRole('button', { name: 'Run Simulation (1 selected)' }).hasAttribute('disabled')).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: 'Select All' }));
    expect(screen.getByTestId('selected-count').textContent).toBe('2');

    expect(screen.getByRole('link', { name: 'Dependency Graph' }).getAttribute('href')).toBe(
      '/analyses/snap-1/dependencies?repositoryId=repo-1',
    );
    expect(screen.getByRole('link', { name: 'Compare Snapshots' }).getAttribute('href')).toBe(
      '/analyses/snap-1/compare?repositoryId=repo-1',
    );
    expect(screen.getByRole('link', { name: 'Impact & Risk' }).getAttribute('href')).toBe(
      '/analyses/snap-1/impact?repositoryId=repo-1',
    );
  });

  it('handles error state with retry and triggers live candidate discovery', async () => {
    const getSpy = vi
      .spyOn(api, 'getAnalysisUpgradeCandidates')
      .mockRejectedValueOnce(new Error('Network error'))
      .mockResolvedValueOnce({ analysisId: 'snap-1', candidates: [], diagnostics: [] });
    const discoverSpy = vi
      .spyOn(api, 'discoverAnalysisUpgradeCandidates')
      .mockResolvedValueOnce(CANDIDATES);

    render(
      <MemoryRouter initialEntries={['/analyses/snap-1/simulate']}>
        <Routes>
          <Route path="/analyses/:analysisId/simulate" element={<UpgradeSimulationPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toContain('Failed to load upgrade candidates.');
    });

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => {
      expect(screen.getByText('No upgrade candidates persisted yet')).toBeTruthy();
    });
    expect(getSpy).toHaveBeenCalledTimes(2);

    fireEvent.click(screen.getAllByRole('button', { name: 'Discover Upgrade Candidates' })[0]);
    await waitFor(() => {
      expect(discoverSpy).toHaveBeenCalledWith('snap-1');
      expect(screen.getByText('com.example:core')).toBeTruthy();
    });
  });
});
