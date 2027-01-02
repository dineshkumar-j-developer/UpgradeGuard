// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import { AnalysisDetailPage } from '../pages/AnalysisDetailPage';
import { AnalysisHistoryPage } from '../pages/AnalysisHistoryPage';

const PROJECTS = [
  {
    id: 'p1',
    name: 'Core Payments',
    description: null,
    createdAt: '2027-01-01T00:00:00Z',
    updatedAt: '2027-01-02T00:00:00Z',
  },
];

const REPOS = [
  {
    id: 'r1',
    projectId: 'p1',
    provider: 'GITHUB' as const,
    providerRepositoryId: '1',
    ownerLogin: 'acme',
    repositoryName: 'payments',
    defaultBranch: 'main',
    connectionStatus: 'ACTIVE' as const,
    connectedAt: '2027-01-01T00:00:00Z',
  },
];

const SNAPSHOTS = [
  {
    id: 's1',
    repositoryId: 'r1',
    commitSha: 'aaaa1111bbbb2222',
    contextKey: 'jdk21',
    status: 'COMPLETED' as const,
    complete: true,
    moduleCount: 2,
    nodeCount: 10,
    createdAt: '2027-01-02T10:00:00Z',
  },
  {
    id: 's2',
    repositoryId: 'r1',
    commitSha: 'cccc3333dddd4444',
    contextKey: 'jdk17',
    status: 'PARTIAL' as const,
    complete: false,
    moduleCount: 1,
    nodeCount: 4,
    createdAt: '2027-01-01T10:00:00Z',
  },
];

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe('AnalysisHistoryPage & AnalysisDetailPage', () => {
  it('loads snapshots across projects/repos, filters by status, and links to all analysis views', async () => {
    vi.spyOn(api, 'listProjects').mockResolvedValueOnce(PROJECTS);
    vi.spyOn(api, 'listProjectRepositories').mockResolvedValueOnce(REPOS);
    vi.spyOn(api, 'listRepositorySnapshots').mockResolvedValueOnce(SNAPSHOTS);

    render(
      <MemoryRouter initialEntries={['/analyses']}>
        <Routes>
          <Route path="/analyses" element={<AnalysisHistoryPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText('aaaa1111')).toBeTruthy();
      expect(screen.getByText('cccc3333')).toBeTruthy();
    });

    fireEvent.change(screen.getByLabelText('Status'), { target: { value: 'PARTIAL' } });
    expect(screen.getByText('cccc3333')).toBeTruthy();
    expect(screen.queryByText('aaaa1111')).toBeNull();

    expect(screen.getByRole('link', { name: 'Details' }).getAttribute('href')).toBe('/analyses/s2?repositoryId=r1');
    expect(screen.getByRole('link', { name: 'Graph' }).getAttribute('href')).toBe(
      '/analyses/s2/dependencies?repositoryId=r1',
    );
    expect(screen.getByRole('link', { name: 'Compare' }).getAttribute('href')).toBe(
      '/analyses/s2/compare?repositoryId=r1',
    );
    expect(screen.getByRole('link', { name: 'Impact & Risk' }).getAttribute('href')).toBe(
      '/analyses/s2/impact?repositoryId=r1',
    );
  });

  it('displays partial load warning when a repository snapshot lookup fails', async () => {
    vi.spyOn(api, 'listProjects').mockResolvedValueOnce(PROJECTS);
    vi.spyOn(api, 'listProjectRepositories').mockResolvedValueOnce(REPOS);
    vi.spyOn(api, 'listRepositorySnapshots').mockRejectedValueOnce(new Error('Failed'));

    render(
      <MemoryRouter initialEntries={['/analyses']}>
        <Routes>
          <Route path="/analyses" element={<AnalysisHistoryPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText(/Partial history loaded:/i)).toBeTruthy();
      expect(screen.getByText(/Snapshots for acme\/payments/i)).toBeTruthy();
    });
  });

  it('renders snapshot details, incomplete warning, diagnostics, and honest unavailable PDF card', async () => {
    vi.spyOn(api, 'getSnapshotDetail').mockResolvedValueOnce({
      id: 's2',
      repositoryId: 'r1',
      commitSha: 'cccc3333',
      contextKey: 'jdk17',
      status: 'PARTIAL',
      complete: false,
      diagnosticsJson: '["Offline metadata warning"]',
      createdAt: '2027-01-01T10:00:00Z',
      modules: [
        {
          id: 'm1',
          sourceFile: 'pom.xml',
          moduleCoordinates: 'com.acme:payments:1.0.0',
          complete: false,
          nodes: [],
          unresolvedJson: '["com.acme:missing:1.0.0"]',
          conflictsJson: '["com.acme:shared 1.0 vs 2.0"]',
        },
      ],
    });

    render(
      <MemoryRouter initialEntries={['/analyses/s2?repositoryId=r1']}>
        <Routes>
          <Route path="/analyses/:analysisId" element={<AnalysisDetailPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText(/PDF report generation and download/i)).toBeTruthy();
      expect(screen.getByText('UNAVAILABLE')).toBeTruthy();
      expect(screen.getByText('Offline metadata warning')).toBeTruthy();
      expect(screen.getByText(/This analysis snapshot is/i)).toBeTruthy();
    });
  });
});
