// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import { GitHubIntegrationPage } from '../pages/GitHubIntegrationPage';

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe('GitHubIntegrationPage', () => {
  it('displays disconnected state when no installations exist', async () => {
    vi.spyOn(api, 'listGitHubInstallations').mockResolvedValueOnce([]);
    vi.spyOn(api, 'listProjects').mockResolvedValueOnce([]);

    render(
      <MemoryRouter initialEntries={['/github']}>
        <Routes>
          <Route path="/github" element={<GitHubIntegrationPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText('Disconnected')).toBeTruthy();
      expect(screen.getByText('No GitHub App installations linked')).toBeTruthy();
    });
  });

  it('completes valid OAuth callback and displays connected installation without storing tokens', async () => {
    const setItemSpy = vi.spyOn(Storage.prototype, 'setItem');
    vi.spyOn(api, 'listGitHubInstallations').mockResolvedValueOnce([]);
    vi.spyOn(api, 'listProjects').mockResolvedValueOnce([]);
    const callbackSpy = vi.spyOn(api, 'completeGitHubCallback').mockResolvedValueOnce({
      grantId: 'grant-1',
      githubInstallationId: 98765,
      githubAccountLogin: 'acme-org',
      status: 'ACTIVE',
      connectedAt: '2027-01-02T10:00:00Z',
    });

    render(
      <MemoryRouter initialEntries={['/github?code=abc&state=xyz&installation_id=98765']}>
        <Routes>
          <Route path="/github" element={<GitHubIntegrationPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(callbackSpy).toHaveBeenCalledWith('abc', 'xyz', '98765');
      expect(screen.getByText(/Connected GitHub account "acme-org"/)).toBeTruthy();
      expect(screen.getByText('acme-org')).toBeTruthy();
    });
    expect(setItemSpy).not.toHaveBeenCalled();
  });

  it('handles canceled OAuth callback and prevents duplicate repository connection', async () => {
    vi.spyOn(api, 'listGitHubInstallations').mockResolvedValueOnce([
      {
        grantId: 'grant-1',
        githubInstallationId: 98765,
        githubAccountLogin: 'acme-org',
        status: 'ACTIVE',
        connectedAt: '2027-01-02T10:00:00Z',
      },
    ]);
    vi.spyOn(api, 'listProjects').mockResolvedValueOnce([
      {
        id: 'proj-1',
        name: 'Payments',
        description: null,
        createdAt: '2027-01-01T00:00:00Z',
        updatedAt: '2027-01-01T00:00:00Z',
      },
    ]);
    vi.spyOn(api, 'listProjectRepositories').mockResolvedValueOnce([
      {
        id: 'repo-1',
        projectId: 'proj-1',
        provider: 'GITHUB',
        providerRepositoryId: '42',
        ownerLogin: 'acme-org',
        repositoryName: 'payments-api',
        defaultBranch: 'main',
        connectionStatus: 'REVOKED',
        connectedAt: '2027-01-01T00:00:00Z',
      },
    ]);
    const connectSpy = vi.spyOn(api, 'connectRepository');

    render(
      <MemoryRouter initialEntries={['/github?error=access_denied&error_description=User%20canceled']}>
        <Routes>
          <Route path="/github" element={<GitHubIntegrationPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText(/User canceled/)).toBeTruthy();
      expect(screen.getByText(/One or more connected repositories have/i)).toBeTruthy();
    });

    fireEvent.change(screen.getByLabelText('Repository URL'), {
      target: { value: 'https://github.com/acme-org/payments-api' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Connect Repository' }));

    await waitFor(() => {
      expect(screen.getByText(/already connected to this project/i)).toBeTruthy();
    });
    expect(connectSpy).not.toHaveBeenCalled();
  });
});
