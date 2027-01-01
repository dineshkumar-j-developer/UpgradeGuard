import { useMemo, useState } from 'react';
import type { DependencyChangeDto, DependencyDiffResponseDto, PaginationMeta } from '../../types/api';

type ChangeFilter = 'ALL' | 'ADDED' | 'REMOVED' | 'UPGRADED';

interface DependencyDiffViewProps {
  diff: DependencyDiffResponseDto;
  pagination: PaginationMeta | null;
  onPageChange: (nextPage: number) => void;
}

const BADGE_STYLES: Record<string, { background: string; color: string; border: string; label: string }> = {
  ADDED: { background: '#ecfdf5', color: '#065f46', border: '#10b981', label: 'Added' },
  REMOVED: { background: '#fef2f2', color: '#991b1b', border: '#ef4444', label: 'Removed' },
  UPGRADED: { background: '#eff6ff', color: '#1e40af', border: '#3b82f6', label: 'Version change' },
};

function getBadgeStyle(changeType: string) {
  return (
    BADGE_STYLES[changeType] ?? {
      background: '#f1f5f9',
      color: '#334155',
      border: '#94a3b8',
      label: changeType,
    }
  );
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
      const haystack = `${change.groupId}:${change.artifactId} ${change.fromVersion ?? ''} ${change.toVersion ?? ''} ${change.changeType}`.toLowerCase();
      return haystack.includes(normalizedQuery);
    });
  }, [diff.changes, filter, normalizedQuery]);

  const { summary } = diff;
  const currentPage = pagination?.page ?? 0;
  const totalPages = pagination?.totalPages ?? 1;
  const totalChanges = summary.addedCount + summary.removedCount + summary.upgradedCount;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
      <div
        aria-label="Comparison summary"
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(150px, 1fr))',
          gap: '0.75rem',
        }}
      >
        <div style={{ padding: '0.75rem 1rem', borderRadius: '8px', border: '1px solid #10b981', background: '#ecfdf5' }}>
          <div style={{ fontSize: '0.75rem', color: '#065f46', fontWeight: 600 }}>ADDED</div>
          <div data-testid="summary-added" style={{ fontSize: '1.5rem', fontWeight: 700, color: '#065f46' }}>
            {summary.addedCount}
          </div>
        </div>
        <div style={{ padding: '0.75rem 1rem', borderRadius: '8px', border: '1px solid #ef4444', background: '#fef2f2' }}>
          <div style={{ fontSize: '0.75rem', color: '#991b1b', fontWeight: 600 }}>REMOVED</div>
          <div data-testid="summary-removed" style={{ fontSize: '1.5rem', fontWeight: 700, color: '#991b1b' }}>
            {summary.removedCount}
          </div>
        </div>
        <div style={{ padding: '0.75rem 1rem', borderRadius: '8px', border: '1px solid #3b82f6', background: '#eff6ff' }}>
          <div style={{ fontSize: '0.75rem', color: '#1e40af', fontWeight: 600 }}>VERSION CHANGES</div>
          <div data-testid="summary-upgraded" style={{ fontSize: '1.5rem', fontWeight: 700, color: '#1e40af' }}>
            {summary.upgradedCount}
          </div>
        </div>
        <div style={{ padding: '0.75rem 1rem', borderRadius: '8px', border: '1px solid #cbd5e1', background: '#f8fafc' }}>
          <div style={{ fontSize: '0.75rem', color: '#475569', fontWeight: 600 }}>UNCHANGED</div>
          <div data-testid="summary-unchanged" style={{ fontSize: '1.5rem', fontWeight: 700, color: '#334155' }}>
            {summary.unchangedCount}
          </div>
        </div>
      </div>

      <div
        style={{
          display: 'flex',
          flexWrap: 'wrap',
          justifyContent: 'space-between',
          alignItems: 'center',
          gap: '0.75rem',
          padding: '0.75rem 1rem',
          border: '1px solid #e2e8f0',
          borderRadius: '8px',
          background: '#f8fafc',
        }}
      >
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.4rem' }} role="group" aria-label="Filter by change type">
          {(['ALL', 'ADDED', 'REMOVED', 'UPGRADED'] as ChangeFilter[]).map((option) => (
            <button
              key={option}
              type="button"
              aria-pressed={filter === option}
              onClick={() => setFilter(option)}
              style={{ fontWeight: filter === option ? 700 : 400 }}
            >
              {option === 'ALL' ? 'All changes' : getBadgeStyle(option).label}
            </button>
          ))}
        </div>

        <input
          type="search"
          aria-label="Filter dependency changes"
          placeholder="Search group, artifact, or version..."
          value={searchQuery}
          onChange={(e) => setSearchQuery(e.target.value)}
          style={{ minWidth: '220px' }}
        />
      </div>

      {totalChanges === 0 ? (
        <div
          role="status"
          style={{
            padding: '2rem',
            border: '1px solid #e2e8f0',
            borderRadius: '8px',
            textAlign: 'center',
            color: '#475569',
          }}
        >
          No dependency differences were found between these snapshots.
          {summary.unchangedCount > 0 ? ` (${summary.unchangedCount} unchanged dependencies.)` : ''}
        </div>
      ) : (
        <div style={{ border: '1px solid #cbd5e1', borderRadius: '8px', overflowX: 'auto' }}>
          <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: '0.875rem' }}>
            <thead>
              <tr style={{ background: '#f1f5f9', textAlign: 'left' }}>
                <th style={{ padding: '0.6rem 0.75rem' }}>Dependency</th>
                <th style={{ padding: '0.6rem 0.75rem' }}>Change</th>
                <th style={{ padding: '0.6rem 0.75rem' }}>From Version</th>
                <th style={{ padding: '0.6rem 0.75rem' }}>To Version</th>
                <th style={{ padding: '0.6rem 0.75rem' }}>Summary</th>
              </tr>
            </thead>
            <tbody>
              {filteredChanges.length === 0 ? (
                <tr>
                  <td colSpan={5} style={{ padding: '1.5rem', textAlign: 'center', color: '#64748b' }}>
                    No dependency changes match the current filter.
                  </td>
                </tr>
              ) : (
                filteredChanges.map((change, idx) => {
                  const badge = getBadgeStyle(change.changeType);
                  return (
                    <tr
                      key={`${change.groupId}:${change.artifactId}:${change.changeType}:${change.fromVersion ?? ''}:${change.toVersion ?? ''}:${idx}`}
                      style={{ borderTop: '1px solid #e2e8f0' }}
                    >
                      <td style={{ padding: '0.6rem 0.75rem', fontWeight: 500 }}>
                        {change.groupId}:{change.artifactId}
                      </td>
                      <td style={{ padding: '0.6rem 0.75rem' }}>
                        <span
                          style={{
                            display: 'inline-block',
                            padding: '0.15rem 0.5rem',
                            borderRadius: '999px',
                            fontSize: '0.75rem',
                            fontWeight: 600,
                            background: badge.background,
                            color: badge.color,
                            border: `1px solid ${badge.border}`,
                          }}
                        >
                          {badge.label}
                        </span>
                      </td>
                      <td style={{ padding: '0.6rem 0.75rem', fontFamily: 'monospace' }}>
                        {change.fromVersion ?? '—'}
                      </td>
                      <td style={{ padding: '0.6rem 0.75rem', fontFamily: 'monospace' }}>
                        {change.toVersion ?? '—'}
                      </td>
                      <td style={{ padding: '0.6rem 0.75rem', color: '#334155' }}>
                        {formatVersionTransition(change)}
                      </td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      )}

      {summary.unchangedCount > 0 && (
        <p style={{ margin: 0, fontSize: '0.8rem', color: '#64748b' }}>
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
            <button
              type="button"
              disabled={currentPage <= 0}
              onClick={() => onPageChange(currentPage - 1)}
            >
              Previous
            </button>
            <button
              type="button"
              disabled={currentPage + 1 >= totalPages}
              onClick={() => onPageChange(currentPage + 1)}
            >
              Next
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
