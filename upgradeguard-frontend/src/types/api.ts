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
