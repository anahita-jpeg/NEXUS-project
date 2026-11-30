/*
 * TypeScript mirrors of the backend's response DTOs (see docs/API.md and the OpenAPI document at /v3/api-docs).
 * Kept by hand and small on purpose; every field here is one the UI actually reads.
 */

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface User {
  id: string;
  email: string;
  displayName: string;
  createdAt: string;
}

export interface TokenResponse {
  accessToken: string;
  tokenType: string;
  expiresAt: string;
  user: User;
}

export type WorkspaceRole = "OWNER" | "EDITOR" | "VIEWER";

export interface Workspace {
  id: string;
  name: string;
  description: string | null;
  role: WorkspaceRole;
  createdAt: string;
  updatedAt: string;
}

export interface Project {
  id: string;
  workspaceId: string;
  name: string;
  description: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface DocumentItem {
  id: string;
  workspaceId: string;
  projectId: string;
  filename: string;
  fileType: "PDF" | "DOCX" | "TXT" | "MD";
  sizeBytes: number;
  status: string;
  pageCount: number | null;
  chunkCount: number;
  errorMessage: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface Job {
  id: string;
  documentId: string;
  documentName: string | null;
  kind: "PROCESS" | "REINDEX";
  state: "QUEUED" | "RUNNING" | "SUCCEEDED" | "FAILED";
  attempts: number;
  maxAttempts: number;
  runAfter: string;
  lastError: string | null;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  durationMs: number | null;
  retryable: boolean;
}

export interface SearchResult {
  chunkId: string;
  documentId: string;
  projectId: string;
  filename: string;
  chunkIndex: number;
  page: number | null;
  section: string | null;
  text: string;
  score: number;
}

export interface Conversation {
  id: string;
  workspaceId: string;
  projectId: string | null;
  title: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface Citation {
  ref: number;
  chunkId: string | null;
  documentId: string | null;
  documentName: string;
  page: number | null;
  section: string | null;
  snippet: string;
  score: number;
}

export interface Message {
  id: string;
  role: "USER" | "ASSISTANT";
  content: string;
  grounded: boolean | null;
  provider: string | null;
  model: string | null;
  createdAt: string;
  citations: Citation[];
}
