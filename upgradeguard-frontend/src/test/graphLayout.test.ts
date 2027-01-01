import { describe, expect, it } from 'vitest';
import { computeDeterministicGraphLayout, moduleNodeCompositeKey } from '../components/graph/graphLayout';
import type { GraphEdgeDto, GraphNodeDto } from '../types/api';

function makeNode(overrides: Partial<GraphNodeDto>): GraphNodeDto {
  return {
    id: overrides.id ?? 'id-1',
    moduleSourceFile: overrides.moduleSourceFile ?? 'module-a/pom.xml',
    nodeKey: overrides.nodeKey ?? 'com.example:lib:jar:1.0.0',
    groupId: overrides.groupId ?? 'com.example',
    artifactId: overrides.artifactId ?? 'lib',
    version: overrides.version ?? '1.0.0',
    packaging: overrides.packaging ?? 'jar',
    classifier: overrides.classifier ?? '',
    scope: overrides.scope ?? 'compile',
    optional: overrides.optional ?? false,
    direct: overrides.direct ?? true,
    depth: overrides.depth ?? 1,
    resolutionStatus: overrides.resolutionStatus ?? 'RESOLVED',
  };
}

describe('computeDeterministicGraphLayout', () => {
  it('produces identical positions regardless of input node ordering', () => {
    const nodeA = makeNode({ id: '1', nodeKey: 'com.example:alpha:jar:1.0.0', artifactId: 'alpha' });
    const nodeB = makeNode({ id: '2', nodeKey: 'com.example:beta:jar:1.0.0', artifactId: 'beta' });
    const edges: GraphEdgeDto[] = [
      {
        moduleSourceFile: 'module-a/pom.xml',
        fromNodeKey: 'com.example:module-a:1.0.0',
        toNodeKey: 'com.example:alpha:jar:1.0.0',
        scope: 'compile',
        optional: false,
      },
      {
        moduleSourceFile: 'module-a/pom.xml',
        fromNodeKey: 'com.example:alpha:jar:1.0.0',
        toNodeKey: 'com.example:beta:jar:1.0.0',
        scope: 'compile',
        optional: false,
      },
    ];

    const first = computeDeterministicGraphLayout([nodeA, nodeB], edges);
    const second = computeDeterministicGraphLayout([nodeB, nodeA], [...edges].reverse());

    expect(first.nodes.map((n) => [n.key, n.x, n.y, n.synthetic])).toEqual(
      second.nodes.map((n) => [n.key, n.x, n.y, n.synthetic]),
    );
    expect(first.edges).toEqual(second.edges);
  });

  it('keeps identical nodeKeys in different modules distinct and avoids cross-module edge wiring', () => {
    const modANode = makeNode({ id: 'a', moduleSourceFile: 'module-a/pom.xml' });
    const modBNode = makeNode({ id: 'b', moduleSourceFile: 'module-b/pom.xml' });
    const edges: GraphEdgeDto[] = [
      {
        moduleSourceFile: 'module-a/pom.xml',
        fromNodeKey: 'com.example:module-a:1.0.0',
        toNodeKey: 'com.example:lib:jar:1.0.0',
        scope: 'compile',
        optional: false,
      },
      {
        moduleSourceFile: 'module-b/pom.xml',
        fromNodeKey: 'com.example:module-b:1.0.0',
        toNodeKey: 'com.example:lib:jar:1.0.0',
        scope: 'compile',
        optional: false,
      },
    ];

    const layout = computeDeterministicGraphLayout([modANode, modBNode], edges);
    expect(layout.nodes.filter((n) => !n.synthetic)).toHaveLength(2);
    expect(layout.edges).toHaveLength(2);

    const modAEdge = layout.edges.find((e) => e.moduleSourceFile === 'module-a/pom.xml');
    expect(modAEdge?.toKey).toBe(moduleNodeCompositeKey('module-a/pom.xml', 'com.example:lib:jar:1.0.0'));
  });
});
