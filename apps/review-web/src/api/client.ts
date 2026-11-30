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
let sessionIdentity: string | null = null;
let authEpoch = 0;
let refreshing: { epoch: number; promise: Promise<WebSession> } | null = null;
let onSessionLost: (() => void) | null = null;

export function setAccessToken(token: string | null) {
  if (token === null) { authEpoch += 1; refreshing = null; sessionIdentity = null; }
  accessToken = token;
}

function requireEpoch(epoch: number) {
  if (epoch !== authEpoch) throw new DOMException('Session changed', 'AbortError');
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
  } catch (error) {
    if (init.signal?.aborted) throw init.signal.reason ?? error;
    if (error instanceof DOMException && error.name === 'AbortError') throw error;
    throw new ApiError(0, 'NETWORK');
  }
}

async function json<T>(response: Response): Promise<T> {
  if (!response.ok) throw await toError(response);
  return (response.status === 204 ? undefined : await response.json()) as T;
}

/** Shared refresh: concurrent callers wait for the same request. */
export function refreshSession(): Promise<WebSession> {
  const epoch = authEpoch;
  if (!refreshing || refreshing.epoch !== epoch) {
    const promise: Promise<WebSession> = (async () => {
      const response = await send('/v1/auth/web/refresh', { method: 'POST', headers: { ...REVIEW_HEADER }, signal: AbortSignal.timeout(10_000) });
      const session = await json<WebSession>(response);
      requireEpoch(epoch);
      const identity = session.user.id + ':' + session.user.role;
      if (sessionIdentity && sessionIdentity !== identity) {
        setAccessToken(null);
        onSessionLost?.();
        throw new DOMException('Session changed', 'AbortError');
      }
      sessionIdentity = identity;
      setAccessToken(session.accessToken);
      return session;
    })().finally(() => {
      if (refreshing?.promise === promise) refreshing = null;
    });
    refreshing = { epoch, promise };
  }
  return refreshing.promise;
}

export async function webLogin(email: string, password: string): Promise<WebSession> {
  const epoch = ++authEpoch;
  const response = await send('/v1/auth/web/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...REVIEW_HEADER },
    body: JSON.stringify({ email, password }),
  });
  const session = await json<WebSession>(response);
  requireEpoch(epoch);
  sessionIdentity = session.user.id + ':' + session.user.role;
  setAccessToken(session.accessToken);
  return session;
}

export async function webLogout(): Promise<void> {
  setAccessToken(null);
  const epoch = authEpoch;
  try {
    await send('/v1/auth/web/logout', { method: 'POST', headers: { ...REVIEW_HEADER } });
  } finally {
    if (epoch === authEpoch) setAccessToken(null);
  }
}

/** Authenticated request: one refresh and one retry on 401, then the session is treated as lost. */
async function authed<T>(path: string, init: RequestInit = {}): Promise<T> {
  const epoch = authEpoch;
  const call = () =>
    send(path, { ...init, headers: { ...(init.headers as Record<string, string>), ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}) } });
  let response = await call();
  requireEpoch(epoch);
  if (response.status === 401) {
    try {
      init.signal?.throwIfAborted();
      const refresh = refreshSession();
      if (init.signal) {
        const signal = init.signal;
        await new Promise<void>((resolve, reject) => {
          const abort = () => reject(signal.reason);
          signal.addEventListener('abort', abort, { once: true });
          refresh.then(() => { signal.removeEventListener('abort', abort); resolve(); },
            error => { signal.removeEventListener('abort', abort); reject(error); });
        });
      } else await refresh;
    } catch (cause) {
      if (!init.signal?.aborted && epoch === authEpoch) { setAccessToken(null); onSessionLost?.(); }
      throw cause;
    }
    requireEpoch(epoch);
    init.signal?.throwIfAborted();
    response = await call();
    requireEpoch(epoch);
    if (response.status === 401) {
      setAccessToken(null);
      onSessionLost?.();
      throw await toError(response);
    }
  }
  const result = await json<T>(response);
  requireEpoch(epoch);
  return result;
}

export function apiGet<T>(path: string, signal?: AbortSignal): Promise<T> {
  return authed<T>(path, { signal });
}

export function apiPut<T>(path: string, body: unknown): Promise<T> {
  return authed<T>(path, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
}

export function apiPost<T>(path: string, body: unknown): Promise<T> {
  return authed<T>(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body), signal: AbortSignal.timeout(10_000) });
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
