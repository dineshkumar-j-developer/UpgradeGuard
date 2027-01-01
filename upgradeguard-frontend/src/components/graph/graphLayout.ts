import type { GraphEdgeDto, GraphNodeDto } from '../../types/api';

export const NODE_WIDTH = 220;
export const NODE_HEIGHT = 64;
export const COLUMN_GAP = 96;
export const ROW_GAP = 24;
export const PADDING = 32;

export interface LayoutNode {
  key: string;
  moduleSourceFile: string;
  nodeKey: string;
  label: string;
  sublabel: string;
  depth: number;
  x: number;
  y: number;
  width: number;
  height: number;
  synthetic: boolean;
  data: GraphNodeDto | null;
}

export interface LayoutEdge {
  key: string;
  moduleSourceFile: string;
  fromKey: string;
  toKey: string;
  fromX: number;
  fromY: number;
  toX: number;
  toY: number;
  scope: string | null;
  optional: boolean;
  unresolvedTarget: boolean;
}

export interface GraphLayout {
  nodes: LayoutNode[];
  edges: LayoutEdge[];
  width: number;
  height: number;
}

export function moduleNodeCompositeKey(moduleSourceFile: string, nodeKey: string): string {
  return `${moduleSourceFile}\u0000${nodeKey}`;
}

function compareStrings(a: string | null | undefined, b: string | null | undefined): number {
  return (a ?? '').localeCompare(b ?? '');
}

export function computeDeterministicGraphLayout(
  nodes: GraphNodeDto[],
  edges: GraphEdgeDto[],
): GraphLayout {
  const realNodeKeys = new Set<string>();
  const depthByColumn = new Map<number, LayoutNode[]>();

  const sortedNodes = [...nodes].sort((a, b) => {
    if (a.depth !== b.depth) return a.depth - b.depth;
    const byModule = compareStrings(a.moduleSourceFile, b.moduleSourceFile);
    if (byModule !== 0) return byModule;
    const byKey = compareStrings(a.nodeKey, b.nodeKey);
    if (byKey !== 0) return byKey;
    return compareStrings(a.scope, b.scope);
  });

  const realDepthMap = new Map<string, number>();

  for (const node of sortedNodes) {
    const composite = moduleNodeCompositeKey(node.moduleSourceFile, node.nodeKey);
    if (realNodeKeys.has(composite)) {
      continue;
    }
    realNodeKeys.add(composite);
    realDepthMap.set(composite, node.depth);

    const layoutNode: LayoutNode = {
      key: composite,
      moduleSourceFile: node.moduleSourceFile,
      nodeKey: node.nodeKey,
      label: `${node.groupId}:${node.artifactId}`,
      sublabel: node.version ?? '(no version)',
      depth: node.depth,
      x: 0,
      y: 0,
      width: NODE_WIDTH,
      height: NODE_HEIGHT,
      synthetic: false,
      data: node,
    };

    const column = depthByColumn.get(node.depth) ?? [];
    column.push(layoutNode);
    depthByColumn.set(node.depth, column);
  }

  // Add parent anchor nodes for edges whose source node is outside the current page
  // (e.g., module root POM or parent dependency on an earlier page).
  const syntheticKeys = new Set<string>();
  const sortedEdges = [...edges].sort((a, b) => {
    const byModule = compareStrings(a.moduleSourceFile, b.moduleSourceFile);
    if (byModule !== 0) return byModule;
    const byFrom = compareStrings(a.fromNodeKey, b.fromNodeKey);
    if (byFrom !== 0) return byFrom;
    const byTo = compareStrings(a.toNodeKey, b.toNodeKey);
    if (byTo !== 0) return byTo;
    return compareStrings(a.scope, b.scope);
  });

  for (const edge of sortedEdges) {
    const fromComposite = moduleNodeCompositeKey(edge.moduleSourceFile, edge.fromNodeKey);
    const toComposite = moduleNodeCompositeKey(edge.moduleSourceFile, edge.toNodeKey);
    if (realNodeKeys.has(fromComposite) || syntheticKeys.has(fromComposite)) {
      continue;
    }
    syntheticKeys.add(fromComposite);
    const targetDepth = realDepthMap.get(toComposite) ?? 1;
    const anchorDepth = Math.max(0, targetDepth - 1);

    const anchorNode: LayoutNode = {
      key: fromComposite,
      moduleSourceFile: edge.moduleSourceFile,
      nodeKey: edge.fromNodeKey,
      label: edge.fromNodeKey,
      sublabel: edge.moduleSourceFile || 'parent',
      depth: anchorDepth,
      x: 0,
      y: 0,
      width: NODE_WIDTH,
      height: NODE_HEIGHT,
      synthetic: true,
      data: null,
    };

    const column = depthByColumn.get(anchorDepth) ?? [];
    column.push(anchorNode);
    depthByColumn.set(anchorDepth, column);
  }

  const orderedDepths = [...depthByColumn.keys()].sort((a, b) => a - b);
  const nodeByKey = new Map<string, LayoutNode>();
  const positionedNodes: LayoutNode[] = [];
  let maxColumnHeight = 0;

  orderedDepths.forEach((depth, colIndex) => {
    const column = depthByColumn.get(depth) ?? [];
    column.sort((a, b) => {
      if (a.synthetic !== b.synthetic) return a.synthetic ? -1 : 1;
      const byModule = compareStrings(a.moduleSourceFile, b.moduleSourceFile);
      if (byModule !== 0) return byModule;
      return compareStrings(a.nodeKey, b.nodeKey);
    });

    const x = PADDING + colIndex * (NODE_WIDTH + COLUMN_GAP);
    column.forEach((node, rowIndex) => {
      node.x = x;
      node.y = PADDING + rowIndex * (NODE_HEIGHT + ROW_GAP);
      nodeByKey.set(node.key, node);
      positionedNodes.push(node);
    });

    const colHeight = column.length * NODE_HEIGHT + Math.max(0, column.length - 1) * ROW_GAP;
    if (colHeight > maxColumnHeight) {
      maxColumnHeight = colHeight;
    }
  });

  const positionedEdges: LayoutEdge[] = [];
  for (const edge of sortedEdges) {
    const fromKey = moduleNodeCompositeKey(edge.moduleSourceFile, edge.fromNodeKey);
    const toKey = moduleNodeCompositeKey(edge.moduleSourceFile, edge.toNodeKey);
    const fromNode = nodeByKey.get(fromKey);
    const toNode = nodeByKey.get(toKey);
    if (!fromNode || !toNode) {
      continue;
    }
    positionedEdges.push({
      key: `${edge.moduleSourceFile}|${edge.fromNodeKey}|${edge.toNodeKey}|${edge.scope ?? ''}`,
      moduleSourceFile: edge.moduleSourceFile,
      fromKey,
      toKey,
      fromX: fromNode.x + fromNode.width,
      fromY: fromNode.y + fromNode.height / 2,
      toX: toNode.x,
      toY: toNode.y + toNode.height / 2,
      scope: edge.scope,
      optional: edge.optional,
      unresolvedTarget: toNode.data?.resolutionStatus === 'UNRESOLVED',
    });
  }

  const width = Math.max(
    400,
    PADDING * 2 + orderedDepths.length * NODE_WIDTH + Math.max(0, orderedDepths.length - 1) * COLUMN_GAP,
  );
  const height = Math.max(240, PADDING * 2 + maxColumnHeight);

  return {
    nodes: positionedNodes,
    edges: positionedEdges,
    width,
    height,
  };
}
