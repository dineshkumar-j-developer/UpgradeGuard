import { useEffect, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { api, ApiClientError } from '../api/client';
import {
  Badge,
  Button,
  Card,
  CardBody,
  CardHeader,
  DataTable,
  DataTableContainer,
  Dialog,
  EmptyState,
  ErrorBanner,
  Input,
  LoadingState,
  PageHeader,
  SuccessBanner,
  type BadgeTone,
} from '../components/ui';
import type {
  DiscoveryDto,
  ProjectDto,
  RepositoryConnectionDto,
  SnapshotDetailDto,
  SnapshotSummaryDto,
} from '../types/api';

type StageState = 'IDLE' | 'RUNNING' | 'DONE' | 'FAILED';

function connectionTone(status: RepositoryConnectionDto['connectionStatus']): BadgeTone {
  switch (status) {
    case 'ACTIVE':
      return 'success';
    case 'REVOKED':
      return 'danger';
    default:
      return 'neutral';
  }
}

function snapshotTone(status: SnapshotSummaryDto['status']): BadgeTone {
  switch (status) {
    case 'COMPLETED':
      return 'success';
    case 'PARTIAL':
      return 'warning';
    case 'FAILED':
      return 'danger';
    default:
      return 'neutral';
  }
}

function stageTone(stage: StageState): BadgeTone {
  switch (stage) {
    case 'RUNNING':
      return 'primary';
    case 'DONE':
      return 'success';
    case 'FAILED':
      return 'danger';
    default:
      return 'neutral';
  }
}

export function ProjectsPage() {
  const [projects, setProjects] = useState<ProjectDto[]>([]);
  const [selectedProjectId, setSelectedProjectId] = useState<string | null>(null);
  const [repositories, setRepositories] = useState<RepositoryConnectionDto[]>([]);
  const [selectedRepoId, setSelectedRepoId] = useState<string | null>(null);
  const [discovery, setDiscovery] = useState<DiscoveryDto | null>(null);
  const [snapshots, setSnapshots] = useState<SnapshotSummaryDto[]>([]);
  const [activeSnapshot, setActiveSnapshot] = useState<SnapshotDetailDto | null>(null);
  const [analysisStage, setAnalysisStage] = useState<StageState>('IDLE');

  const [projectDialogOpen, setProjectDialogOpen] = useState(false);
  const [repoDialogOpen, setRepoDialogOpen] = useState(false);

  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [creatingProject, setCreatingProject] = useState(false);
  const [projectDialogError, setProjectDialogError] = useState<string | null>(null);

  const [repositoryUrl, setRepositoryUrl] = useState('');
  const [connectingRepo, setConnectingRepo] = useState(false);
  const [repoDialogError, setRepoDialogError] = useState<string | null>(null);

  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadingRepos, setLoadingRepos] = useState(false);
  const [loadingSnapshots, setLoadingSnapshots] = useState(false);

  useEffect(() => {
    let active = true;
    (async () => {
      try {
        const list = await api.listProjects();
        if (!active) return;
        setProjects(list);
        if (list.length > 0) {
          setSelectedProjectId((current) => current ?? list[0].id);
        }
      } catch (err) {
        if (active) {
          setError(err instanceof ApiClientError ? err.message : 'Failed to load projects.');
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
  }, []);

  useEffect(() => {
    if (!selectedProjectId) return;
    let active = true;
    api
      .listProjectRepositories(selectedProjectId)
      .then((list) => {
        if (!active) return;
        setRepositories(list);
        setSelectedRepoId((current) =>
          current && list.some((r) => r.id === current) ? current : list[0]?.id ?? null,
        );
      })
      .catch((err) => {
        if (active) {
          setError(err instanceof ApiClientError ? err.message : 'Failed to load repositories.');
        }
      })
      .finally(() => {
        if (active) setLoadingRepos(false);
      });
    return () => {
      active = false;
    };
  }, [selectedProjectId]);

  useEffect(() => {
    if (!selectedRepoId) return;
    let active = true;
    api
      .listRepositorySnapshots(selectedRepoId)
      .then((list) => {
        if (active) setSnapshots(list);
      })
      .catch((err) => {
        if (active) {
          setError(err instanceof ApiClientError ? err.message : 'Failed to load analysis history.');
        }
      })
      .finally(() => {
        if (active) setLoadingSnapshots(false);
      });
    return () => {
      active = false;
    };
  }, [selectedRepoId]);

  const selectedProject = projects.find((p) => p.id === selectedProjectId) ?? null;
  const selectedRepo = repositories.find((r) => r.id === selectedRepoId) ?? null;

  const handleSelectProject = (projectId: string) => {
    if (projectId === selectedProjectId) return;
    setLoadingRepos(true);
    setRepositories([]);
    setSelectedRepoId(null);
    setDiscovery(null);
    setSnapshots([]);
    setActiveSnapshot(null);
    setAnalysisStage('IDLE');
    setSelectedProjectId(projectId);
  };

  const handleSelectRepo = (repoId: string) => {
    if (repoId === selectedRepoId) return;
    setLoadingSnapshots(true);
    setDiscovery(null);
    setSnapshots([]);
    setActiveSnapshot(null);
    setAnalysisStage('IDLE');
    setSelectedRepoId(repoId);
  };

  const handleCreateProject = async (e: FormEvent) => {
    e.preventDefault();
    setProjectDialogError(null);
    setSuccess(null);
    setCreatingProject(true);
    try {
      const created = await api.createProject(name.trim(), description.trim());
      setProjects((prev) => [created, ...prev]);
      setSelectedProjectId(created.id);
      setRepositories([]);
      setSelectedRepoId(null);
      setSnapshots([]);
      setActiveSnapshot(null);
      setDiscovery(null);
      setName('');
      setDescription('');
      setProjectDialogOpen(false);
      setSuccess(`Project "${created.name}" created.`);
    } catch (err) {
      setProjectDialogError(err instanceof ApiClientError ? err.message : 'Failed to create project.');
    } finally {
      setCreatingProject(false);
    }
  };

  const handleConnectRepo = async (e: FormEvent) => {
    e.preventDefault();
    if (!selectedProjectId) return;
    setRepoDialogError(null);
    setSuccess(null);
    setConnectingRepo(true);
    try {
      const connected = await api.connectRepository(selectedProjectId, repositoryUrl.trim());
      setRepositories((prev) => [...prev, connected]);
      setSelectedRepoId(connected.id);
      setRepositoryUrl('');
      setRepoDialogOpen(false);
      setSuccess(`Repository ${connected.ownerLogin}/${connected.repositoryName} connected.`);
    } catch (err) {
      setRepoDialogError(err instanceof ApiClientError ? err.message : 'Failed to connect repository.');
    } finally {
      setConnectingRepo(false);
    }
  };

  const handleDiscover = async () => {
    if (!selectedRepoId || analysisStage === 'RUNNING') return;
    setError(null);
    setSuccess(null);
    setDiscovery(null);
    setAnalysisStage('RUNNING');
    try {
      const result = await api.discoverRepository(selectedRepoId);
      setDiscovery(result);
      setAnalysisStage('DONE');
      setSuccess(`Discovered ${result.pomFiles.length} POM file(s) (${result.buildTool}).`);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Maven discovery failed.');
      setAnalysisStage('FAILED');
    }
  };

  const handleRunAnalysis = async () => {
    if (!selectedRepoId || analysisStage === 'RUNNING') return;
    setError(null);
    setSuccess(null);
    setAnalysisStage('RUNNING');
    try {
      const detail = await api.runRepositoryAnalysis(selectedRepoId);
      setActiveSnapshot(detail);
      const updatedList = await api.listRepositorySnapshots(selectedRepoId);
      setSnapshots(updatedList);
      setAnalysisStage('DONE');
      setSuccess(`Snapshot saved with status ${detail.status}.`);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Maven analysis failed.');
      setAnalysisStage('FAILED');
    }
  };

  const handleOpenSnapshot = async (snapshotId: string) => {
    if (!selectedRepoId) return;
    setError(null);
    try {
      const detail = await api.getSnapshotDetail(selectedRepoId, snapshotId);
      setActiveSnapshot(detail);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to load snapshot details.');
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-5)' }}>
      <PageHeader
        title="Projects & Repositories"
        subtitle="Manage Maven projects, connected GitHub repositories, discovery, and analysis snapshots."
        actions={
          <Button variant="primary" onClick={() => setProjectDialogOpen(true)}>
            Create Project
          </Button>
        }
      />

      {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}
      {success && <SuccessBanner message={success} onDismiss={() => setSuccess(null)} />}

      <Card>
        <CardHeader>
          <h2>Your Projects</h2>
          <Badge tone="neutral">{projects.length} total</Badge>
        </CardHeader>
        <CardBody>
          {loading ? (
            <LoadingState message="Loading projects..." />
          ) : projects.length === 0 ? (
            <EmptyState
              title="No projects yet"
              description="Create your first project to connect a GitHub repository and analyze Maven dependencies."
              action={
                <Button variant="primary" onClick={() => setProjectDialogOpen(true)}>
                  Create Project
                </Button>
              }
            />
          ) : (
            <div
              style={{
                display: 'grid',
                gridTemplateColumns: 'repeat(auto-fill, minmax(240px, 1fr))',
                gap: 'var(--ug-space-3)',
              }}
            >
              {projects.map((p) => {
                const isSelected = p.id === selectedProjectId;
                return (
                  <button
                    key={p.id}
                    type="button"
                    aria-pressed={isSelected}
                    onClick={() => handleSelectProject(p.id)}
                    style={{
                      textAlign: 'left',
                      padding: 'var(--ug-space-4)',
                      borderRadius: 'var(--ug-radius-md)',
                      border: `1px solid ${isSelected ? 'var(--ug-primary-600)' : 'var(--ug-border)'}`,
                      background: isSelected ? 'var(--ug-primary-50)' : 'var(--ug-surface)',
                      cursor: 'pointer',
                      display: 'flex',
                      flexDirection: 'column',
                      gap: '0.35rem',
                    }}
                  >
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '0.5rem' }}>
                      <strong style={{ color: 'var(--ug-text-primary)' }}>{p.name}</strong>
                      {isSelected && <Badge tone="primary">Selected</Badge>}
                    </div>
                    <span style={{ fontSize: '0.8rem', color: 'var(--ug-text-secondary)' }}>
                      {p.description || 'No description'}
                    </span>
                    <span style={{ fontSize: '0.72rem', color: 'var(--ug-text-muted)' }}>
                      Updated {new Date(p.updatedAt).toLocaleDateString()}
                    </span>
                  </button>
                );
              })}
            </div>
          )}
        </CardBody>
      </Card>

      {selectedProject && (
        <Card>
          <CardHeader>
            <div>
              <h2>Connected Repositories</h2>
              <p style={{ fontSize: '0.8rem', color: 'var(--ug-text-secondary)', marginTop: '0.15rem' }}>
                Project: <strong>{selectedProject.name}</strong>
              </p>
            </div>
            <Button variant="primary" size="sm" onClick={() => setRepoDialogOpen(true)}>
              Connect Repository
            </Button>
          </CardHeader>
          <CardBody>
            {loadingRepos ? (
              <LoadingState message="Loading repositories..." />
            ) : repositories.length === 0 ? (
              <EmptyState
                title="No repositories connected"
                description="Connect a GitHub repository URL to discover Maven modules and run dependency analysis."
                action={
                  <Button variant="secondary" onClick={() => setRepoDialogOpen(true)}>
                    Connect Repository
                  </Button>
                }
              />
            ) : (
              <DataTableContainer>
                <DataTable>
                  <thead>
                    <tr>
                      <th>Repository</th>
                      <th>Default Branch</th>
                      <th>Status</th>
                      <th>Connected</th>
                      <th>Action</th>
                    </tr>
                  </thead>
                  <tbody>
                    {repositories.map((r) => {
                      const isSelected = r.id === selectedRepoId;
                      return (
                        <tr
                          key={r.id}
                          style={{ background: isSelected ? 'var(--ug-primary-50)' : undefined }}
                        >
                          <td style={{ fontWeight: 600 }}>
                            {r.ownerLogin}/{r.repositoryName}
                          </td>
                          <td>
                            <code>{r.defaultBranch}</code>
                          </td>
                          <td>
                            <Badge tone={connectionTone(r.connectionStatus)}>{r.connectionStatus}</Badge>
                          </td>
                          <td style={{ color: 'var(--ug-text-secondary)' }}>
                            {new Date(r.connectedAt).toLocaleDateString()}
                          </td>
                          <td>
                            <Button
                              variant={isSelected ? 'primary' : 'secondary'}
                              size="sm"
                              aria-pressed={isSelected}
                              onClick={() => handleSelectRepo(r.id)}
                            >
                              {isSelected ? 'Selected' : 'Select'}
                            </Button>
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </DataTable>
              </DataTableContainer>
            )}
          </CardBody>
        </Card>
      )}

      {selectedRepo && (
        <Card>
          <CardHeader>
            <div>
              <h2>Maven Analysis</h2>
              <p style={{ fontSize: '0.8rem', color: 'var(--ug-text-secondary)', marginTop: '0.15rem' }}>
                Repository: <strong>{selectedRepo.ownerLogin}/{selectedRepo.repositoryName}</strong>
              </p>
            </div>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', flexWrap: 'wrap' }}>
              <span role="status" style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', fontSize: '0.8rem' }}>
                Status: <Badge tone={stageTone(analysisStage)}>{analysisStage}</Badge>
              </span>
              <Button variant="secondary" size="sm" disabled={analysisStage === 'RUNNING'} onClick={() => void handleDiscover()}>
                Discover Maven POMs
              </Button>
              <Button variant="primary" size="sm" disabled={analysisStage === 'RUNNING'} onClick={() => void handleRunAnalysis()}>
                {analysisStage === 'RUNNING' ? 'Analyzing...' : 'Run Analysis & Save Snapshot'}
              </Button>
            </div>
          </CardHeader>
          <CardBody style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-5)' }}>
            {discovery && (
              <div
                style={{
                  padding: 'var(--ug-space-4)',
                  borderRadius: 'var(--ug-radius-md)',
                  border: '1px solid var(--ug-border)',
                  background: 'var(--ug-surface-subtle)',
                  display: 'flex',
                  flexDirection: 'column',
                  gap: '0.5rem',
                }}
              >
                <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', flexWrap: 'wrap' }}>
                  <h3>Discovery Result</h3>
                  <Badge tone="primary">{discovery.buildTool}</Badge>
                  <Badge tone="neutral">{discovery.pomFiles.length} POM(s)</Badge>
                  <Badge tone="neutral">{discovery.profiles.length} profile(s)</Badge>
                </div>
                {discovery.pomFiles.length > 0 && (
                  <ul style={{ margin: 0, paddingLeft: '1.25rem', fontSize: '0.85rem' }}>
                    {discovery.pomFiles.map((f) => (
                      <li key={f.path}>
                        <code>{f.path}</code> ({f.role}, {f.packaging})
                      </li>
                    ))}
                  </ul>
                )}
                {discovery.diagnostics.length > 0 && (
                  <ul style={{ margin: 0, paddingLeft: '1.25rem', fontSize: '0.85rem', color: 'var(--ug-warning-700)' }}>
                    {discovery.diagnostics.map((d, i) => (
                      <li key={i}>{d}</li>
                    ))}
                  </ul>
                )}
              </div>
            )}

            <div style={{ display: 'flex', flexDirection: 'column', gap: '0.75rem' }}>
              <h3>Persisted Snapshots</h3>
              {loadingSnapshots ? (
                <LoadingState message="Loading analysis history..." />
              ) : snapshots.length === 0 ? (
                <EmptyState
                  title="No snapshots yet"
                  description="Run an analysis above to persist a dependency graph snapshot for this repository."
                />
              ) : (
                <DataTableContainer>
                  <DataTable>
                    <thead>
                      <tr>
                        <th>Status</th>
                        <th>Context</th>
                        <th>Modules</th>
                        <th>Nodes</th>
                        <th>Created</th>
                        <th>Actions</th>
                      </tr>
                    </thead>
                    <tbody>
                      {snapshots.map((s) => (
                        <tr key={s.id}>
                          <td>
                            <Badge tone={snapshotTone(s.status)}>{s.status}</Badge>
                          </td>
                          <td>
                            <code>{s.contextKey}</code>
                          </td>
                          <td>{s.moduleCount}</td>
                          <td>{s.nodeCount}</td>
                          <td style={{ color: 'var(--ug-text-secondary)' }}>
                            {new Date(s.createdAt).toLocaleString()}
                          </td>
                          <td>
                            <div style={{ display: 'flex', gap: '0.6rem', alignItems: 'center', flexWrap: 'wrap' }}>
                              <Button variant="secondary" size="sm" onClick={() => void handleOpenSnapshot(s.id)}>
                                Details
                              </Button>
                              <Link
                                to={`/analyses/${s.id}/dependencies?repositoryId=${encodeURIComponent(selectedRepo.id)}`}
                                style={{ fontSize: '0.825rem', fontWeight: 500 }}
                              >
                                Graph
                              </Link>
                              <Link
                                to={`/analyses/${s.id}/compare?repositoryId=${encodeURIComponent(selectedRepo.id)}`}
                                style={{ fontSize: '0.825rem', fontWeight: 500 }}
                              >
                                Compare
                              </Link>
                              <Link
                                to={`/analyses/${s.id}/impact?repositoryId=${encodeURIComponent(selectedRepo.id)}`}
                                style={{ fontSize: '0.825rem', fontWeight: 500 }}
                              >
                                Impact &amp; Risk
                              </Link>
                              <Link
                                to={`/analyses/${s.id}/simulate?repositoryId=${encodeURIComponent(selectedRepo.id)}`}
                                style={{ fontSize: '0.825rem', fontWeight: 500 }}
                              >
                                Simulate
                              </Link>
                            </div>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </DataTable>
                </DataTableContainer>
              )}
            </div>

            {activeSnapshot && (
              <div
                style={{
                  padding: 'var(--ug-space-4)',
                  borderRadius: 'var(--ug-radius-md)',
                  border: '1px solid var(--ug-border-strong)',
                  background: 'var(--ug-surface-subtle)',
                  display: 'flex',
                  flexDirection: 'column',
                  gap: '0.5rem',
                }}
              >
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '0.5rem' }}>
                  <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', flexWrap: 'wrap' }}>
                    <h3>Snapshot Detail</h3>
                    <Badge tone={snapshotTone(activeSnapshot.status)}>{activeSnapshot.status}</Badge>
                    <Badge tone={activeSnapshot.complete ? 'success' : 'warning'}>
                      {activeSnapshot.complete ? 'Complete' : 'Incomplete'}
                    </Badge>
                    <span style={{ fontSize: '0.825rem', color: 'var(--ug-text-secondary)' }}>
                      Context: <code>{activeSnapshot.contextKey}</code>
                    </span>
                  </div>
                  <Link
                    to={`/analyses/${activeSnapshot.id}/dependencies?repositoryId=${encodeURIComponent(selectedRepo.id)}`}
                    style={{ fontSize: '0.85rem', fontWeight: 600 }}
                  >
                    Open Dependency Graph →
                  </Link>
                </div>
                {activeSnapshot.modules.map((m) => (
                  <div key={m.id} style={{ fontSize: '0.85rem' }}>
                    <strong>{m.sourceFile}</strong> — {m.moduleCoordinates ?? 'unknown'} ({m.nodes.length} nodes)
                  </div>
                ))}
              </div>
            )}
          </CardBody>
        </Card>
      )}

      <Dialog
        open={projectDialogOpen}
        title="Create Project"
        onClose={() => {
          setProjectDialogError(null);
          setProjectDialogOpen(false);
        }}
        footer={
          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '0.5rem' }}>
            <Button
              variant="secondary"
              onClick={() => {
                setProjectDialogError(null);
                setProjectDialogOpen(false);
              }}
            >
              Cancel
            </Button>
            <Button variant="primary" type="submit" form="create-project-form" disabled={creatingProject}>
              {creatingProject ? 'Creating...' : 'Create Project'}
            </Button>
          </div>
        }
      >
        <form id="create-project-form" onSubmit={handleCreateProject} style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
          {projectDialogError && (
            <ErrorBanner message={projectDialogError} onDismiss={() => setProjectDialogError(null)} />
          )}
          <Input
            label="Project Name"
            type="text"
            required
            maxLength={120}
            placeholder="e.g. Payments Platform"
            value={name}
            onChange={(e) => setName(e.target.value)}
          />
          <Input
            label="Description"
            type="text"
            placeholder="Optional description"
            value={description}
            onChange={(e) => setDescription(e.target.value)}
          />
        </form>
      </Dialog>

      <Dialog
        open={repoDialogOpen}
        title="Connect GitHub Repository"
        onClose={() => {
          setRepoDialogError(null);
          setRepoDialogOpen(false);
        }}
        footer={
          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '0.5rem' }}>
            <Button
              variant="secondary"
              onClick={() => {
                setRepoDialogError(null);
                setRepoDialogOpen(false);
              }}
            >
              Cancel
            </Button>
            <Button variant="primary" type="submit" form="connect-repo-form" disabled={connectingRepo}>
              {connectingRepo ? 'Connecting...' : 'Connect Repository'}
            </Button>
          </div>
        }
      >
        <form id="connect-repo-form" onSubmit={handleConnectRepo} style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
          {repoDialogError && <ErrorBanner message={repoDialogError} onDismiss={() => setRepoDialogError(null)} />}
          <Input
            label="GitHub Repository URL"
            type="url"
            required
            placeholder="https://github.com/owner/repo"
            hint="Must be accessible via your authorized GitHub App installation."
            value={repositoryUrl}
            onChange={(e) => setRepositoryUrl(e.target.value)}
          />
        </form>
      </Dialog>
    </div>
  );
}
