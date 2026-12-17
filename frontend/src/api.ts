export interface Health {
  status: string;
  service: string;
  version: string;
  aiProvider: string;
  chatModel: string;
  embeddingModel: string;
  authRequired: boolean;
  maxUploadBytes: number;
}

export interface DocumentInfo {
  id: string;
  name: string;
  sizeBytes: number;
  pageCount: number;
  chunkCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface UploadResult {
  status: "CREATED" | "REPLACED" | "UNCHANGED";
  message: string;
  document: DocumentInfo;
}

export interface Source {
  number: number;
  documentId: string;
  documentName: string;
  pageStart: number;
  pageEnd: number;
  score: number;
  text: string;
}

export interface AskResult {
  question: string;
  answer: string;
  sources: Source[];
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly body: Record<string, unknown> = {},
  ) {
    super(message);
  }
}

const BASE = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.replace(/\/$/, "") ?? "";
const KEY_STORAGE = "documind.accessKey";

let accessKey: string | null = readStoredKey();

function readStoredKey(): string | null {
  try {
    return localStorage.getItem(KEY_STORAGE);
  } catch {
    return null;
  }
}

export function hasAccessKey(): boolean {
  return accessKey !== null && accessKey !== "";
}

export function setAccessKey(key: string | null) {
  accessKey = key;
  try {
    if (key) localStorage.setItem(KEY_STORAGE, key);
    else localStorage.removeItem(KEY_STORAGE);
  } catch {
    // Storage can be unavailable (private windows); the key then lasts for this tab only.
  }
}

function headers(extra: Record<string, string> = {}): Record<string, string> {
  return accessKey ? { ...extra, "X-API-Key": accessKey } : extra;
}

function toError(status: number, text: string): ApiError {
  try {
    const body = JSON.parse(text) as Record<string, unknown>;
    const detail = (body.detail as string) || (body.title as string) || `The server answered with status ${status}.`;
    return new ApiError(status, (body.code as string) ?? "ERROR", detail, body);
  } catch {
    return new ApiError(status, "ERROR", `The server answered with status ${status}.`);
  }
}

const unreachable = () =>
  new ApiError(0, "NETWORK", "Can't reach the DocuMind server. Check that the backend is running.");

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  let response: Response;
  try {
    response = await fetch(BASE + path, { ...init, headers: headers(init.headers as Record<string, string>) });
  } catch {
    throw unreachable();
  }
  if (!response.ok) {
    throw toError(response.status, await response.text());
  }
  return response.status === 204 ? (undefined as T) : ((await response.json()) as T);
}

export const api = {
  health: () => request<Health>("/api/health"),

  listDocuments: () => request<DocumentInfo[]>("/api/documents"),

  deleteDocument: (id: string) => request<void>(`/api/documents/${encodeURIComponent(id)}`, { method: "DELETE" }),

  ask: (question: string, documentIds: string[], topK = 5) =>
    request<AskResult>("/api/ask", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ question, topK, documentIds: documentIds.length ? documentIds : undefined }),
    }),

  /** Uses XHR rather than fetch so the caller can show upload progress. */
  upload(file: File, onProgress: (fraction: number) => void): Promise<UploadResult> {
    return new Promise((resolve, reject) => {
      const xhr = new XMLHttpRequest();
      xhr.open("POST", BASE + "/api/documents");
      Object.entries(headers()).forEach(([name, value]) => xhr.setRequestHeader(name, value));
      xhr.upload.onprogress = (event) => {
        if (event.lengthComputable) onProgress(event.loaded / event.total);
      };
      xhr.upload.onload = () => onProgress(1);
      xhr.onload = () => {
        if (xhr.status >= 200 && xhr.status < 300) resolve(JSON.parse(xhr.responseText) as UploadResult);
        else reject(toError(xhr.status, xhr.responseText));
      };
      xhr.onerror = () => reject(unreachable());
      const form = new FormData();
      form.append("file", file);
      xhr.send(form);
    });
  },
};
