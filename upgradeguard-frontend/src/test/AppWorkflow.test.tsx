// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, getAccessToken, setAccessToken } from '../api/client';
import { ProtectedRoute } from '../components/auth/ProtectedRoute';
import { AppShell } from '../components/layout/AppShell';
import { Dialog, ErrorBoundary } from '../components/ui';
import { AuthContext } from '../context/useAuth';
import { AnalysisHistoryPage } from '../pages/AnalysisHistoryPage';
import { GitHubIntegrationPage } from '../pages/GitHubIntegrationPage';
import { ProjectsPage } from '../pages/ProjectsPage';

afterEach(() => {
  cleanup();
  setAccessToken(null);
  vi.restoreAllMocks();
});

describe('Phase 9 Quality & Integration Checks', () => {
  it('redirects unauthenticated users from protected routes to /login', () => {
    render(
      <AuthContext.Provider
        value={{ user: null, isLoading: false, login: vi.fn(), register: vi.fn(), logout: vi.fn() }}
      >
        <MemoryRouter initialEntries={['/projects']}>
          <Routes>
            <Route path="/login" element={<div>Login Screen</div>} />
            <Route element={<ProtectedRoute />}>
              <Route path="/projects" element={<div>Secret Projects</div>} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    );

    expect(screen.getByText('Login Screen')).toBeTruthy();
    expect(screen.queryByText('Secret Projects')).toBeNull();
  });

  it('refreshes expired access token once on 401 and retries original request', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce({ ok: false, status: 401, json: async () => ({ error: { code: 'UNAUTHORIZED', message: 'Expired', details: [], requestId: '1' } }) })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        json: async () => ({
          data: {
            accessToken: 'fresh.jwt.token',
            tokenType: 'Bearer',
            expiresInSeconds: 900,
            user: { id: 'u1', email: 'dev@upgradeguard.dev', displayName: 'Dev', status: 'ACTIVE', createdAt: '2027-01-01T00:00:00Z' },
          },
          meta: { requestId: '2' },
        }),
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        json: async () => ({ data: [], meta: { requestId: '3' } }),
      });
    vi.stubGlobal('fetch', fetchMock);
    setAccessToken('expired.jwt.token');

    const result = await api.listProjects();
    expect(result).toEqual([]);
    expect(getAccessToken()).toBe('fresh.jwt.token');
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });

  it('navigates across Projects, Analysis History, and GitHub Integration via AppShell sidebar', async () => {
    vi.spyOn(api, 'listProjects').mockResolvedValue([]);
    vi.spyOn(api, 'listGitHubInstallations').mockResolvedValue([]);

    render(
      <AuthContext.Provider
        value={{
          user: { id: 'u1', email: 'dev@upgradeguard.dev', displayName: 'Dev User', status: 'ACTIVE', createdAt: '2027-01-01T00:00:00Z' },
          isLoading: false,
          login: vi.fn(),
          register: vi.fn(),
          logout: vi.fn(),
        }}
      >
        <MemoryRouter initialEntries={['/projects']}>
          <Routes>
            <Route element={<AppShell />}>
              <Route path="/projects" element={<ProjectsPage />} />
              <Route path="/analyses" element={<AnalysisHistoryPage />} />
              <Route path="/github" element={<GitHubIntegrationPage />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    );

    await waitFor(() => {
      expect(screen.getByText('No projects yet')).toBeTruthy();
    });

    fireEvent.click(screen.getByRole('link', { name: 'Analysis History' }));
    await waitFor(() => {
      expect(screen.getByText('Analysis History & Reports')).toBeTruthy();
    });

    fireEvent.click(screen.getByRole('link', { name: 'GitHub Integration' }));
    await waitFor(() => {
      expect(screen.getByText('GitHub App Integration')).toBeTruthy();
    });
  });

  it('moves focus into Dialog on open and catches render errors with ErrorBoundary', () => {
    const onClose = vi.fn();
    render(
      <Dialog open={true} title="Focus Check" onClose={onClose}>
        <p>Focusable dialog</p>
      </Dialog>,
    );
    expect(document.activeElement).toBe(screen.getByRole('dialog', { name: 'Focus Check' }));

    const consoleSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
    const Broken = () => {
      throw new Error('Boom');
    };
    render(
      <ErrorBoundary>
        <Broken />
      </ErrorBoundary>,
    );
    expect(screen.getByText(/Something went wrong: Boom/)).toBeTruthy();
    consoleSpy.mockRestore();
  });
});
