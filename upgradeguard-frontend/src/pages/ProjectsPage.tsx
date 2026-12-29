import { useEffect, useState, type FormEvent } from 'react';
import { api, ApiClientError } from '../api/client';
import type { ProjectDto, RepositoryConnectionDto } from '../types/api';

export function ProjectsPage() {
  const [projects, setProjects] = useState<ProjectDto[]>([]);
  const [selectedProjectId, setSelectedProjectId] = useState<string | null>(null);
  const [repositories, setRepositories] = useState<RepositoryConnectionDto[]>([]);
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
    if (!selectedProjectId) {
      return;
    }
    let active = true;
    api.listProjectRepositories(selectedProjectId)
      .then((list) => {
        if (active) setRepositories(list);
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
      setRepositoryUrl('');
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Failed to connect repository.');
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
                <li key={r.id}>{r.ownerLogin}/{r.repositoryName} ({r.connectionStatus})</li>
              ))}
            </ul>
          )}
        </section>
      )}
    </div>
  );
}
