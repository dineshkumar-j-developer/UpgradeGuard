// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, setAccessToken } from '../api/client';
import { DependencyDiffView } from '../components/comparison/DependencyDiffView';
import { DependencyComparisonPage } from '../pages/DependencyComparisonPage';
import type { DependencyDiffResponseDto } from '../types/api';

const SAMPLE_DIFF: DependencyDiffResponseDto = {
  baselineAnalysisId: 'snap-base',
  candidateAnalysisId: 'snap-cand',
  baselineStatus: 'COMPLETED',
  candidateStatus: 'COMPLETED',
  summary: {
    addedCount: 1,
    removedCount: 1,
    upgradedCount: 1,
    unchangedCount: 4,
  },
  changes: [
    {
      groupId: 'com.example',
      artifactId: 'new-lib',
      changeType: 'ADDED',
      fromVersion: null,
      toVersion: '1.0.0',
    },
    {
      groupId: 'com.example',
      artifactId: 'old-lib',
      changeType: 'REMOVED',
      fromVersion: '2.0.0',
      toVersion: null,
    },
    {
      groupId: 'com.example',
      artifactId: 'core-lib',
      changeType: 'UPGRADED',
      fromVersion: '1.1.0',
      toVersion: '1.4.0',
    },
  ],
};

afterEach(() => {
  cleanup();
  setAccessToken(null);
  vi.restoreAllMocks();
});

describe('DependencyDiffView', () => {
  it('displays summary counts, added/removed/version changes, and supports filtering', () => {
    render(
      <DependencyDiffView
        diff={SAMPLE_DIFF}
        pagination={{ page: 0, size: 50, totalElements: 3, totalPages: 1 }}
        onPageChange={vi.fn()}
      />,
    );

    expect(screen.getByTestId('summary-added').textContent).toBe('1');
    expect(screen.getByTestId('summary-removed').textContent).toBe('1');
    expect(screen.getByTestId('summary-upgraded').textContent).toBe('1');
    expect(screen.getByTestId('summary-unchanged').textContent).toBe('4');

    expect(screen.getByText('com.example:new-lib')).toBeTruthy();
    expect(screen.getByText('com.example:old-lib')).toBeTruthy();
    expect(screen.getByText('com.example:core-lib')).toBeTruthy();
    expect(screen.getByText('1.1.0 → 1.4.0')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Added' }));
    expect(screen.getByText('com.example:new-lib')).toBeTruthy();
    expect(screen.queryByText('com.example:old-lib')).toBeNull();
    expect(screen.queryByText('com.example:core-lib')).toBeNull();
  });

  it('shows empty state when there are no differences and supports pagination callbacks', () => {
    const onPageChange = vi.fn();
    const { rerender } = render(
      <DependencyDiffView
        diff={{
          ...SAMPLE_DIFF,
          summary: { addedCount: 0, removedCount: 0, upgradedCount: 0, unchangedCount: 5 },
          changes: [],
        }}
        pagination={{ page: 0, size: 50, totalElements: 0, totalPages: 0 }}
        onPageChange={onPageChange}
      />,
    );

    expect(screen.getByRole('status').textContent).toContain('No dependency differences');
    expect(screen.getByRole('status').textContent).toContain('5 unchanged dependencies');

    rerender(
      <DependencyDiffView
        diff={SAMPLE_DIFF}
        pagination={{ page: 0, size: 3, totalElements: 6, totalPages: 2 }}
        onPageChange={onPageChange}
      />,
    );

    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    expect(onPageChange).toHaveBeenCalledWith(1);
  });

  it('calls /api/v1/analyses/{id}/diff with bearer auth and preserves pagination metadata', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      json: async () => ({
        data: SAMPLE_DIFF,
        meta: {
          requestId: 'req-diff-1',
          pagination: { page: 0, size: 25, totalElements: 3, totalPages: 1 },
        },
      }),
    });
    vi.stubGlobal('fetch', fetchMock);
    setAccessToken('jwt-diff-token');

    const result = await api.getAnalysisDiff('snap-base', 'snap-cand', { page: 0, size: 25 });

    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toContain('/analyses/snap-base/diff?compareTo=snap-cand&page=0&size=25');
    expect((init.headers as Headers).get('Authorization')).toBe('Bearer jwt-diff-token');
    expect(result.data.summary.upgradedCount).toBe(1);
    expect(result.pagination?.totalElements).toBe(3);
  });

  it('handles error state and retry in DependencyComparisonPage', async () => {
    const diffSpy = vi
      .spyOn(api, 'getAnalysisDiff')
      .mockRejectedValueOnce(new Error('Network unavailable'))
      .mockResolvedValueOnce({
        data: SAMPLE_DIFF,
        pagination: { page: 0, size: 50, totalElements: 3, totalPages: 1 },
      });

    render(
      <MemoryRouter initialEntries={['/analyses/snap-base/compare?compareTo=snap-cand']}>
        <Routes>
          <Route path="/analyses/:analysisId/compare" element={<DependencyComparisonPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toContain('Failed to compare dependency snapshots.');
    });

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    await waitFor(() => {
      expect(screen.getByText('com.example:core-lib')).toBeTruthy();
    });
    expect(diffSpy).toHaveBeenCalledTimes(2);
  });

  it('swaps baseline and candidate snapshots and preserves URL navigation', async () => {
    const diffSpy = vi.spyOn(api, 'getAnalysisDiff').mockResolvedValue({
      data: SAMPLE_DIFF,
      pagination: { page: 0, size: 50, totalElements: 3, totalPages: 1 },
    });

    render(
      <MemoryRouter initialEntries={['/analyses/snap-base/compare?compareTo=snap-cand']}>
        <Routes>
          <Route path="/analyses/:analysisId/compare" element={<DependencyComparisonPage />} />
        </Routes>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.getByText('com.example:core-lib')).toBeTruthy();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Swap' }));

    await waitFor(() => {
      expect(diffSpy).toHaveBeenCalledWith('snap-cand', 'snap-base', { page: 0, size: 50 });
    });
  });

  it('warns explicitly when snapshot evidence is PARTIAL or UNKNOWN and never claims safe', () => {
    render(
      <DependencyDiffView
        diff={{
          ...SAMPLE_DIFF,
          baselineStatus: 'PARTIAL',
          candidateStatus: 'COMPLETED',
          summary: { addedCount: 0, removedCount: 0, upgradedCount: 0, unchangedCount: 2 },
          changes: [],
        }}
        pagination={{ page: 0, size: 50, totalElements: 0, totalPages: 0 }}
        onPageChange={vi.fn()}
      />,
    );

    expect(screen.getByText(/Incomplete or unverified snapshot evidence/i)).toBeTruthy();
    expect(screen.getByText(/No differences detected in incomplete snapshots/i)).toBeTruthy();
    expect(screen.getByText(/does not confirm compatibility/i)).toBeTruthy();
  });
});
