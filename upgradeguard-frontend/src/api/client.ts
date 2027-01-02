import type {
  ApiEnvelope,
  AuthResponse,
  DependencyDiffResponseDto,
  DependencyGraphResponseDto,
  DiscoveryDto,
  ErrorEnvelope,
  GitHubAuthorizeResponseDto,
  GitHubGrantSummaryDto,
  PagedResponse,
  ProjectDto,
  RepositoryConnectionDto,
  SnapshotDetailDto,
  SnapshotSummaryDto,
  UpgradeCandidatesResponseDto,
  UserDto,
} from '../types/api';

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL as string | undefined) ?? 'http://localhost:8080/api/v1';

// In-memory access token only (never persisted to localStorage or sessionStorage per ADR-001)
let inMemoryAccessToken: string | null = null;
let refreshPromise: Promise<AuthResponse | null> | null = null;

export function setAccessToken(token: string | null): void {
  inMemoryAccessToken = token;
}

export function getAccessToken(): string | null {
  return inMemoryAccessToken;
}

export class ApiClientError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details: Array<{ field: string; reason: string }>;

  constructor(status: number, code: string, message: string, details: Array<{ field: string; reason: string }> = []) {
    super(message);
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

async function parseError(response: Response): Promise<ApiClientError> {
  try {
    const body = (await response.json()) as ErrorEnvelope;
    if (body?.error) {
      return new ApiClientError(response.status, body.error.code, body.error.message, body.error.details ?? []);
    }
  } catch {
    // Fallback when body is not JSON
  }
  return new ApiClientError(response.status, 'HTTP_ERROR', `Request failed with status ${response.status}`);
}

export async function refreshSession(): Promise<AuthResponse | null> {
  if (!refreshPromise) {
    refreshPromise = (async () => {
      try {
        const res = await fetch(`${API_BASE_URL}/auth/refresh`, {
          method: 'POST',
          credentials: 'include',
          headers: { Accept: 'application/json' },
        });
        if (!res.ok) {
          inMemoryAccessToken = null;
          return null;
        }
        const envelope = (await res.json()) as ApiEnvelope<AuthResponse>;
        inMemoryAccessToken = envelope.data.accessToken;
        return envelope.data;
      } catch {
        inMemoryAccessToken = null;
        return null;
      } finally {
        refreshPromise = null;
      }
    })();
  }
  return refreshPromise;
}

async function requestEnvelope<T>(path: string, init: RequestInit = {}, retryOn401 = true): Promise<ApiEnvelope<T>> {
  const headers = new Headers(init.headers);
  headers.set('Accept', 'application/json');
  if (init.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  if (inMemoryAccessToken) {
    headers.set('Authorization', `Bearer ${inMemoryAccessToken}`);
  }

  const response = await fetch(`${API_BASE_URL}${path}`, {
    ...init,
    headers,
    credentials: path.startsWith('/auth') ? 'include' : 'same-origin',
  });

  if (response.status === 401 && retryOn401 && !path.startsWith('/auth/')) {
    const refreshed = await refreshSession();
    if (refreshed) {
      return requestEnvelope<T>(path, init, false);
    }
  }

  if (!response.ok) {
    throw await parseError(response);
  }

  if (response.status === 204) {
    return { data: undefined as T, meta: { requestId: '' } };
  }

  return (await response.json()) as ApiEnvelope<T>;
}

async function request<T>(path: string, init: RequestInit = {}, retryOn401 = true): Promise<T> {
  const envelope = await requestEnvelope<T>(path, init, retryOn401);
  return envelope.data;
}

export const api = {
  register: (email: string, password: string, displayName: string) =>
    request<AuthResponse>('/auth/register', {
      method: 'POST',
      body: JSON.stringify({ email, password, displayName }),
    }, false),

  login: (email: string, password: string) =>
    request<AuthResponse>('/auth/login', {
      method: 'POST',
      body: JSON.stringify({ email, password }),
    }, false),

  logout: () => request<void>('/auth/logout', { method: 'POST' }, false),

  me: () => request<UserDto>('/users/me'),

  listProjects: (page = 0, size = 50) =>
    request<ProjectDto[]>(`/projects?page=${page}&size=${size}`),

  createProject: (name: string, description: string) =>
    request<ProjectDto>('/projects', {
      method: 'POST',
      body: JSON.stringify({ name, description }),
    }),

  listProjectRepositories: (projectId: string) =>
    request<RepositoryConnectionDto[]>(`/projects/${projectId}/repositories`),

  connectRepository: (projectId: string, repositoryUrl: string) =>
    request<RepositoryConnectionDto>(`/projects/${projectId}/repositories`, {
      method: 'POST',
      body: JSON.stringify({ repositoryUrl }),
    }),

  discoverRepository: (repositoryId: string) =>
    request<DiscoveryDto>(`/repositories/${repositoryId}/discovery`),

  runRepositoryAnalysis: (repositoryId: string, commitSha?: string) =>
    request<SnapshotDetailDto>(`/repositories/${repositoryId}/analyses`, {
      method: 'POST',
      body: JSON.stringify(commitSha ? { commitSha } : {}),
    }),

  listRepositorySnapshots: (repositoryId: string) =>
    request<SnapshotSummaryDto[]>(`/repositories/${repositoryId}/analyses`),

  getSnapshotDetail: (repositoryId: string, snapshotId: string) =>
    request<SnapshotDetailDto>(`/repositories/${repositoryId}/analyses/${snapshotId}`),

  getAnalysisDependencies: async (
    analysisId: string,
    options: { module?: string; page?: number; size?: number } = {},
  ): Promise<PagedResponse<DependencyGraphResponseDto>> => {
    const params = new URLSearchParams();
    if (options.module && options.module.trim().length > 0) {
      params.set('module', options.module.trim());
    }
    params.set('page', String(options.page ?? 0));
    params.set('size', String(options.size ?? 50));
    const envelope = await requestEnvelope<DependencyGraphResponseDto>(
      `/analyses/${encodeURIComponent(analysisId)}/dependencies?${params.toString()}`,
    );
    return {
      data: envelope.data,
      pagination: envelope.meta?.pagination ?? null,
    };
  },

  getAnalysisUpgradeCandidates: (analysisId: string) =>
    request<UpgradeCandidatesResponseDto>(
      `/analyses/${encodeURIComponent(analysisId)}/upgrade-candidates`,
    ),

  discoverAnalysisUpgradeCandidates: (analysisId: string) =>
    request<UpgradeCandidatesResponseDto>(
      `/analyses/${encodeURIComponent(analysisId)}/upgrade-candidates/discover`,
      { method: 'POST' },
    ),

  getAnalysisDiff: async (
    baselineAnalysisId: string,
    compareToAnalysisId: string,
    options: { page?: number; size?: number } = {},
  ): Promise<PagedResponse<DependencyDiffResponseDto>> => {
    const params = new URLSearchParams();
    params.set('compareTo', compareToAnalysisId);
    params.set('page', String(options.page ?? 0));
    params.set('size', String(options.size ?? 50));
    const envelope = await requestEnvelope<DependencyDiffResponseDto>(
      `/analyses/${encodeURIComponent(baselineAnalysisId)}/diff?${params.toString()}`,
    );
    return {
      data: envelope.data,
      pagination: envelope.meta?.pagination ?? null,
    };
  },

  getGitHubAuthorizeUrl: () =>
    request<GitHubAuthorizeResponseDto>('/github/authorize'),

  completeGitHubCallback: (code: string, state: string, installationId?: string | null) => {
    const params = new URLSearchParams();
    params.set('code', code);
    params.set('state', state);
    if (installationId) {
      params.set('installation_id', installationId);
    }
    return request<GitHubGrantSummaryDto>(`/github/callback?${params.toString()}`);
  },

  listGitHubInstallations: () =>
    request<GitHubGrantSummaryDto[]>('/github/installations'),
};
