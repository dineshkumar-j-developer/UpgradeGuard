import { useEffect, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { api, ApiClientError } from '../api/client';
import type {
  DiscoveryDto,
  ProjectDto,
  RepositoryConnectionDto,
  SnapshotDetailDto,
  SnapshotSummaryDto,
} from '../types/api';

type StageState = 'IDLE' | 'RUNNING' | 'DONE' | 'FAILED';

export function ProjectsPage() {
  const [projects, setProjects] = useState<ProjectDto[]>([]);
  const [selectedProjectId, setSelectedProjectId] = useState<string | null>(null);
  const [repositories, setRepositories] = useState<RepositoryConnectionDto[]>([]);
  const [selectedRepoId, setSelectedRepoId] = useState<string | null>(null);
  const [discovery, setDiscovery] = useState<DiscoveryDto | null>(null);
  const [snapshots, setSnapshots] = useState<SnapshotSummaryDto[]>([]);
  const [activeSnapshot, setActiveSnapshot] = useState<SnapshotDetailDto | null>(null);
  const [analysisStage, setAnalysisStage] = useState<StageState>('IDLE');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [repositoryUrl, setRepositoryUrl] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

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
    api.listProjectRepositories(selectedProjectId)
      .then((list) => {
        if (!active) return;
        setRepositories(list);
        setSelectedRepoId((current) => (current && list.some((r) => r.id === current) ? current : list[0]?.id ?? null));
      })
      .catch((err) => {
        if (active) {
          setError(err instanceof ApiClientError ? err.message : 'Failed to load repositories.');
        }
      });
    return () => {
      active = false;
    };
  }, [selectedProjectId]);

  useEffect(() => {
    if (!selectedRepoId) return;
    let active = true;
    api.listRepositorySnapshots(selectedRepoId)
      .then((list) => {
        if (active) setSnapshots(list);
      })
      .catch((err) => {
        if (active) {
          setError(err instanceof ApiClientError ? err.message : 'Failed to load analysis history.');
        }
      });
    return () => {
      active = false;
    };
  }, [selectedRepoId]);

  const handleCreateProject = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    try {
      const created = await api.createProject(name, description);
      setProjects((prev) => [created, ...prev]);
      setSelectedProjectId(created.id);
      setName('');
      setDescription('');
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to create project.');
    }
  };

  const handleConnectRepo = async (e: FormEvent) => {
    e.preventDefault();
    if (!selectedProjectId) return;
    setError(null);
    try {
      const connected = await api.connectRepository(selectedProjectId, repositoryUrl);
      setRepositories((prev) => [...prev, connected]);
      setSelectedRepoId(connected.id);
      setRepositoryUrl('');
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to connect repository.');
    }
  };

  const handleDiscover = async () => {
    if (!selectedRepoId || analysisStage === 'RUNNING') return;
    setError(null);
    setDiscovery(null);
    setAnalysisStage('RUNNING');
    try {
      const result = await api.discoverRepository(selectedRepoId);
      setDiscovery(result);
      setAnalysisStage('DONE');
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Maven discovery failed.');
      setAnalysisStage('FAILED');
    }
  };

  const handleRunAnalysis = async () => {
    if (!selectedRepoId || analysisStage === 'RUNNING') return;
    setError(null);
    setAnalysisStage('RUNNING');
    try {
      const detail = await api.runRepositoryAnalysis(selectedRepoId);
      setActiveSnapshot(detail);
      const updatedList = await api.listRepositorySnapshots(selectedRepoId);
      setSnapshots(updatedList);
      setAnalysisStage('DONE');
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
    <div style={{ display: 'flex', flexDirection: 'column', gap: '1.5rem' }}>
      <h1>Projects & Repositories</h1>
      {error && <div role="alert" style={{ color: '#b91c1c' }}>{error}</div>}

      <section style={{ padding: '1rem', border: '1px solid #e2e8f0', borderRadius: '8px' }}>
        <h2>Create Project</h2>
        <form onSubmit={handleCreateProject} style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>
          <input type="text" required maxLength={120} placeholder="Project name" value={name} onChange={(e) => setName(e.target.value)} />
          <input type="text" placeholder="Description (optional)" value={description} onChange={(e) => setDescription(e.target.value)} />
          <button type="submit">Create Project</button>
        </form>
      </section>

      <section>
        <h2>Your Projects</h2>
        {loading ? (
          <p>Loading projects...</p>
        ) : projects.length === 0 ? (
          <p>No projects yet. Create your first project above.</p>
        ) : (
          <ul>
            {projects.map((p) => (
              <li key={p.id}>
                <button type="button" onClick={() => setSelectedProjectId(p.id)} style={{ fontWeight: p.id === selectedProjectId ? 700 : 400 }}>
                  {p.name}
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>

      {selectedProjectId && (
        <section style={{ padding: '1rem', border: '1px solid #e2e8f0', borderRadius: '8px' }}>
          <h2>Connected Repositories</h2>
          <form onSubmit={handleConnectRepo} style={{ display: 'flex', gap: '0.5rem', marginBottom: '1rem' }}>
            <input type="url" required placeholder="https://github.com/owner/repo" value={repositoryUrl} onChange={(e) => setRepositoryUrl(e.target.value)} style={{ flex: 1 }} />
            <button type="submit">Connect Repository</button>
          </form>
          {repositories.length === 0 ? (
            <p>No repositories connected to this project.</p>
          ) : (
            <ul>
              {repositories.map((r) => (
                <li key={r.id}>
                  <button type="button" onClick={() => setSelectedRepoId(r.id)} style={{ fontWeight: r.id === selectedRepoId ? 700 : 400 }}>
                    {r.ownerLogin}/{r.repositoryName} ({r.connectionStatus})
                  </button>
                </li>
              ))}
            </ul>
          )}
        </section>
      )}

      {selectedRepoId && (
        <section style={{ padding: '1rem', border: '1px solid #e2e8f0', borderRadius: '8px', display: 'flex', flexDirection: 'column', gap: '1rem' }}>
          <h2>Maven Analysis</h2>
          <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'center' }}>
            <button type="button" disabled={analysisStage === 'RUNNING'} onClick={() => void handleDiscover()}>
              Discover Maven POMs
            </button>
            <button type="button" disabled={analysisStage === 'RUNNING'} onClick={() => void handleRunAnalysis()}>
              {analysisStage === 'RUNNING' ? 'Analyzing...' : 'Run Analysis & Save Snapshot'}
            </button>
            <span role="status" style={{ fontSize: '0.875rem', color: '#475569' }}>
              Status: <strong>{analysisStage}</strong>
            </span>
          </div>

          {discovery && (
            <div>
              <h3>Discovery Result ({discovery.buildTool})</h3>
              <p>POM files found: {discovery.pomFiles.length} | Profiles: {discovery.profiles.length}</p>
              {discovery.pomFiles.length > 0 && (
                <ul>
                  {discovery.pomFiles.map((f) => (
                    <li key={f.path}>{f.path} ({f.role})</li>
                  ))}
                </ul>
              )}
              {discovery.diagnostics.length > 0 && (
                <ul>
                  {discovery.diagnostics.map((d, i) => <li key={i}>{d}</li>)}
                </ul>
              )}
            </div>
          )}

          <div>
            <h3>Persisted Snapshots</h3>
            {snapshots.length === 0 ? (
              <p>No snapshots yet for this repository.</p>
            ) : (
              <ul>
                {snapshots.map((s) => (
                  <li key={s.id} style={{ display: 'flex', gap: '0.75rem', alignItems: 'center', marginBottom: '0.25rem' }}>
                    <button type="button" onClick={() => void handleOpenSnapshot(s.id)}>
                      {s.status} — {s.moduleCount} module(s), {s.nodeCount} node(s) ({new Date(s.createdAt).toLocaleString()})
                    </button>
                    <Link
                      to={`/analyses/${s.id}/dependencies?repositoryId=${encodeURIComponent(selectedRepoId)}`}
                      style={{ fontSize: '0.85rem', color: '#2563eb' }}
                    >
                      View Dependency Graph
                    </Link>
                    <Link
                      to={`/analyses/${s.id}/compare?repositoryId=${encodeURIComponent(selectedRepoId)}`}
                      style={{ fontSize: '0.85rem', color: '#2563eb' }}
                    >
                      Compare
                    </Link>
                  </li>
                ))}
              </ul>
            )}
          </div>

          {activeSnapshot && (
            <div>
              <h3>Snapshot Detail ({activeSnapshot.status})</h3>
              <p>
                Context: {activeSnapshot.contextKey} | Complete: {String(activeSnapshot.complete)}{' '}
                <Link
                  to={`/analyses/${activeSnapshot.id}/dependencies?repositoryId=${encodeURIComponent(selectedRepoId)}`}
                  style={{ marginLeft: '0.5rem', color: '#2563eb' }}
                >
                  Open Dependency Graph
                </Link>
              </p>
              {activeSnapshot.modules.map((m) => (
                <div key={m.id} style={{ marginTop: '0.5rem' }}>
                  <strong>{m.sourceFile}</strong> — {m.moduleCoordinates ?? 'unknown'} ({m.nodes.length} nodes)
                </div>
              ))}
            </div>
          )}
        </section>
      )}
    </div>
  );
}
