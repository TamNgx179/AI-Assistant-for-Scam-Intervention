import { vi } from 'vitest';

type Reply = { status: number; body?: unknown; headers?: Record<string, string> };
type Handler = Reply | ((call: Call) => Reply | Promise<Reply>);

export interface Call {
  method: string;
  path: string;
  headers: Record<string, string>;
  body: unknown;
  credentials?: RequestCredentials;
  signal?: AbortSignal | null;
}

/** Stand-in for the platform at the network boundary: records calls, answers per method + path. */
export function fakeServer() {
  const routes = new Map<string, Handler>();
  const calls: Call[] = [];
  const server = {
    on(method: string, path: string, handler: Handler) {
      routes.set(`${method} ${path}`, handler);
      return server;
    },
    calls(method: string, path: string) {
      return calls.filter((call) => call.method === method && call.path === path);
    },
    install() {
      vi.stubGlobal(
        'fetch',
        vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}) => {
          const path = String(input);
          const method = (init.method ?? 'GET').toUpperCase();
          const headers = Object.fromEntries(Object.entries((init.headers as Record<string, string>) ?? {}));
          const call: Call = { method, path, headers, body: init.body ? JSON.parse(String(init.body)) : undefined, credentials: init.credentials, signal: init.signal };
          calls.push(call);
          const handler = routes.get(`${method} ${path}`);
          if (!handler) return new Response(JSON.stringify({ code: 'NOT_FOUND' }), { status: 404 });
          const reply = typeof handler === 'function' ? await handler(call) : handler;
          const body = reply.body === undefined ? null : JSON.stringify(reply.body);
          return new Response(reply.status === 204 ? null : body, {
            status: reply.status,
            headers: { 'Content-Type': 'application/json', ...(reply.headers ?? {}) },
          });
        }),
      );
      return server;
    },
  };
  return server;
}

export const reviewer = { id: 'r-1', email: 'reviewer@example.com', role: 'REVIEWER' as const };

export const admin = { id: 'a-1', email: 'admin@example.com', role: 'ADMIN' as const };

export function session(token = 'access-1', user: { id: string; email: string; role: 'REVIEWER' | 'ADMIN' } = reviewer) {
  return { tokenType: 'Bearer', accessToken: token, accessTokenExpiresIn: 900, user };
}
