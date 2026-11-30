/**
 * In-process stand-in for the platform HTTP API (an external boundary for the app): routes
 * "METHOD /path" to handlers and records every request. Installed as global fetch.
 */
export interface Recorded {
  method: string;
  path: string;
  body: unknown;
  authorization: string | null;
  idempotencyKey: string | null;
}

type Reply = { status: number; body?: unknown; headers?: Record<string, string> } | 'network-error';
type Handler = (request: Recorded) => Reply | Promise<Reply>;

export function fakeServer(base = 'http://api.test') {
  const routes = new Map<string, Handler>();
  const requests: Recorded[] = [];

  const fetchImpl = jest.fn(async (url: string, init: RequestInit = {}) => {
    const method = (init.method ?? 'GET').toUpperCase();
    const path = url.startsWith(base) ? url.slice(base.length) : url;
    const headers = (init.headers ?? {}) as Record<string, string>;
    const recorded: Recorded = {
      method,
      path,
      body: typeof init.body === 'string' ? JSON.parse(init.body) : undefined,
      authorization: headers.Authorization ?? null,
      idempotencyKey: headers['Idempotency-Key'] ?? null,
    };
    requests.push(recorded);
    const key = `${method} ${path.split('?')[0]}`;
    const handler = routes.get(key);
    const reply: Reply = handler ? await handler(recorded) : { status: 404, body: { code: 'NOT_FOUND' } };
    if (reply === 'network-error') throw new TypeError('Network request failed');
    const empty = reply.body === undefined || reply.status === 204;
    const text = empty ? null : JSON.stringify(reply.body);
    return new Response(text, { status: reply.status, headers: { 'Content-Type': 'application/json', ...(reply.headers ?? {}) } });
  });

  return {
    fetch: fetchImpl as unknown as typeof fetch,
    requests,
    on(method: string, path: string, handler: Handler | Reply) {
      routes.set(`${method} ${path}`, typeof handler === 'function' ? handler : () => handler);
      return this;
    },
    calls(method: string, path: string) {
      return requests.filter((request) => request.method === method && request.path.split('?')[0] === path);
    },
    install() {
      globalThis.fetch = fetchImpl as unknown as typeof fetch;
      return this;
    },
  };
}

export const me = (overrides: Partial<Record<string, unknown>> = {}) => ({
  id: 'u-1',
  email: 'minh@example.com',
  emailVerified: true,
  username: 'minh',
  usernameRequired: false,
  pinSet: true,
  usernameChangeAvailableAt: null,
  avatarUrl: null,
  accountNumber: '1234567890',
  qrPayload: 'frauddetection://pay?account=1234567890',
  balanceMinor: 50_000_000,
  hasPassword: true,
  googleLinked: false,
  ...overrides,
});

export const tokens = (n: number, role: 'USER' | 'REVIEWER' = 'USER') => ({
  tokenType: 'Bearer',
  accessToken: `access-${n}`,
  accessTokenExpiresIn: 900,
  refreshToken: `refresh-${n}`,
  refreshTokenExpiresAt: '2026-12-24T00:00:00Z',
  user: { id: 'u-1', email: 'minh@example.com', emailVerified: true, username: 'minh', accountNumber: '1234567890', role },
});
