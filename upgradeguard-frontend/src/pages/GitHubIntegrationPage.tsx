import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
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
import type { GitHubGrantSummaryDto, ProjectDto, RepositoryConnectionDto } from '../types/api';

function grantTone(status: string): BadgeTone {
  switch (status) {
    case 'ACTIVE':
      return 'success';
    case 'EXPIRED':
      return 'warning';
    case 'REVOKED':
      return 'danger';
    default:
      return 'unknown';
  }
}

function repoTone(status: RepositoryConnectionDto['connectionStatus']): BadgeTone {
  switch (status) {
    case 'ACTIVE':
      return 'success';
    case 'REVOKED':
      return 'danger';
    default:
      return 'neutral';
  }
}

function isSafeRedirectUrl(url: string): boolean {
  try {
    const parsed = new URL(url);
    return parsed.protocol === 'https:' || parsed.protocol === 'http:';
  } catch {
    return false;
  }
}

function normalizeGitHubSlug(url: string): string | null {
  try {
    const parsed = new URL(url.trim());
    if (parsed.hostname.toLowerCase() !== 'github.com') return null;
    const parts = parsed.pathname.replace(/\.git$/i, '').split('/').filter(Boolean);
    if (parts.length < 2) return null;
    return `${parts[0].toLowerCase()}/${parts[1].toLowerCase()}`;
  } catch {
    return null;
  }
}

export function GitHubIntegrationPage() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();

  const [installations, setInstallations] = useState<GitHubGrantSummaryDto[]>([]);
  const [projects, setProjects] = useState<ProjectDto[]>([]);
  const [repositories, setRepositories] = useState<RepositoryConnectionDto[]>([]);

  const code = searchParams.get('code');
  const state = searchParams.get('state');
  const installationId = searchParams.get('installation_id');
  const oauthError = searchParams.get('error');
  const oauthErrorDescription = searchParams.get('error_description');

  const initialCallbackError = oauthError
    ? oauthErrorDescription
      ? `GitHub authorization canceled or failed: ${oauthErrorDescription}`
      : `GitHub authorization canceled or failed (${oauthError}).`
    : (code && !state) || (!code && state)
      ? 'Invalid GitHub callback parameters: both code and state are required.'
      : null;

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [authorizing, setAuthorizing] = useState(false);
  const [callbackPending, setCallbackPending] = useState(Boolean(code && state && !oauthError));
  const [callbackSuccess, setCallbackSuccess] = useState<string | null>(null);
  const [callbackError, setCallbackError] = useState<string | null>(initialCallbackError);
  const [reloadToken, setReloadToken] = useState(0);

  const [selectedProjectId, setSelectedProjectId] = useState('');
  const [repositoryUrl, setRepositoryUrl] = useState('');
  const [connectingRepo, setConnectingRepo] = useState(false);
  const [repoMessage, setRepoMessage] = useState<string | null>(null);
  const [repoError, setRepoError] = useState<string | null>(null);

  const handledCallbackRef = useRef(false);
  const initialCallbackParamsRef = useRef({ code, state, installationId, oauthError });

  useEffect(() => {
    let active = true;
    (async () => {
      let callbackGrant: GitHubGrantSummaryDto | null = null;
      const cb = initialCallbackParamsRef.current;

      if (!handledCallbackRef.current && (cb.code || cb.state || cb.oauthError)) {
        handledCallbackRef.current = true;
        if (cb.code && cb.state && !cb.oauthError) {
          try {
            callbackGrant = await api.completeGitHubCallback(cb.code, cb.state, cb.installationId);
            if (active) {
              setCallbackSuccess(
                `Connected GitHub account "${callbackGrant.githubAccountLogin}" (${callbackGrant.status}).`,
              );
            }
          } catch (err) {
            if (active) {
              setCallbackError(
                err instanceof ApiClientError ? err.message : 'Failed to complete GitHub authorization.',
              );
            }
          } finally {
            if (active) {
              setCallbackPending(false);
              navigate('/github', { replace: true });
            }
          }
        } else {
          navigate('/github', { replace: true });
        }
      }

      try {
        const [grants, projectList] = await Promise.all([
          api.listGitHubInstallations(),
          api.listProjects().catch(() => [] as ProjectDto[]),
        ]);
        if (!active) return;

        const mergedGrants = callbackGrant
          ? [
              callbackGrant,
              ...grants.filter((g) => g.grantId !== callbackGrant!.grantId),
            ]
          : grants;
        setInstallations(mergedGrants);
        setProjects(projectList);
        if (projectList.length > 0) {
          setSelectedProjectId((current) => current || projectList[0].id);
        }

        const repoLists = await Promise.all(
          projectList.map((p) => api.listProjectRepositories(p.id).catch(() => [] as RepositoryConnectionDto[])),
        );
        if (!active) return;
        setRepositories(repoLists.flat());
        setError(null);
      } catch (err) {
        if (active) {
          setError(err instanceof ApiClientError ? err.message : 'Failed to load GitHub connection status.');
        }
      } finally {
        if (active) {
          setLoading(false);
        }
      }
    })();

    return () => {
      active = false;
    };
  }, [navigate, reloadToken]);

  const handleConnectGitHub = async () => {
    if (authorizing) return;
    setAuthorizing(true);
    setCallbackError(null);
    try {
      const { authorizationUrl } = await api.getGitHubAuthorizeUrl();
      if (!isSafeRedirectUrl(authorizationUrl)) {
        throw new Error('Backend returned an invalid GitHub authorization URL.');
      }
      window.location.assign(authorizationUrl);
    } catch (err) {
      setCallbackError(
        err instanceof ApiClientError
          ? err.message
          : err instanceof Error
            ? err.message
            : 'Unable to initiate GitHub authorization.',
      );
      setAuthorizing(false);
    }
  };

  const handleConnectRepo = async (event: FormEvent) => {
    event.preventDefault();
    setRepoError(null);
    setRepoMessage(null);

    if (!selectedProjectId) {
      setRepoError('Create or select a project before connecting a repository.');
      return;
    }

    const slug = normalizeGitHubSlug(repositoryUrl);
    if (slug) {
      const duplicate = repositories.find(
        (r) =>
          r.projectId === selectedProjectId &&
          `${r.ownerLogin.toLowerCase()}/${r.repositoryName.toLowerCase()}` === slug,
      );
      if (duplicate) {
        setRepoError(`Repository ${duplicate.ownerLogin}/${duplicate.repositoryName} is already connected to this project.`);
        return;
      }
    }

    setConnectingRepo(true);
    try {
      const connected = await api.connectRepository(selectedProjectId, repositoryUrl.trim());
      setRepositories((prev) => [...prev, connected]);
      setRepositoryUrl('');
      setRepoMessage(`Connected repository ${connected.ownerLogin}/${connected.repositoryName}.`);
    } catch (err) {
      setRepoError(err instanceof ApiClientError ? err.message : 'Failed to connect repository.');
    } finally {
      setConnectingRepo(false);
    }
  };

  const handleRetry = () => {
    setLoading(true);
    setError(null);
    setReloadToken((n) => n + 1);
  };

  const hasActiveGrant = installations.some((g) => g.status === 'ACTIVE');
  const hasRevokedRepo = repositories.some((r) => r.connectionStatus === 'REVOKED');

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-5)' }}>
      <PageHeader
        title="GitHub App Integration"
        subtitle="Authorize your GitHub App installation and manage connected Maven repositories."
        actions={
          <Button variant="primary" disabled={authorizing || callbackPending} onClick={() => void handleConnectGitHub()}>
            {authorizing ? 'Redirecting to GitHub...' : hasActiveGrant ? 'Reconnect GitHub' : 'Connect GitHub'}
          </Button>
        }
      />

      {callbackPending && <LoadingState message="Completing GitHub authorization callback..." />}
      {callbackSuccess && <SuccessBanner message={callbackSuccess} onDismiss={() => setCallbackSuccess(null)} />}
      {callbackError && <ErrorBanner message={callbackError} onDismiss={() => setCallbackError(null)} />}

      {loading && <LoadingState message="Loading GitHub installations..." />}
      {!loading && error && <ErrorState message={error} onRetry={handleRetry} />}

      {!loading && !error && (
        <>
          <Card>
            <CardHeader>
              <h2>GitHub Connection &amp; Installations</h2>
              <Badge tone={hasActiveGrant ? 'success' : 'neutral'}>
                {hasActiveGrant ? 'Connected' : 'Disconnected'}
              </Badge>
            </CardHeader>
            <CardBody style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-4)' }}>
              {installations.length === 0 ? (
                <EmptyState
                  title="No GitHub App installations linked"
                  description="Connect your GitHub account to authorize read-only access to selected Maven repositories."
                  action={
                    <Button variant="primary" disabled={authorizing} onClick={() => void handleConnectGitHub()}>
                      Connect GitHub
                    </Button>
                  }
                />
              ) : (
                <DataTableContainer>
                  <DataTable>
                    <thead>
                      <tr>
                        <th>GitHub Account</th>
                        <th>Installation ID</th>
                        <th>Status</th>
                        <th>Connected At</th>
                      </tr>
                    </thead>
                    <tbody>
                      {installations.map((inst) => (
                        <tr key={inst.grantId}>
                          <td style={{ fontWeight: 600 }}>{inst.githubAccountLogin}</td>
                          <td>
                            <code>{inst.githubInstallationId ?? '—'}</code>
                          </td>
                          <td>
                            <Badge tone={grantTone(inst.status)}>{inst.status}</Badge>
                          </td>
                          <td style={{ color: 'var(--ug-text-secondary)' }}>
                            {new Date(inst.connectedAt).toLocaleString()}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </DataTable>
                </DataTableContainer>
              )}

              <p style={{ fontSize: '0.8rem', color: 'var(--ug-text-muted)' }}>
                OAuth tokens and GitHub App private keys are managed exclusively on the backend and are never exposed to
                browser storage. Installation repository listing and grant revocation endpoints are not yet implemented
                in <code>GitHubAuthController</code>.
              </p>
            </CardBody>
          </Card>

          <Card>
            <CardHeader>
              <h2>Connected Repositories</h2>
              <Badge tone="neutral">{repositories.length} connected</Badge>
            </CardHeader>
            <CardBody style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-4)' }}>
              {hasRevokedRepo && (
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
                    One or more connected repositories have <strong>REVOKED</strong> permissions. Reconnect GitHub to
                    restore access.
                  </span>
                </div>
              )}

              {repoMessage && <SuccessBanner message={repoMessage} onDismiss={() => setRepoMessage(null)} />}
              {repoError && <ErrorBanner message={repoError} onDismiss={() => setRepoError(null)} />}

              {projects.length === 0 ? (
                <EmptyState
                  title="No projects available"
                  description="Create a project first before connecting a GitHub repository."
                  action={
                    <Link to="/projects">
                      <Button variant="secondary" size="sm">
                        Go to Projects
                      </Button>
                    </Link>
                  }
                />
              ) : (
                <form onSubmit={handleConnectRepo} className="ug-compare-form">
                  <div style={{ minWidth: '220px' }}>
                    <Select
                      id="github-target-project"
                      label="Project"
                      value={selectedProjectId}
                      onChange={(e) => setSelectedProjectId(e.target.value)}
                    >
                      {projects.map((p) => (
                        <option key={p.id} value={p.id}>
                          {p.name}
                        </option>
                      ))}
                    </Select>
                  </div>
                  <div style={{ minWidth: '260px', flex: 1 }}>
                    <Input
                      id="github-repo-url"
                      label="Repository URL"
                      type="url"
                      required
                      placeholder="https://github.com/owner/repo"
                      value={repositoryUrl}
                      onChange={(e) => setRepositoryUrl(e.target.value)}
                    />
                  </div>
                  <Button variant="primary" type="submit" disabled={connectingRepo}>
                    {connectingRepo ? 'Connecting...' : 'Connect Repository'}
                  </Button>
                </form>
              )}

              {repositories.length > 0 && (
                <DataTableContainer>
                  <DataTable>
                    <thead>
                      <tr>
                        <th>Repository</th>
                        <th>Default Branch</th>
                        <th>Status</th>
                        <th>Connected</th>
                      </tr>
                    </thead>
                    <tbody>
                      {repositories.map((repo) => (
                        <tr key={repo.id}>
                          <td style={{ fontWeight: 600 }}>
                            {repo.ownerLogin}/{repo.repositoryName}
                          </td>
                          <td>
                            <code>{repo.defaultBranch}</code>
                          </td>
                          <td>
                            <Badge tone={repoTone(repo.connectionStatus)}>{repo.connectionStatus}</Badge>
                          </td>
                          <td style={{ color: 'var(--ug-text-secondary)' }}>
                            {new Date(repo.connectedAt).toLocaleDateString()}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </DataTable>
                </DataTableContainer>
              )}
            </CardBody>
          </Card>
        </>
      )}
    </div>
  );
}
