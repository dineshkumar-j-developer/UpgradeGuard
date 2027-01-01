// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { DependencyDiffView } from '../components/comparison/DependencyDiffView';
import { DependencyGraphView } from '../components/graph/DependencyGraphView';
import { computeDeterministicGraphLayout } from '../components/graph/graphLayout';
import type { DependencyDiffResponseDto, DependencyGraphResponseDto } from '../types/api';

const QA_MULTI_MODULE_GRAPH: DependencyGraphResponseDto = {
  analysisId: 'qa-snap-mm',
  contextKey: 'baseline-jdk21',
  status: 'PARTIAL',
  complete: false,
  modules: [
    {
      sourceFile: 'module-a/pom.xml',
      moduleCoordinates: 'com.example:module-a:1.0.0',
      complete: true,
      nodeCount: 2,
      edgeCount: 2,
    },
    {
      sourceFile: 'module-b/pom.xml',
      moduleCoordinates: 'com.example:module-b:1.0.0',
      complete: false,
      nodeCount: 2,
      edgeCount: 2,
    },
  ],
  nodes: [
    {
      id: 'qa-n1',
      moduleSourceFile: 'module-a/pom.xml',
      nodeKey: 'com.example:shared:jar:1.0.0',
      groupId: 'com.example',
      artifactId: 'shared',
      version: '1.0.0',
      packaging: 'jar',
      classifier: '',
      scope: 'compile',
      optional: false,
      direct: true,
      depth: 1,
      resolutionStatus: 'RESOLVED',
    },
    {
      id: 'qa-n2',
      moduleSourceFile: 'module-a/pom.xml',
      nodeKey: 'com.example:leaf-a:jar:1.5.0',
      groupId: 'com.example',
      artifactId: 'leaf-a',
      version: '1.5.0',
      packaging: 'jar',
      classifier: '',
      scope: 'runtime',
      optional: false,
      direct: false,
      depth: 2,
      resolutionStatus: 'RESOLVED',
    },
    {
      id: 'qa-n3',
      moduleSourceFile: 'module-b/pom.xml',
      nodeKey: 'com.example:shared:jar:1.0.0',
      groupId: 'com.example',
      artifactId: 'shared',
      version: '1.0.0',
      packaging: 'jar',
      classifier: '',
      scope: 'compile',
      optional: false,
      direct: true,
      depth: 1,
      resolutionStatus: 'RESOLVED',
    },
    {
      id: 'qa-n4',
      moduleSourceFile: 'module-b/pom.xml',
      nodeKey: 'com.example:missing-lib:jar:9.9.9',
      groupId: 'com.example',
      artifactId: 'missing-lib',
      version: '9.9.9',
      packaging: 'jar',
      classifier: '',
      scope: 'compile',
      optional: false,
      direct: true,
      depth: 1,
      resolutionStatus: 'UNRESOLVED',
    },
  ],
  edges: [
    {
      moduleSourceFile: 'module-a/pom.xml',
      fromNodeKey: 'com.example:module-a:1.0.0',
      toNodeKey: 'com.example:shared:jar:1.0.0',
      scope: 'compile',
      optional: false,
    },
    {
      moduleSourceFile: 'module-a/pom.xml',
      fromNodeKey: 'com.example:shared:jar:1.0.0',
      toNodeKey: 'com.example:leaf-a:jar:1.5.0',
      scope: 'runtime',
      optional: false,
    },
    {
      moduleSourceFile: 'module-b/pom.xml',
      fromNodeKey: 'com.example:module-b:1.0.0',
      toNodeKey: 'com.example:shared:jar:1.0.0',
      scope: 'compile',
      optional: false,
    },
    {
      moduleSourceFile: 'module-b/pom.xml',
      fromNodeKey: 'com.example:module-b:1.0.0',
      toNodeKey: 'com.example:missing-lib:jar:9.9.9',
      scope: 'compile',
      optional: false,
    },
  ],
};

const QA_COMPARISON_DIFF: DependencyDiffResponseDto = {
  baselineAnalysisId: 'qa-snap-base',
  candidateAnalysisId: 'qa-snap-cand',
  baselineStatus: 'COMPLETED',
  candidateStatus: 'COMPLETED',
  summary: {
    addedCount: 1,
    removedCount: 1,
    upgradedCount: 1,
    unchangedCount: 2,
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
      fromVersion: '1.0.0',
      toVersion: null,
    },
    {
      groupId: 'com.example',
      artifactId: 'shared',
      changeType: 'UPGRADED',
      fromVersion: '2.0.0',
      toVersion: '3.0.0',
    },
  ],
};

afterEach(() => {
  cleanup();
});

describe('UG-024 QA Graph and Comparison Fixtures', () => {
  it('lays out multi-module transitive and unresolved nodes deterministically with module isolation', () => {
    const first = computeDeterministicGraphLayout(QA_MULTI_MODULE_GRAPH.nodes, QA_MULTI_MODULE_GRAPH.edges);
    const second = computeDeterministicGraphLayout(
      [...QA_MULTI_MODULE_GRAPH.nodes].reverse(),
      [...QA_MULTI_MODULE_GRAPH.edges].reverse(),
    );

    expect(first).toEqual(second);
    expect(first.nodes.filter((n) => !n.synthetic)).toHaveLength(4);
    expect(first.edges).toHaveLength(4);

    const depth1X = first.nodes.find((n) => n.nodeKey === 'com.example:shared:jar:1.0.0')?.x ?? 0;
    const depth2X = first.nodes.find((n) => n.nodeKey === 'com.example:leaf-a:jar:1.5.0')?.x ?? 0;
    expect(depth2X).toBeGreaterThan(depth1X);
  });

  it('renders QA multi-module graph counts and unresolved status accurately', () => {
    const { container } = render(
      <DependencyGraphView
        modules={QA_MULTI_MODULE_GRAPH.modules}
        nodes={QA_MULTI_MODULE_GRAPH.nodes}
        edges={QA_MULTI_MODULE_GRAPH.edges}
        pagination={{ page: 0, size: 50, totalElements: 4, totalPages: 1 }}
        selectedModule=""
        onModuleChange={vi.fn()}
        onPageChange={vi.fn()}
      />,
    );

    expect(container.querySelectorAll('[data-node-kind="direct"]')).toHaveLength(2);
    expect(container.querySelectorAll('[data-node-kind="transitive"]')).toHaveLength(1);
    expect(container.querySelectorAll('[data-node-kind="unresolved"]')).toHaveLength(1);
    expect(container.querySelectorAll('[data-testid="graph-edge"]')).toHaveLength(4);
  });

  it('renders QA added, removed, upgraded, and unchanged comparison counts and filters', () => {
    render(
      <DependencyDiffView
        diff={QA_COMPARISON_DIFF}
        pagination={{ page: 0, size: 50, totalElements: 3, totalPages: 1 }}
        onPageChange={vi.fn()}
      />,
    );

    expect(screen.getByTestId('summary-added').textContent).toBe('1');
    expect(screen.getByTestId('summary-removed').textContent).toBe('1');
    expect(screen.getByTestId('summary-upgraded').textContent).toBe('1');
    expect(screen.getByTestId('summary-unchanged').textContent).toBe('2');

    fireEvent.click(screen.getByRole('button', { name: 'Removed' }));
    expect(screen.getByText('com.example:old-lib')).toBeTruthy();
    expect(screen.queryByText('com.example:new-lib')).toBeNull();
    expect(screen.queryByText('com.example:shared')).toBeNull();
  });
});
