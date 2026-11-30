import { ApiError, networkError, toApiError } from './errors';

export interface AuthHooks {
  /** Current in-memory access token, or null when signed out. */
  getEpoch?(): number;
  getAccessToken(): string | null;
  /** Exchanges the stored refresh token for a new pair and returns the new access token. */
  refresh(): Promise<string>;
  /** The refresh token was rejected: the session is over. */
  onSessionLost(): void;
}

export interface ClientOptions {
  baseUrl: string;
  auth: AuthHooks;
  fetchImpl?: typeof fetch;
  timeoutMs?: number;
  /** Sees every error the server answered with (for example to reload feature flags on FEATURE_DISABLED). */
  onApiError?: (error: ApiError) => void;
}

export interface RequestOptions {
  body?: unknown;
  signal?: AbortSignal;
  idempotencyKey?: string;
  /** false for public routes (login, register, refresh...). Default true. */
  auth?: boolean;
  /** 'blob' for binary responses such as avatars. Default JSON. */
  responseType?: 'json' | 'blob';
}

export type ApiClient = ReturnType<typeof createApiClient>;

/**
 * Fetch wrapper: JSON in and out, problem+json → ApiError, and on 401 one shared refresh for every
 * waiting request, each of which is then retried exactly once.
 */
export function createApiClient({ baseUrl, auth, fetchImpl, timeoutMs = 15000, onApiError }: ClientOptions) {
  let refreshing: Promise<string> | null = null;

  const refreshOnce = () => {
    if (!refreshing) {
      refreshing = auth.refresh().finally(() => {
        refreshing = null;
      });
    }
    return refreshing;
  };

  async function send(method: string, path: string, options: RequestOptions, token: string | null): Promise<Response> {
    const headers: Record<string, string> = { Accept: options.responseType === 'blob' ? 'image/*' : 'application/json' };
    if (options.body !== undefined) headers['Content-Type'] = 'application/json';
    if (options.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey;
    if (token) headers.Authorization = `Bearer ${token}`;
    const controller = new AbortController();
    const abort=()=>controller.abort();
    options.signal?.addEventListener('abort',abort,{once:true});
    if(options.signal?.aborted) controller.abort();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      // Resolved per call, so a fetch installed later (tests, polyfills) is used.
      return await (fetchImpl ?? globalThis.fetch)(`${baseUrl}${path}`, {
        method,
        headers,
        body: options.body === undefined ? undefined : JSON.stringify(options.body),
        signal: controller.signal,
      });
    } catch {
      throw networkError();
    } finally {
      clearTimeout(timer);
      options.signal?.removeEventListener('abort',abort);
    }
  }

  async function request<T>(method: string, path: string, options: RequestOptions = {}): Promise<T> {
    const authed = options.auth !== false;
    const epoch=auth.getEpoch?.();
    const check=()=>{if(authed && epoch!==auth.getEpoch?.()) throw new ApiError(401,'SESSION_EXPIRED');};
    const token = authed ? auth.getAccessToken() : null;
    let response = await send(method, path, options, token);
    check();
    if (response.status === 401 && authed) {
      let fresh: string;
      try {
        // Someone else may already have refreshed while this request was in flight.
        check();
        const current = auth.getAccessToken();
        fresh = current && current !== token ? current : await refreshOnce();
      } catch (cause) {
        check();
        if (cause instanceof ApiError && !cause.isNetwork) {
          auth.onSessionLost();
          throw new ApiError(401, 'SESSION_EXPIRED');
        }
        throw cause;
      }
      check();
      response = await send(method, path, options, fresh);
    }
    check();
    if (!response.ok) {
      const error = await toApiError(response);
      check();
      onApiError?.(error);
      throw error;
    }
    if (response.status === 204) return undefined as T;
    if (options.responseType === 'blob') { const blob=await response.blob();check();return blob as T; }
    const text = await response.text();
    check();
    return (text ? JSON.parse(text) : undefined) as T;
  }

  return {
    get: <T>(path: string, options?: RequestOptions) => request<T>('GET', path, options),
    post: <T>(path: string, body?: unknown, options?: RequestOptions) => request<T>('POST', path, { ...options, body }),
    patch: <T>(path: string, body?: unknown, options?: RequestOptions) => request<T>('PATCH', path, { ...options, body }),
    put: <T>(path: string, body?: unknown, options?: RequestOptions) => request<T>('PUT', path, { ...options, body }),
    delete: <T>(path: string, body?: unknown, options?: RequestOptions) => request<T>('DELETE', path, { ...options, body }),
  };
}
