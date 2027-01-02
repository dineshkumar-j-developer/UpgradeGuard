export interface PaginationMeta {
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ApiEnvelope<T> {
  data: T;
  meta: {
    requestId: string;
    pagination?: PaginationMeta;
  };
}

export interface ErrorDetail {
  field: string;
  reason: string;
}

export interface ErrorEnvelope {
  error: {
    code: string;
    message: string;
    details: ErrorDetail[];
    requestId: string;
  };
}

export interface UserDto {
  id: string;
  email: string;
  displayName: string;
  status: 'ACTIVE' | 'DISABLED';
  createdAt: string;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: 'Bearer';
  expiresInSeconds: number;
  user: UserDto;
}

export interface ProjectDto {
  id: string;
  name: string;
  description: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface RepositoryConnectionDto {
  id: string;
  projectId: string;
  provider: 'GITHUB';
  providerRepositoryId: string;
  ownerLogin: string;
  repositoryName: string;
  defaultBranch: string;
  connectionStatus: 'ACTIVE' | 'REVOKED' | 'DISCONNECTED';
  connectedAt: string;
}

export interface DiscoveryDto {
  repositoryId: string;
  commitSha: string | null;
  buildTool: 'MAVEN' | 'GRADLE' | 'UNKNOWN';
  pomFiles: Array<{ path: string; role: string; packaging: string }>;
  profiles: Array<{ id: string; activeByDefault: boolean }>;
  diagnostics: string[];
}

export interface SnapshotSummaryDto {
  id: string;
  repositoryId: string;
  commitSha: string | null;
  contextKey: string;
  status: 'COMPLETED' | 'PARTIAL' | 'FAILED';
  complete: boolean;
  moduleCount: number;
  nodeCount: number;
  createdAt: string;
}

export interface NodeSnapshotDto {
  nodeKey: string;
  groupId: string;
  artifactId: string;
  version: string | null;
  packaging: string | null;
  classifier: string | null;
  scope: string | null;
  optional: boolean;
  direct: boolean;
  depth: number;
  resolved: boolean;
  parentNodeKey: string | null;
}

export interface SnapshotDetailDto {
  id: string;
  repositoryId: string;
  commitSha: string | null;
  contextKey: string;
  status: 'COMPLETED' | 'PARTIAL' | 'FAILED';
  complete: boolean;
  diagnosticsJson: string;
  createdAt: string;
  modules: Array<{
    id: string;
    sourceFile: string;
    moduleCoordinates: string | null;
    complete: boolean;
    nodes: NodeSnapshotDto[];
    unresolvedJson: string;
    conflictsJson: string;
  }>;
}

export interface ModuleSummaryDto {
  sourceFile: string;
  moduleCoordinates: string | null;
  complete: boolean;
  nodeCount: number;
  edgeCount: number;
}

export interface GraphNodeDto {
  id: string;
  moduleSourceFile: string;
  nodeKey: string;
  groupId: string;
  artifactId: string;
  version: string | null;
  packaging: string | null;
  classifier: string | null;
  scope: string | null;
  optional: boolean;
  direct: boolean;
  depth: number;
  resolutionStatus: 'RESOLVED' | 'UNRESOLVED' | string;
}

export interface GraphEdgeDto {
  moduleSourceFile: string;
  fromNodeKey: string;
  toNodeKey: string;
  scope: string | null;
  optional: boolean;
}

export interface DependencyGraphResponseDto {
  analysisId: string;
  contextKey: string;
  status: string;
  complete: boolean;
  modules: ModuleSummaryDto[];
  nodes: GraphNodeDto[];
  edges: GraphEdgeDto[];
}

export interface PagedResponse<T> {
  data: T;
  pagination: PaginationMeta | null;
}

export interface UpgradeCandidateDto {
  moduleSourceFile?: string;
  groupId: string;
  artifactId: string;
  classifier?: string;
  currentVersion: string;
  candidateVersion: string;
  updateType: 'PATCH' | 'MINOR' | 'MAJOR';
  metadataSource: string;
  rationale: string;
}

export interface UpgradeCandidatesResponseDto {
  analysisId: string;
  candidates: UpgradeCandidateDto[];
  diagnostics: string[];
}

export interface DiffSummaryDto {
  upgradedCount: number;
  addedCount: number;
  removedCount: number;
  unchangedCount: number;
}

export type DependencyChangeType = 'ADDED' | 'REMOVED' | 'UPGRADED' | string;

export interface DependencyChangeDto {
  groupId: string;
  artifactId: string;
  changeType: DependencyChangeType;
  fromVersion: string | null;
  toVersion: string | null;
}

export interface DependencyDiffResponseDto {
  baselineAnalysisId: string;
  candidateAnalysisId: string;
  baselineStatus: string;
  candidateStatus: string;
  summary: DiffSummaryDto;
  changes: DependencyChangeDto[];
}

export interface GitHubAuthorizeResponseDto {
  authorizationUrl: string;
}

export interface GitHubGrantSummaryDto {
  grantId: string;
  githubInstallationId: number | null;
  githubAccountLogin: string;
  status: 'ACTIVE' | 'REVOKED' | 'EXPIRED' | string;
  connectedAt: string;
}
