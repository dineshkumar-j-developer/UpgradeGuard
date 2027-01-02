// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import { ProjectsPage } from '../pages/ProjectsPage';
import type { ProjectDto, RepositoryConnectionDto, SnapshotSummaryDto } from '../types/api';

const PROJECT: ProjectDto = {
  id: 'proj-1',
  name: 'Core Payments',
  description: 'Primary Maven service',
  createdAt: '2027-01-01T00:00:00Z',
  updatedAt: '2027-01-02T00:00:00Z',
};

const REPO: RepositoryConnectionDto = {
  id: 'repo-1',
  projectId: 'proj-1',
  provider: 'GITHUB',
  providerRepositoryId: '12345',
  ownerLogin: 'acme',
  repositoryName: 'payments-api',
  defaultBranch: 'main',
  connectionStatus: 'ACTIVE',
  connectedAt: '2027-01-01T00:00:00Z',
};

const SNAPSHOT: SnapshotSummaryDto = {
  id: 'snap-1',
  repositoryId: 'repo-1',
  commitSha: 'abc123',
  contextKey: 'baseline-jdk21',
  status: 'COMPLETED',
  complete: true,
  moduleCount: 2,
  nodeCount: 14,
  createdAt: '2027-01-02T00:00:00Z',
};

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe('ProjectsPage', () => {
  it('renders empty state and creates a project via dialog', async () => {
    vi.spyOn(api, 'listProjects').mockResolvedValueOnce([]);
    const createSpy = vi.spyOn(api, 'createProject').mockResolvedValueOnce(PROJECT);
    vi.spyOn(api, 'listProjectRepositories').mockResolvedValueOnce([]);

    render(
      <MemoryRouter>
        <ProjectsPage />
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText('No projects yet')).toBeTruthy();
    });

    fireEvent.click(screen.getAllByRole('button', { name: 'Create Project' })[0]);
    expect(screen.getByRole('dialog', { name: 'Create Project' })).toBeTruthy();

    fireEvent.change(screen.getByLabelText('Project Name'), { target: { value: 'Core Payments' } });
    fireEvent.click(screen.getAllByRole('button', { name: 'Create Project' }).at(-1)!);

    await waitFor(() => {
      expect(createSpy).toHaveBeenCalledWith('Core Payments', '');
      expect(screen.getByText('Project "Core Payments" created.')).toBeTruthy();
    });
  });

  it('loads projects, repositories, snapshots, and navigates to graph and compare', async () => {
    vi.spyOn(api, 'listProjects').mockResolvedValueOnce([PROJECT]);
    vi.spyOn(api, 'listProjectRepositories').mockResolvedValueOnce([REPO]);
    vi.spyOn(api, 'listRepositorySnapshots').mockResolvedValueOnce([SNAPSHOT]);

    render(
      <MemoryRouter>
        <ProjectsPage />
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByRole('cell', { name: 'acme/payments-api' })).toBeTruthy();
      expect(screen.getByText('baseline-jdk21')).toBeTruthy();
    });

    expect(screen.getByRole('link', { name: 'Graph' }).getAttribute('href')).toBe(
      '/analyses/snap-1/dependencies?repositoryId=repo-1',
    );
    expect(screen.getByRole('link', { name: 'Compare' }).getAttribute('href')).toBe(
      '/analyses/snap-1/compare?repositoryId=repo-1',
    );
  });

  it('keeps focus on Project Name and Description inputs while typing continuously in Create Project dialog', async () => {
    vi.spyOn(api, 'listProjects').mockResolvedValueOnce([]);
    const createSpy = vi.spyOn(api, 'createProject').mockResolvedValueOnce(PROJECT);
    vi.spyOn(api, 'listProjectRepositories').mockResolvedValueOnce([]);

    render(
      <MemoryRouter>
        <ProjectsPage />
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText('No projects yet')).toBeTruthy();
    });

    fireEvent.click(screen.getAllByRole('button', { name: 'Create Project' })[0]);

    const nameInput = screen.getByLabelText('Project Name') as HTMLInputElement;
    const descInput = screen.getByLabelText('Description') as HTMLInputElement;

    nameInput.focus();
    expect(document.activeElement).toBe(nameInput);

    for (const partial of ['C', 'Co', 'Cor', 'Core', 'Core Payments']) {
      fireEvent.change(nameInput, { target: { value: partial } });
      expect(document.activeElement).toBe(nameInput);
      expect(nameInput.value).toBe(partial);
    }

    descInput.focus();
    expect(document.activeElement).toBe(descInput);

    for (const partial of ['P', 'Pr', 'Primary Maven service']) {
      fireEvent.change(descInput, { target: { value: partial } });
      expect(document.activeElement).toBe(descInput);
      expect(descInput.value).toBe(partial);
    }

    fireEvent.click(screen.getAllByRole('button', { name: 'Create Project' }).at(-1)!);

    await waitFor(() => {
      expect(createSpy).toHaveBeenCalledWith('Core Payments', 'Primary Maven service');
      expect(screen.getByText('Project "Core Payments" created.')).toBeTruthy();
    });
  });
});
