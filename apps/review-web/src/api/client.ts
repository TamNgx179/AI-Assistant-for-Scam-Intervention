/**
 * HTTP client for the review web. Same origin only (Vite proxy in dev, Caddy in production).
 * The access token lives in memory; the refresh token is an HttpOnly cookie the browser sends to
 * /v1/auth/web/* by itself, so no script can read it. One refresh at a time is shared by every
 * request that hits a 401.
 */

export interface UserSummary {
  id: string;
  email: string;
  role: 'USER' | 'REVIEWER' | 'ADMIN';
}

export interface WebSession {
  tokenType: string;
  accessToken: string;
  accessTokenExpiresIn: number;
  user: UserSummary;
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly retryAfterSeconds?: number;
  readonly fields: Record<string, string>;

  constructor(status: number, code: string, detail?: string, retryAfterSeconds?: number, fields: Record<string, string> = {}) {
    super(detail ?? code);
    this.status = status;
    this.code = code;
    this.retryAfterSeconds = retryAfterSeconds;
    this.fields = fields;
  }

  get isNetwork() {
    return this.status === 0;
  }
}

/** Sent on every /v1/auth/web/* call: another site cannot add it without a CORS preflight. */
export const REVIEW_HEADER = { 'X-Fraud-Review': '1' } as const;

let accessToken: string | null = null;
let refreshing: Promise<WebSession> | null = null;
let onSessionLost: (() => void) | null = null;

export function setAccessToken(token: string | null) {
  accessToken = token;
}

export function getAccessToken() {
  return accessToken;
}

/** Called when a refresh fails while the user was working (the session store goes back to login). */
export function setSessionLostHandler(handler: (() => void) | null) {
  onSessionLost = handler;
}

async function toError(response: Response): Promise<ApiError> {
  const retry = Number(response.headers.get('Retry-After'));
  let body: { code?: string; detail?: string; errors?: { field: string; code: string }[] } = {};
  try {
    body = await response.json();
  } catch {
    // Not JSON (proxy error page, empty body): fall back to the status.
  }
  const fields: Record<string, string> = {};
  for (const error of body.errors ?? []) {
    if (!(error.field in fields)) fields[error.field] = error.code;
  }
  return new ApiError(response.status, body.code ?? `HTTP_${response.status}`, body.detail, Number.isFinite(retry) && retry > 0 ? retry : undefined, fields);
}

async function send(path: string, init: RequestInit): Promise<Response> {
  try {
    return await fetch(path, { credentials: 'same-origin', ...init });
  } catch {
    throw new ApiError(0, 'NETWORK');
  }
}

async function json<T>(response: Response): Promise<T> {
  if (!response.ok) throw await toError(response);
  return (response.status === 204 ? undefined : await response.json()) as T;
}

/** Shared refresh: concurrent callers wait for the same request. */
export function refreshSession(): Promise<WebSession> {
  if (!refreshing) {
    refreshing = (async () => {
      const response = await send('/v1/auth/web/refresh', { method: 'POST', headers: { ...REVIEW_HEADER } });
      const session = await json<WebSession>(response);
      setAccessToken(session.accessToken);
      return session;
    })().finally(() => {
      refreshing = null;
    });
  }
  return refreshing;
}

export async function webLogin(email: string, password: string): Promise<WebSession> {
  const response = await send('/v1/auth/web/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...REVIEW_HEADER },
    body: JSON.stringify({ email, password }),
  });
  const session = await json<WebSession>(response);
  setAccessToken(session.accessToken);
  return session;
}

export async function webLogout(): Promise<void> {
  try {
    await send('/v1/auth/web/logout', { method: 'POST', headers: { ...REVIEW_HEADER } });
  } finally {
    setAccessToken(null);
  }
}

/** Authenticated request: one refresh and one retry on 401, then the session is treated as lost. */
async function authed<T>(path: string, init: RequestInit = {}): Promise<T> {
  const call = () =>
    send(path, { ...init, headers: { ...(init.headers as Record<string, string>), ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}) } });
  let response = await call();
  if (response.status === 401) {
    try {
      await refreshSession();
    } catch (cause) {
      setAccessToken(null);
      onSessionLost?.();
      throw cause;
    }
    response = await call();
  }
  return json<T>(response);
}

export function apiGet<T>(path: string): Promise<T> {
  return authed<T>(path);
}

export function apiPut<T>(path: string, body: unknown): Promise<T> {
  return authed<T>(path, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
}

export interface FeatureFlag {
  key: string;
  title: string;
  description: string;
  enabled: boolean;
  version: number;
  updatedAt: string | null;
  updatedBy: string | null;
}

export interface FeatureFlagChange {
  key: string;
  enabled: boolean;
  reason: string;
  actorEmail: string;
  changedAt: string;
}

export const flagsApi = {
  list: () => apiGet<FeatureFlag[]>('/v1/admin/feature-flags'),
  history: () => apiGet<FeatureFlagChange[]>('/v1/admin/feature-flags/changes?limit=50'),
  change: (key: string, enabled: boolean, expectedVersion: number, reason: string) =>
    apiPut<FeatureFlag>(`/v1/admin/feature-flags/${encodeURIComponent(key)}`, { enabled, expectedVersion, reason }),
};
