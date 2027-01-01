import { useMemo, useRef, useState, type PointerEvent, type WheelEvent } from 'react';
import type {
  GraphEdgeDto,
  GraphNodeDto,
  ModuleSummaryDto,
  PaginationMeta,
  UpgradeCandidateDto,
} from '../../types/api';
import { computeDeterministicGraphLayout, moduleNodeCompositeKey } from './graphLayout';

export const LARGE_GRAPH_NODE_THRESHOLD = 60;
export const LARGE_GRAPH_TOTAL_THRESHOLD = 100;

interface DependencyGraphViewProps {
  modules: ModuleSummaryDto[];
  nodes: GraphNodeDto[];
  edges: GraphEdgeDto[];
  pagination: PaginationMeta | null;
  selectedModule: string;
  onModuleChange: (moduleSourceFile: string) => void;
  onPageChange: (nextPage: number) => void;
  upgradeCandidates?: UpgradeCandidateDto[];
}

function truncateLabel(text: string, maxLength = 28): string {
  if (text.length <= maxLength) return text;
  return `${text.slice(0, maxLength - 1)}…`;
}

function findMatchingCandidate(
  node: GraphNodeDto,
  candidates: UpgradeCandidateDto[],
): UpgradeCandidateDto | null {
  return (
    candidates.find((c) => {
      const moduleMatches = !c.moduleSourceFile || c.moduleSourceFile === node.moduleSourceFile;
      const classifierMatches = (c.classifier ?? '') === (node.classifier ?? '');
      return (
        moduleMatches &&
        classifierMatches &&
        c.groupId === node.groupId &&
        c.artifactId === node.artifactId &&
        c.currentVersion === (node.version ?? '')
      );
    }) ?? null
  );
}

export function DependencyGraphView({
  modules,
  nodes,
  edges,
  pagination,
  selectedModule,
  onModuleChange,
  onPageChange,
  upgradeCandidates = [],
}: DependencyGraphViewProps) {
  const [viewMode, setViewMode] = useState<'graph' | 'table'>('graph');
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedCompositeKey, setSelectedCompositeKey] = useState<string | null>(null);
  const [scale, setScale] = useState(1);
  const [offset, setOffset] = useState({ x: 0, y: 0 });
  const dragState = useRef<{ x: number; y: number; startX: number; startY: number } | null>(null);

  const normalizedQuery = searchQuery.trim().toLowerCase();

  const filteredNodes = useMemo(() => {
    if (!normalizedQuery) return nodes;
    return nodes.filter((node) =>
      `${node.groupId}:${node.artifactId}:${node.version ?? ''} ${node.moduleSourceFile} ${node.scope ?? ''}`
        .toLowerCase()
        .includes(normalizedQuery),
    );
  }, [nodes, normalizedQuery]);

  const filteredEdges = useMemo(() => {
    if (!normalizedQuery) return edges;
    const allowedTargets = new Set(
      filteredNodes.map((node) => moduleNodeCompositeKey(node.moduleSourceFile, node.nodeKey)),
    );
    return edges.filter((edge) =>
      allowedTargets.has(moduleNodeCompositeKey(edge.moduleSourceFile, edge.toNodeKey)),
    );
  }, [edges, filteredNodes, normalizedQuery]);

  const layout = useMemo(
    () => computeDeterministicGraphLayout(filteredNodes, filteredEdges),
    [filteredEdges, filteredNodes],
  );

  const selectedNode = useMemo(() => {
    if (!selectedCompositeKey) return null;
    return (
      nodes.find((node) => moduleNodeCompositeKey(node.moduleSourceFile, node.nodeKey) === selectedCompositeKey) ?? null
    );
  }, [nodes, selectedCompositeKey]);

  const incomingEdges = useMemo(() => {
    if (!selectedNode) return [];
    return edges.filter(
      (e) => e.moduleSourceFile === selectedNode.moduleSourceFile && e.toNodeKey === selectedNode.nodeKey,
    );
  }, [edges, selectedNode]);

  const outgoingEdges = useMemo(() => {
    if (!selectedNode) return [];
    return edges.filter(
      (e) => e.moduleSourceFile === selectedNode.moduleSourceFile && e.fromNodeKey === selectedNode.nodeKey,
    );
  }, [edges, selectedNode]);

  const matchingCandidate = useMemo(() => {
    if (!selectedNode) return null;
    return findMatchingCandidate(selectedNode, upgradeCandidates);
  }, [selectedNode, upgradeCandidates]);

  const counts = useMemo(() => {
    let direct = 0;
    let transitive = 0;
    let unresolved = 0;
    for (const node of nodes) {
      if (node.direct) direct += 1;
      else transitive += 1;
      if (node.resolutionStatus === 'UNRESOLVED') unresolved += 1;
    }
    return { direct, transitive, unresolved };
  }, [nodes]);

  const isLargeGraph =
    nodes.length > LARGE_GRAPH_NODE_THRESHOLD ||
    (pagination !== null && pagination.totalElements > LARGE_GRAPH_TOTAL_THRESHOLD);

  const handleZoomIn = () => setScale((s) => Math.min(2.5, Number((s + 0.2).toFixed(2))));
  const handleZoomOut = () => setScale((s) => Math.max(0.4, Number((s - 0.2).toFixed(2))));
  const handleFitView = () => {
    setScale(1);
    setOffset({ x: 0, y: 0 });
  };

  const handleWheel = (event: WheelEvent<HTMLDivElement>) => {
    event.preventDefault();
    const delta = event.deltaY < 0 ? 0.1 : -0.1;
    setScale((s) => Math.min(2.5, Math.max(0.4, Number((s + delta).toFixed(2)))));
  };

  const handlePointerDown = (event: PointerEvent<HTMLDivElement>) => {
    if ((event.target as Element).closest('[data-graph-node="true"]')) {
      return;
    }
    dragState.current = {
      x: offset.x,
      y: offset.y,
      startX: event.clientX,
      startY: event.clientY,
    };
  };

  const handlePointerMove = (event: PointerEvent<HTMLDivElement>) => {
    if (!dragState.current) return;
    setOffset({
      x: dragState.current.x + (event.clientX - dragState.current.startX),
      y: dragState.current.y + (event.clientY - dragState.current.startY),
    });
  };

  const handlePointerUp = () => {
    dragState.current = null;
  };

  const currentPage = pagination?.page ?? 0;
  const totalPages = pagination?.totalPages ?? 1;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
      <div
        style={{
          display: 'flex',
          flexWrap: 'wrap',
          gap: '0.75rem',
          alignItems: 'center',
          justifyContent: 'space-between',
          padding: '0.75rem 1rem',
          border: '1px solid #e2e8f0',
          borderRadius: '8px',
          background: '#f8fafc',
        }}
      >
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.5rem', alignItems: 'center' }}>
          <label htmlFor="module-filter" style={{ fontSize: '0.875rem', fontWeight: 500 }}>
            Module:
          </label>
          <select
            id="module-filter"
            value={selectedModule}
            onChange={(e) => {
              setSelectedCompositeKey(null);
              onModuleChange(e.target.value);
            }}
          >
            <option value="">All modules ({modules.length})</option>
            {modules.map((m) => (
              <option key={m.sourceFile} value={m.sourceFile}>
                {m.sourceFile} ({m.nodeCount} nodes)
              </option>
            ))}
          </select>

          <input
            type="search"
            aria-label="Filter dependencies"
            placeholder="Filter by group, artifact, version..."
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            style={{ minWidth: '220px' }}
          />
        </div>

        <div style={{ display: 'flex', gap: '0.4rem', alignItems: 'center' }}>
          <button
            type="button"
            aria-pressed={viewMode === 'graph'}
            onClick={() => setViewMode('graph')}
            style={{ fontWeight: viewMode === 'graph' ? 700 : 400 }}
          >
            Graph
          </button>
          <button
            type="button"
            aria-pressed={viewMode === 'table'}
            onClick={() => setViewMode('table')}
            style={{ fontWeight: viewMode === 'table' ? 700 : 400 }}
          >
            Table
          </button>
          {viewMode === 'graph' && (
            <>
              <button type="button" onClick={handleZoomOut} aria-label="Zoom out">
                −
              </button>
              <span style={{ fontSize: '0.8rem', minWidth: '42px', textAlign: 'center' }}>
                {Math.round(scale * 100)}%
              </span>
              <button type="button" onClick={handleZoomIn} aria-label="Zoom in">
                +
              </button>
              <button type="button" onClick={handleFitView}>
                Fit view
              </button>
            </>
          )}
        </div>
      </div>

      <div style={{ display: 'flex', flexWrap: 'wrap', gap: '1rem', fontSize: '0.85rem', color: '#334155' }}>
        <span>
          <strong>Page nodes:</strong> {nodes.length}
          {pagination ? ` / ${pagination.totalElements} total` : ''}
        </span>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem' }}>
          <span style={{ width: 10, height: 10, borderRadius: 2, background: '#dbeafe', border: '1.5px solid #2563eb' }} />
          Direct ({counts.direct})
        </span>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem' }}>
          <span style={{ width: 10, height: 10, borderRadius: 2, background: '#f1f5f9', border: '1.5px solid #64748b' }} />
          Transitive ({counts.transitive})
        </span>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem' }}>
          <span style={{ width: 10, height: 10, borderRadius: 2, background: '#fef2f2', border: '1.5px dashed #dc2626' }} />
          Unresolved ({counts.unresolved})
        </span>
      </div>

      {isLargeGraph && (
        <div
          role="status"
          style={{
            padding: '0.65rem 1rem',
            borderRadius: '6px',
            background: '#fffbeb',
            border: '1px solid #f59e0b',
            color: '#92400e',
            fontSize: '0.875rem',
          }}
        >
          Large dependency graph detected ({pagination?.totalElements ?? nodes.length} total nodes). Showing page{' '}
          {currentPage + 1} of {Math.max(1, totalPages)}. Filter by module or switch to the Table view for faster
          inspection.
        </div>
      )}

      <div style={{ display: 'grid', gridTemplateColumns: selectedNode ? '1fr 300px' : '1fr', gap: '1rem', alignItems: 'start' }}>
        {viewMode === 'graph' ? (
          <div
            data-testid="dependency-graph-canvas"
            onWheel={handleWheel}
            onPointerDown={handlePointerDown}
            onPointerMove={handlePointerMove}
            onPointerUp={handlePointerUp}
            onPointerLeave={handlePointerUp}
            style={{
              border: '1px solid #cbd5e1',
              borderRadius: '8px',
              background: '#ffffff',
              overflow: 'auto',
              minHeight: '380px',
              maxHeight: '620px',
              cursor: 'grab',
            }}
          >
            {filteredNodes.length === 0 ? (
              <div style={{ padding: '2rem', textAlign: 'center', color: '#64748b' }}>
                No dependencies match the current filter.
              </div>
            ) : (
              <svg
                role="img"
                aria-label="Dependency graph visualization"
                width={layout.width}
                height={layout.height}
                viewBox={`0 0 ${layout.width} ${layout.height}`}
                style={{
                  display: 'block',
                  transform: `translate(${offset.x}px, ${offset.y}px) scale(${scale})`,
                  transformOrigin: 'top left',
                }}
              >
                <defs>
                  <marker
                    id="ug-arrow-default"
                    viewBox="0 0 10 10"
                    refX="9"
                    refY="5"
                    markerWidth="6"
                    markerHeight="6"
                    orient="auto-start-reverse"
                  >
                    <path d="M 0 1 L 10 5 L 0 9 z" fill="#64748b" />
                  </marker>
                  <marker
                    id="ug-arrow-unresolved"
                    viewBox="0 0 10 10"
                    refX="9"
                    refY="5"
                    markerWidth="6"
                    markerHeight="6"
                    orient="auto-start-reverse"
                  >
                    <path d="M 0 1 L 10 5 L 0 9 z" fill="#dc2626" />
                  </marker>
                </defs>

                {layout.edges.map((edge) => {
                  const midX = (edge.fromX + edge.toX) / 2;
                  const pathD = `M ${edge.fromX} ${edge.fromY} C ${midX} ${edge.fromY}, ${midX} ${edge.toY}, ${edge.toX} ${edge.toY}`;
                  const color = edge.unresolvedTarget ? '#dc2626' : '#64748b';
                  return (
                    <path
                      key={edge.key}
                      data-testid="graph-edge"
                      d={pathD}
                      fill="none"
                      stroke={color}
                      strokeWidth={edge.optional ? 1.25 : 1.75}
                      strokeDasharray={edge.optional || edge.unresolvedTarget ? '5 4' : undefined}
                      markerEnd={`url(#${edge.unresolvedTarget ? 'ug-arrow-unresolved' : 'ug-arrow-default'})`}
                    />
                  );
                })}

                {layout.nodes.map((layoutNode) => {
                  const isUnresolved = layoutNode.data?.resolutionStatus === 'UNRESOLVED';
                  const isDirect = Boolean(layoutNode.data?.direct);
                  const isSelected = !layoutNode.synthetic && layoutNode.key === selectedCompositeKey;

                  let fill = '#f8fafc';
                  let stroke = '#94a3b8';
                  let dash: string | undefined;

                  if (!layoutNode.synthetic) {
                    if (isUnresolved) {
                      fill = '#fef2f2';
                      stroke = '#dc2626';
                      dash = '5 3';
                    } else if (isDirect) {
                      fill = '#eff6ff';
                      stroke = '#2563eb';
                    } else {
                      fill = '#f1f5f9';
                      stroke = '#64748b';
                    }
                  } else {
                    fill = '#eef2ff';
                    stroke = '#6366f1';
                    dash = '3 3';
                  }

                  return (
                    <g
                      key={layoutNode.key}
                      data-graph-node="true"
                      data-node-kind={
                        layoutNode.synthetic
                          ? 'root'
                          : isUnresolved
                            ? 'unresolved'
                            : isDirect
                              ? 'direct'
                              : 'transitive'
                      }
                      transform={`translate(${layoutNode.x}, ${layoutNode.y})`}
                      onClick={() => {
                        if (!layoutNode.synthetic) {
                          setSelectedCompositeKey(layoutNode.key);
                        }
                      }}
                      style={{ cursor: layoutNode.synthetic ? 'default' : 'pointer' }}
                      role={layoutNode.synthetic ? undefined : 'button'}
                      tabIndex={layoutNode.synthetic ? undefined : 0}
                      aria-label={
                        layoutNode.synthetic
                          ? `Parent ${layoutNode.label}`
                          : `${layoutNode.label} ${layoutNode.sublabel}`
                      }
                      onKeyDown={(e) => {
                        if (!layoutNode.synthetic && (e.key === 'Enter' || e.key === ' ')) {
                          e.preventDefault();
                          setSelectedCompositeKey(layoutNode.key);
                        }
                      }}
                    >
                      <rect
                        width={layoutNode.width}
                        height={layoutNode.height}
                        rx={8}
                        fill={fill}
                        stroke={isSelected ? '#0f172a' : stroke}
                        strokeWidth={isSelected ? 3 : 1.5}
                        strokeDasharray={dash}
                      />
                      <text x={12} y={24} fontSize={12} fontWeight={600} fill="#0f172a">
                        {truncateLabel(layoutNode.label, 28)}
                      </text>
                      <text x={12} y={42} fontSize={11} fill="#475569">
                        {truncateLabel(layoutNode.sublabel, 30)}
                      </text>
                      {!layoutNode.synthetic && (
                        <text x={12} y={56} fontSize={10} fill={isUnresolved ? '#b91c1c' : '#64748b'}>
                          {isUnresolved
                            ? 'UNRESOLVED'
                            : `${isDirect ? 'DIRECT' : 'TRANSITIVE'} · d${layoutNode.depth}${layoutNode.data?.scope ? ` · ${layoutNode.data.scope}` : ''}`}
                        </text>
                      )}
                    </g>
                  );
                })}
              </svg>
            )}
          </div>
        ) : (
          <div style={{ border: '1px solid #cbd5e1', borderRadius: '8px', overflowX: 'auto' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: '0.875rem' }}>
              <thead>
                <tr style={{ background: '#f1f5f9', textAlign: 'left' }}>
                  <th style={{ padding: '0.5rem' }}>Coordinates</th>
                  <th style={{ padding: '0.5rem' }}>Version</th>
                  <th style={{ padding: '0.5rem' }}>Module</th>
                  <th style={{ padding: '0.5rem' }}>Type</th>
                  <th style={{ padding: '0.5rem' }}>Scope</th>
                  <th style={{ padding: '0.5rem' }}>Depth</th>
                  <th style={{ padding: '0.5rem' }}>Status</th>
                </tr>
              </thead>
              <tbody>
                {filteredNodes.length === 0 ? (
                  <tr>
                    <td colSpan={7} style={{ padding: '1.5rem', textAlign: 'center', color: '#64748b' }}>
                      No dependencies match the current filter.
                    </td>
                  </tr>
                ) : (
                  filteredNodes.map((node) => {
                    const key = moduleNodeCompositeKey(node.moduleSourceFile, node.nodeKey);
                    const isSelected = key === selectedCompositeKey;
                    return (
                      <tr
                        key={node.id}
                        onClick={() => setSelectedCompositeKey(key)}
                        style={{
                          cursor: 'pointer',
                          background: isSelected ? '#eff6ff' : 'transparent',
                          borderTop: '1px solid #e2e8f0',
                        }}
                      >
                        <td style={{ padding: '0.5rem', fontWeight: 500 }}>
                          {node.groupId}:{node.artifactId}
                        </td>
                        <td style={{ padding: '0.5rem' }}>{node.version ?? '—'}</td>
                        <td style={{ padding: '0.5rem' }}>{node.moduleSourceFile}</td>
                        <td style={{ padding: '0.5rem' }}>{node.direct ? 'Direct' : 'Transitive'}</td>
                        <td style={{ padding: '0.5rem' }}>{node.scope ?? '—'}</td>
                        <td style={{ padding: '0.5rem' }}>{node.depth}</td>
                        <td style={{ padding: '0.5rem', color: node.resolutionStatus === 'UNRESOLVED' ? '#b91c1c' : '#15803d' }}>
                          {node.resolutionStatus}
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        )}

        {selectedNode && (
          <aside
            aria-label="Selected dependency details"
            style={{
              border: '1px solid #cbd5e1',
              borderRadius: '8px',
              padding: '1rem',
              background: '#f8fafc',
              fontSize: '0.85rem',
              display: 'flex',
              flexDirection: 'column',
              gap: '0.5rem',
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <h3 style={{ margin: 0, fontSize: '0.95rem' }}>Dependency Details</h3>
              <button type="button" onClick={() => setSelectedCompositeKey(null)} aria-label="Close details">
                ×
              </button>
            </div>
            <div>
              <strong>Coordinates:</strong> {selectedNode.groupId}:{selectedNode.artifactId}
            </div>
            <div>
              <strong>Version:</strong> {selectedNode.version ?? '—'}
            </div>
            <div>
              <strong>Module:</strong> {selectedNode.moduleSourceFile}
            </div>
            <div>
              <strong>Type:</strong> {selectedNode.direct ? 'Direct' : 'Transitive'} (depth {selectedNode.depth})
            </div>
            <div>
              <strong>Scope:</strong> {selectedNode.scope ?? '—'}
              {selectedNode.optional ? ' (optional)' : ''}
            </div>
            <div>
              <strong>Packaging / Classifier:</strong> {selectedNode.packaging ?? '—'} / {selectedNode.classifier || '—'}
            </div>
            <div>
              <strong>Status:</strong>{' '}
              <span style={{ color: selectedNode.resolutionStatus === 'UNRESOLVED' ? '#b91c1c' : '#15803d', fontWeight: 600 }}>
                {selectedNode.resolutionStatus}
              </span>
            </div>
            <div style={{ wordBreak: 'break-all', fontSize: '0.75rem', color: '#64748b' }}>
              <strong>Node key:</strong> {selectedNode.nodeKey}
            </div>

            {matchingCandidate && (
              <div
                style={{
                  marginTop: '0.25rem',
                  padding: '0.5rem',
                  borderRadius: '6px',
                  background: '#ecfdf5',
                  border: '1px solid #10b981',
                }}
              >
                <strong>Upgrade available ({matchingCandidate.updateType}):</strong>{' '}
                {matchingCandidate.currentVersion} → {matchingCandidate.candidateVersion}
                <div style={{ fontSize: '0.75rem', color: '#065f46', marginTop: '0.25rem' }}>
                  {matchingCandidate.rationale}
                </div>
              </div>
            )}

            <div>
              <strong>Incoming edges ({incomingEdges.length}):</strong>
              {incomingEdges.length === 0 ? (
                <div style={{ color: '#64748b' }}>None on this page</div>
              ) : (
                <ul style={{ margin: '0.25rem 0 0', paddingLeft: '1.1rem' }}>
                  {incomingEdges.map((e, idx) => (
                    <li key={idx} style={{ wordBreak: 'break-all' }}>
                      {e.fromNodeKey}
                    </li>
                  ))}
                </ul>
              )}
            </div>
            <div>
              <strong>Outgoing edges ({outgoingEdges.length}):</strong>
              {outgoingEdges.length === 0 ? (
                <div style={{ color: '#64748b' }}>None on this page</div>
              ) : (
                <ul style={{ margin: '0.25rem 0 0', paddingLeft: '1.1rem' }}>
                  {outgoingEdges.map((e, idx) => (
                    <li key={idx} style={{ wordBreak: 'break-all' }}>
                      {e.toNodeKey}
                    </li>
                  ))}
                </ul>
              )}
            </div>
          </aside>
        )}
      </div>

      {pagination && pagination.totalPages > 1 && (
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', fontSize: '0.875rem' }}>
          <span>
            Page {currentPage + 1} of {totalPages} ({pagination.totalElements} dependencies)
          </span>
          <div style={{ display: 'flex', gap: '0.5rem' }}>
            <button
              type="button"
              disabled={currentPage <= 0}
              onClick={() => {
                setSelectedCompositeKey(null);
                onPageChange(currentPage - 1);
              }}
            >
              Previous
            </button>
            <button
              type="button"
              disabled={currentPage + 1 >= totalPages}
              onClick={() => {
                setSelectedCompositeKey(null);
                onPageChange(currentPage + 1);
              }}
            >
              Next
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
