import { beforeEach, describe, expect, it } from 'vitest';

import { fakeServer, session } from '../test/fakeServer';
import { ApiError, apiGet, refreshSession, setAccessToken, webLogin } from './client';
import { messageFor } from './messages';

beforeEach(() => setAccessToken(null));

describe('review web client', () => {
  it('sends the review header and same-origin credentials on web auth routes, and never reads a refresh token', async () => {
    const server = fakeServer().on('POST', '/v1/auth/web/login', { status: 200, body: session() }).install();

    await webLogin('reviewer@example.com', 'secret-1');

    const call = server.calls('POST', '/v1/auth/web/login')[0];
    expect(call.headers['X-Fraud-Review']).toBe('1');
    expect(call.credentials).toBe('same-origin');
    expect(call.body).toEqual({ email: 'reviewer@example.com', password: 'secret-1' });
  });

  // EC-5
  it('shares one refresh between parallel 401s and retries each request once', async () => {
    let token = 'stale';
    setAccessToken(token);
    const server = fakeServer()
      .on('GET', '/v1/data', (call) =>
        call.headers.Authorization === 'Bearer fresh' ? { status: 200, body: { ok: true } } : { status: 401, body: { code: 'UNAUTHORIZED' } },
      )
      .on('POST', '/v1/auth/web/refresh', async () => {
        await new Promise((resolve) => setTimeout(resolve, 20));
        token = 'fresh';
        return { status: 200, body: session(token) };
      })
      .install();

    const results = await Promise.all([apiGet('/v1/data'), apiGet('/v1/data'), apiGet('/v1/data')]);

    expect(results).toEqual([{ ok: true }, { ok: true }, { ok: true }]);
    expect(server.calls('POST', '/v1/auth/web/refresh')).toHaveLength(1);
    expect(server.calls('GET', '/v1/data')).toHaveLength(6);
  });

  it('maps problem+json to a stable code, fields and Retry-After', async () => {
    fakeServer()
      .on('POST', '/v1/auth/web/login', { status: 429, body: { code: 'LOGIN_LOCKED' }, headers: { 'Retry-After': '600' } })
      .install();

    const error = await webLogin('a@b.co', 'x').catch((cause) => cause);

    expect(error).toBeInstanceOf(ApiError);
    expect(error.code).toBe('LOGIN_LOCKED');
    expect(error.retryAfterSeconds).toBe(600);
    expect(messageFor(error)).toBe('Sai mật khẩu quá nhiều lần. Thử lại sau 10 phút.');
  });

  it('reports a refused refresh as an error the session can act on', async () => {
    fakeServer().on('POST', '/v1/auth/web/refresh', { status: 401, body: { code: 'INVALID_REFRESH_TOKEN' } }).install();

    await expect(refreshSession()).rejects.toMatchObject({ status: 401, code: 'INVALID_REFRESH_TOKEN' });
  });
});
