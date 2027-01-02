import { useEffect, useMemo, useState } from 'react';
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
  EmptyState,
  ErrorState,
  Input,
  LoadingState,
  PageHeader,
  Select,
  type BadgeTone,
} from '../components/ui';
import type { ProjectDto, RepositoryConnectionDto, SnapshotSummaryDto } from '../types/api';

interface HistoryEntry {
  snapshot: SnapshotSummaryDto;
  project: ProjectDto;
  repository: RepositoryConnectionDto;
}

const PAGE_SIZE = 10;

function snapshotTone(status: SnapshotSummaryDto['status']): BadgeTone {
  switch (status) {
    case 'COMPLETED':
      return 'success';
    case 'PARTIAL':
      return 'warning';
    case 'FAILED':
      return 'danger';
    default:
      return 'unknown';
  }
}

export function AnalysisHistoryPage() {
  const [entries, setEntries] = useState<HistoryEntry[]>([]);
  const [projects, setProjects] = useState<ProjectDto[]>([]);
  const [repositories, setRepositories] = useState<RepositoryConnectionDto[]>([]);
  const [failedSources, setFailedSources] = useState<string[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [reloadToken, setReloadToken] = useState(0);

  const [projectFilter, setProjectFilter] = useState('ALL');
  const [repoFilter, setRepoFilter] = useState('ALL');
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [searchQuery, setSearchQuery] = useState('');
  const [page, setPage] = useState(0);

  useEffect(() => {
    let active = true;
    (async () => {
      try {
        const projectList = await api.listProjects();
        if (!active) return;
        setProjects(projectList);

        const partialFailures: string[] = [];
        const allRepos: RepositoryConnectionDto[] = [];
        const allEntries: HistoryEntry[] = [];

        const repoResults = await Promise.all(
          projectList.map(async (project) => {
            try {
              const repos = await api.listProjectRepositories(project.id);
              return { project, repos, error: null as string | null };
            } catch {
              return { project, repos: [] as RepositoryConnectionDto[], error: `Repositories for project "${project.name}"` };
            }
          }),
        );

        const snapshotTasks: Array<Promise<HistoryEntry[]>> = [];
        for (const result of repoResults) {
          if (result.error) {
            partialFailures.push(result.error);
            continue;
          }
          for (const repo of result.repos) {
            allRepos.push(repo);
            snapshotTasks.push(
              api
                .listRepositorySnapshots(repo.id)
                .then((snapshots) =>
                  snapshots.map((snapshot) => ({
                    snapshot,
                    project: result.project,
                    repository: repo,
                  })),
                )
                .catch(() => {
                  partialFailures.push(`Snapshots for ${repo.ownerLogin}/${repo.repositoryName}`);
                  return [];
                }),
            );
          }
        }

        const nested = await Promise.all(snapshotTasks);
        for (const list of nested) {
          allEntries.push(...list);
        }

        allEntries.sort((a, b) => {
          const diff = new Date(b.snapshot.createdAt).getTime() - new Date(a.snapshot.createdAt).getTime();
          if (diff !== 0) return diff;
          return a.snapshot.id.localeCompare(b.snapshot.id);
        });

        if (!active) return;
        setRepositories(allRepos);
        setEntries(allEntries);
        setFailedSources(partialFailures);
        setError(null);
      } catch (err) {
        if (active) {
          setError(err instanceof ApiClientError ? err.message : 'Failed to load analysis history.');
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
  }, [reloadToken]);

  const availableRepos = useMemo(() => {
    if (projectFilter === 'ALL') return repositories;
    return repositories.filter((r) => r.projectId === projectFilter);
  }, [projectFilter, repositories]);

  const filteredEntries = useMemo(() => {
    const query = searchQuery.trim().toLowerCase();
    const fromTime = fromDate ? new Date(`${fromDate}T00:00:00Z`).getTime() : null;
    const toTime = toDate ? new Date(`${toDate}T23:59:59.999Z`).getTime() : null;

    return entries.filter((entry) => {
      if (projectFilter !== 'ALL' && entry.project.id !== projectFilter) return false;
      if (repoFilter !== 'ALL' && entry.repository.id !== repoFilter) return false;
      if (statusFilter !== 'ALL' && entry.snapshot.status !== statusFilter) return false;

      const createdMs = new Date(entry.snapshot.createdAt).getTime();
      if (fromTime !== null && createdMs < fromTime) return false;
      if (toTime !== null && createdMs > toTime) return false;

      if (!query) return true;
      const haystack = [
        entry.project.name,
        `${entry.repository.ownerLogin}/${entry.repository.repositoryName}`,
        entry.snapshot.commitSha ?? '',
        entry.snapshot.contextKey,
        entry.snapshot.id,
        entry.snapshot.status,
      ]
        .join(' ')
        .toLowerCase();
      return haystack.includes(query);
    });
  }, [entries, fromDate, projectFilter, repoFilter, searchQuery, statusFilter, toDate]);

  const totalPages = filteredEntries.length === 0 ? 0 : Math.ceil(filteredEntries.length / PAGE_SIZE);
  const safePage = totalPages === 0 ? 0 : Math.min(page, totalPages - 1);
  const pagedEntries = filteredEntries.slice(safePage * PAGE_SIZE, safePage * PAGE_SIZE + PAGE_SIZE);

  const handleRetry = () => {
    setLoading(true);
    setError(null);
    setReloadToken((n) => n + 1);
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-5)' }}>
      <PageHeader
        title="Analysis History & Reports"
        subtitle="Browse persisted Maven dependency snapshots across your projects and repositories."
        actions={
          <Link to="/projects">
            <Button variant="secondary" size="sm">
              Run New Analysis
            </Button>
          </Link>
        }
      />

      {loading && <LoadingState message="Loading analysis history..." />}
      {!loading && error && <ErrorState message={error} onRetry={handleRetry} />}

      {!loading && !error && (
        <>
          {failedSources.length > 0 && (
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
                <strong>Partial history loaded:</strong> Could not retrieve {failedSources.join(', ')}. Results shown
                may be incomplete.
              </span>
            </div>
          )}

          <Card>
            <CardHeader>
              <h2>Filter Snapshots</h2>
              <Badge tone="neutral">{filteredEntries.length} match(es)</Badge>
            </CardHeader>
            <CardBody>
              <div className="ug-graph-toolbar">
                <div className="ug-graph-controls">
                  <div style={{ minWidth: '170px' }}>
                    <Select
                      id="history-project"
                      label="Project"
                      value={projectFilter}
                      onChange={(e) => {
                        setProjectFilter(e.target.value);
                        setRepoFilter('ALL');
                        setPage(0);
                      }}
                    >
                      <option value="ALL">All projects</option>
                      {projects.map((p) => (
                        <option key={p.id} value={p.id}>
                          {p.name}
                        </option>
                      ))}
                    </Select>
                  </div>

                  <div style={{ minWidth: '190px' }}>
                    <Select
                      id="history-repo"
                      label="Repository"
                      value={repoFilter}
                      onChange={(e) => {
                        setRepoFilter(e.target.value);
                        setPage(0);
                      }}
                    >
                      <option value="ALL">All repositories</option>
                      {availableRepos.map((r) => (
                        <option key={r.id} value={r.id}>
                          {r.ownerLogin}/{r.repositoryName}
                        </option>
                      ))}
                    </Select>
                  </div>

                  <div style={{ minWidth: '140px' }}>
                    <Select
                      id="history-status"
                      label="Status"
                      value={statusFilter}
                      onChange={(e) => {
                        setStatusFilter(e.target.value);
                        setPage(0);
                      }}
                    >
                      <option value="ALL">All statuses</option>
                      <option value="COMPLETED">COMPLETED</option>
                      <option value="PARTIAL">PARTIAL</option>
                      <option value="FAILED">FAILED</option>
                    </Select>
                  </div>

                  <div style={{ minWidth: '145px' }}>
                    <Input
                      id="history-from-date"
                      label="From date"
                      type="date"
                      value={fromDate}
                      onChange={(e) => {
                        setFromDate(e.target.value);
                        setPage(0);
                      }}
                    />
                  </div>

                  <div style={{ minWidth: '145px' }}>
                    <Input
                      id="history-to-date"
                      label="To date"
                      type="date"
                      value={toDate}
                      onChange={(e) => {
                        setToDate(e.target.value);
                        setPage(0);
                      }}
                    />
                  </div>
                </div>

                <div style={{ minWidth: '220px' }}>
                  <Input
                    type="search"
                    label="Search"
                    placeholder="Project, repo, commit, context..."
                    value={searchQuery}
                    onChange={(e) => {
                      setSearchQuery(e.target.value);
                      setPage(0);
                    }}
                  />
                </div>
              </div>
            </CardBody>
          </Card>

          {pagedEntries.length === 0 ? (
            <EmptyState
              title={entries.length === 0 ? 'No analysis snapshots yet' : 'No snapshots match your filters'}
              description={
                entries.length === 0
                  ? 'Connect a Maven repository and run an analysis from Projects & Repos.'
                  : 'Adjust the project, repository, status, date, or search filters.'
              }
              action={
                entries.length === 0 ? (
                  <Link to="/projects">
                    <Button variant="primary" size="sm">
                      Go to Projects
                    </Button>
                  </Link>
                ) : undefined
              }
            />
          ) : (
            <Card>
              <CardBody style={{ padding: 0 }}>
                <DataTableContainer style={{ border: 'none' }}>
                  <DataTable>
                    <thead>
                      <tr>
                        <th>Status</th>
                        <th>Project / Repository</th>
                        <th>Commit</th>
                        <th>Context</th>
                        <th>Summary</th>
                        <th>Created</th>
                        <th>Actions</th>
                      </tr>
                    </thead>
                    <tbody>
                      {pagedEntries.map(({ snapshot, project, repository }) => {
                        const query = `?repositoryId=${encodeURIComponent(repository.id)}`;
                        return (
                          <tr key={snapshot.id}>
                            <td>
                              <Badge tone={snapshotTone(snapshot.status)}>{snapshot.status}</Badge>
                            </td>
                            <td>
                              <div style={{ fontWeight: 600 }}>{project.name}</div>
                              <div style={{ fontSize: '0.78rem', color: 'var(--ug-text-secondary)' }}>
                                {repository.ownerLogin}/{repository.repositoryName}
                              </div>
                            </td>
                            <td>
                              <code>{snapshot.commitSha ? snapshot.commitSha.slice(0, 8) : '—'}</code>
                            </td>
                            <td>
                              <code>{snapshot.contextKey}</code>
                            </td>
                            <td style={{ fontSize: '0.825rem', color: 'var(--ug-text-secondary)' }}>
                              {snapshot.moduleCount} module(s) · {snapshot.nodeCount} node(s)
                            </td>
                            <td style={{ fontSize: '0.8rem', color: 'var(--ug-text-secondary)' }}>
                              {new Date(snapshot.createdAt).toLocaleString()}
                            </td>
                            <td>
                              <div style={{ display: 'flex', gap: '0.6rem', flexWrap: 'wrap', fontSize: '0.825rem' }}>
                                <Link to={`/analyses/${encodeURIComponent(snapshot.id)}${query}`}>Details</Link>
                                <Link to={`/analyses/${encodeURIComponent(snapshot.id)}/dependencies${query}`}>
                                  Graph
                                </Link>
                                <Link to={`/analyses/${encodeURIComponent(snapshot.id)}/compare${query}`}>Compare</Link>
                                <Link to={`/analyses/${encodeURIComponent(snapshot.id)}/impact${query}`}>
                                  Impact &amp; Risk
                                </Link>
                              </div>
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </DataTable>
                </DataTableContainer>
              </CardBody>
            </Card>
          )}

          {totalPages > 1 && (
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', fontSize: '0.875rem' }}>
              <span>
                Page {safePage + 1} of {totalPages} ({filteredEntries.length} snapshots)
              </span>
              <div style={{ display: 'flex', gap: '0.5rem' }}>
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={safePage <= 0}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  Previous
                </Button>
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={safePage + 1 >= totalPages}
                  onClick={() => setPage((p) => Math.min(totalPages - 1, p + 1))}
                >
                  Next
                </Button>
              </div>
            </div>
          )}
        </>
      )}
    </div>
  );
}
