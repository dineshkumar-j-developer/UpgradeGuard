import { useMemo, useState } from 'react';
import type { DependencyChangeDto, DependencyDiffResponseDto, PaginationMeta } from '../../types/api';
import {
  Badge,
  Button,
  Card,
  CardBody,
  DataTable,
  DataTableContainer,
  EmptyState,
  Input,
  type BadgeTone,
} from '../ui';

type ChangeFilter = 'ALL' | 'ADDED' | 'REMOVED' | 'UPGRADED';

interface DependencyDiffViewProps {
  diff: DependencyDiffResponseDto;
  pagination: PaginationMeta | null;
  onPageChange: (nextPage: number) => void;
}

function getChangeBadge(changeType: string): { tone: BadgeTone; label: string } {
  switch (changeType) {
    case 'ADDED':
      return { tone: 'success', label: 'Added' };
    case 'REMOVED':
      return { tone: 'danger', label: 'Removed' };
    case 'UPGRADED':
      return { tone: 'primary', label: 'Version change' };
    default:
      return { tone: 'unknown', label: changeType || 'UNKNOWN' };
  }
}

function formatVersionTransition(change: DependencyChangeDto): string {
  if (change.changeType === 'ADDED') {
    return change.toVersion ?? '—';
  }
  if (change.changeType === 'REMOVED') {
    return change.fromVersion ?? '—';
  }
  return `${change.fromVersion ?? '—'} → ${change.toVersion ?? '—'}`;
}

export function DependencyDiffView({ diff, pagination, onPageChange }: DependencyDiffViewProps) {
  const [filter, setFilter] = useState<ChangeFilter>('ALL');
  const [searchQuery, setSearchQuery] = useState('');

  const normalizedQuery = searchQuery.trim().toLowerCase();

  const filteredChanges = useMemo(() => {
    return diff.changes.filter((change) => {
      if (filter !== 'ALL' && change.changeType !== filter) {
        return false;
      }
      if (!normalizedQuery) {
        return true;
      }
      const haystack =
        `${change.groupId}:${change.artifactId} ${change.fromVersion ?? ''} ${change.toVersion ?? ''} ${change.changeType}`.toLowerCase();
      return haystack.includes(normalizedQuery);
    });
  }, [diff.changes, filter, normalizedQuery]);

  const { summary } = diff;
  const currentPage = pagination?.page ?? 0;
  const totalPages = pagination?.totalPages ?? 1;
  const totalChanges = summary.addedCount + summary.removedCount + summary.upgradedCount;
  const incompleteEvidence = diff.baselineStatus !== 'COMPLETED' || diff.candidateStatus !== 'COMPLETED';

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--ug-space-4)' }}>
      {incompleteEvidence && (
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
            Incomplete or unverified snapshot evidence (baseline: <strong>{diff.baselineStatus || 'UNKNOWN'}</strong>,
            candidate: <strong>{diff.candidateStatus || 'UNKNOWN'}</strong>). Do not treat these differences—or lack of
            differences—as a confirmed safe result.
          </span>
        </div>
      )}

      <div className="ug-summary-grid" aria-label="Comparison summary">
        <div
          className="ug-summary-card"
          style={{ borderColor: 'var(--ug-success-200)', background: 'var(--ug-success-50)' }}
        >
          <div className="ug-summary-label" style={{ color: 'var(--ug-success-700)' }}>
            Added
          </div>
          <div data-testid="summary-added" className="ug-summary-value" style={{ color: 'var(--ug-success-700)' }}>
            {summary.addedCount}
          </div>
        </div>
        <div
          className="ug-summary-card"
          style={{ borderColor: 'var(--ug-danger-200)', background: 'var(--ug-danger-50)' }}
        >
          <div className="ug-summary-label" style={{ color: 'var(--ug-danger-700)' }}>
            Removed
          </div>
          <div data-testid="summary-removed" className="ug-summary-value" style={{ color: 'var(--ug-danger-700)' }}>
            {summary.removedCount}
          </div>
        </div>
        <div
          className="ug-summary-card"
          style={{ borderColor: 'var(--ug-primary-200)', background: 'var(--ug-primary-50)' }}
        >
          <div className="ug-summary-label" style={{ color: 'var(--ug-primary-700)' }}>
            Version Changes
          </div>
          <div data-testid="summary-upgraded" className="ug-summary-value" style={{ color: 'var(--ug-primary-700)' }}>
            {summary.upgradedCount}
          </div>
        </div>
        <div className="ug-summary-card">
          <div className="ug-summary-label" style={{ color: 'var(--ug-text-secondary)' }}>
            Unchanged
          </div>
          <div data-testid="summary-unchanged" className="ug-summary-value" style={{ color: 'var(--ug-text-primary)' }}>
            {summary.unchangedCount}
          </div>
        </div>
      </div>

      <Card>
        <CardBody className="ug-graph-toolbar">
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.4rem' }} role="group" aria-label="Filter by change type">
            {(['ALL', 'ADDED', 'REMOVED', 'UPGRADED'] as ChangeFilter[]).map((option) => (
              <Button
                key={option}
                variant={filter === option ? 'primary' : 'secondary'}
                size="sm"
                aria-pressed={filter === option}
                onClick={() => setFilter(option)}
              >
                {option === 'ALL' ? 'All changes' : getChangeBadge(option).label}
              </Button>
            ))}
          </div>

          <div style={{ minWidth: '240px' }}>
            <Input
              type="search"
              aria-label="Filter dependency changes"
              placeholder="Search group, artifact, or version..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
            />
          </div>
        </CardBody>
      </Card>

      {totalChanges === 0 ? (
        <div role="status">
          <EmptyState
            title={
              incompleteEvidence
                ? 'No differences detected in incomplete snapshots'
                : 'No dependency differences were found between these snapshots.'
            }
            description={
              incompleteEvidence
                ? 'Because at least one snapshot is not COMPLETED, absence of reported differences does not confirm compatibility.'
                : summary.unchangedCount > 0
                  ? `${summary.unchangedCount} unchanged dependencies.`
                  : undefined
            }
          />
        </div>
      ) : (
        <DataTableContainer>
          <DataTable>
            <thead>
              <tr>
                <th>Dependency</th>
                <th>Change</th>
                <th>From Version</th>
                <th>To Version</th>
                <th>Transition</th>
              </tr>
            </thead>
            <tbody>
              {filteredChanges.length === 0 ? (
                <tr>
                  <td colSpan={5} style={{ padding: '1.5rem', textAlign: 'center', color: 'var(--ug-text-muted)' }}>
                    No dependency changes match the current filter.
                  </td>
                </tr>
              ) : (
                filteredChanges.map((change, idx) => {
                  const badge = getChangeBadge(change.changeType);
                  return (
                    <tr
                      key={`${change.groupId}:${change.artifactId}:${change.changeType}:${change.fromVersion ?? ''}:${change.toVersion ?? ''}:${idx}`}
                    >
                      <td style={{ fontWeight: 600 }}>
                        {change.groupId}:{change.artifactId}
                      </td>
                      <td>
                        <Badge tone={badge.tone}>{badge.label}</Badge>
                      </td>
                      <td>
                        <code>{change.fromVersion ?? '—'}</code>
                      </td>
                      <td>
                        <code>{change.toVersion ?? '—'}</code>
                      </td>
                      <td style={{ color: 'var(--ug-text-secondary)', fontFamily: 'var(--ug-font-mono)', fontSize: '0.8rem' }}>
                        {formatVersionTransition(change)}
                      </td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </DataTable>
        </DataTableContainer>
      )}

      {summary.unchangedCount > 0 && (
        <p style={{ fontSize: '0.8rem', color: 'var(--ug-text-muted)' }}>
          The comparison API returns counts for unchanged dependencies ({summary.unchangedCount}) and compares
          dependencies per module internally; per-module labels and individual unchanged rows are not yet included in
          the <code>DependencyChangeDto</code> payload.
        </p>
      )}

      {pagination && pagination.totalPages > 1 && (
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', fontSize: '0.875rem' }}>
          <span>
            Page {currentPage + 1} of {totalPages} ({pagination.totalElements} changes)
          </span>
          <div style={{ display: 'flex', gap: '0.5rem' }}>
            <Button
              variant="secondary"
              size="sm"
              disabled={currentPage <= 0}
              onClick={() => onPageChange(currentPage - 1)}
            >
              Previous
            </Button>
            <Button
              variant="secondary"
              size="sm"
              disabled={currentPage + 1 >= totalPages}
              onClick={() => onPageChange(currentPage + 1)}
            >
              Next
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}
