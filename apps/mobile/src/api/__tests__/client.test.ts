import { createApiClient } from '../client';
import { ApiError, networkError, toApiError } from '../errors';
import { fakeServer } from '@/test/fakeServer';

function setup() {
  const server = fakeServer();
  let access = 'old';
  const lost = jest.fn();
  const refresh = jest.fn(async () => {
    // Like the app's refresh, which goes through a client that maps transport failures to NETWORK.
    const reply = await server.fetch('http://api.test/v1/auth/refresh', { method: 'POST', body: '{}' }).catch(() => {
      throw networkError();
    });
    if (!reply.ok) throw await toApiError(reply);
    access = 'new';
    return access;
  });
  const api = createApiClient({ baseUrl: 'http://api.test', fetchImpl: server.fetch, auth: { getAccessToken: () => access, refresh, onSessionLost: lost } });
  // Protected route: only the fresh token is accepted.
  server.on('GET', '/v1/me', (request) => (request.authorization === 'Bearer new' ? { status: 200, body: { ok: request.path } } : { status: 401, body: { code: 'UNAUTHORIZED' } }));
  return { server, api, refresh, lost };
}

describe('api client', () => {
  // AC-6
  it('refreshes once on 401 and retries the request with the new token', async () => {
    const { server, api, refresh } = setup();
    server.on('POST', '/v1/auth/refresh', { status: 200, body: {} });

    await expect(api.get('/v1/me')).resolves.toEqual({ ok: '/v1/me' });

    expect(refresh).toHaveBeenCalledTimes(1);
    expect(server.calls('GET', '/v1/me').map((call) => call.authorization)).toEqual(['Bearer old', 'Bearer new']);
  });

  // EC-1
  it('shares one refresh between parallel requests and retries each exactly once', async () => {
    const { server, api, refresh } = setup();
    server.on('POST', '/v1/auth/refresh', async () => {
      await new Promise((resolve) => setTimeout(resolve, 20));
      return { status: 200, body: {} };
    });

    const results = await Promise.all([api.get('/v1/me'), api.get('/v1/me'), api.get('/v1/me')]);

    expect(results).toHaveLength(3);
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(server.calls('POST', '/v1/auth/refresh')).toHaveLength(1);
    expect(server.calls('GET', '/v1/me')).toHaveLength(6);
  });

  // EC-2
  it('ends the session when the refresh token is rejected', async () => {
    const { server, api, lost } = setup();
    server.on('POST', '/v1/auth/refresh', { status: 401, body: { code: 'REFRESH_TOKEN_REUSED' } });

    await expect(api.get('/v1/me')).rejects.toMatchObject({ status: 401, code: 'SESSION_EXPIRED' });
    expect(lost).toHaveBeenCalledTimes(1);
  });

  it('keeps the session when the refresh fails for lack of network', async () => {
    const { server, api, lost } = setup();
    server.on('POST', '/v1/auth/refresh', 'network-error');

    await expect(api.get('/v1/me')).rejects.toMatchObject({ status: 0, code: 'NETWORK' });
    expect(lost).not.toHaveBeenCalled();
  });

  it('never refreshes for public routes', async () => {
    const { server, api, refresh } = setup();
    server.on('POST', '/v1/auth/login', { status: 401, body: { code: 'INVALID_CREDENTIALS' } });

    await expect(api.post('/v1/auth/login', {}, { auth: false })).rejects.toMatchObject({ code: 'INVALID_CREDENTIALS' });
    expect(refresh).not.toHaveBeenCalled();
    expect(server.calls('POST', '/v1/auth/login')[0].authorization).toBeNull();
  });
});

// R-2
describe('problem+json mapping', () => {
  it('keeps the stable code, the first error per field and Retry-After seconds', async () => {
    const response = new Response(
      JSON.stringify({ code: 'VALIDATION_FAILED', errors: [{ field: 'email', code: 'EMAIL_INVALID' }, { field: 'email', code: 'REQUIRED' }, { field: 'password', code: 'PASSWORD_TOO_SHORT' }] }),
      { status: 400, headers: { 'Retry-After': '120' } },
    );
    const error = await toApiError(response);
    expect(error).toBeInstanceOf(ApiError);
    expect(error.code).toBe('VALIDATION_FAILED');
    expect(error.fieldErrors).toEqual({ email: 'EMAIL_INVALID', password: 'PASSWORD_TOO_SHORT' });
    expect(error.retryAfterSeconds).toBe(120);
  });

  it('falls back to the HTTP status when the body is not JSON', async () => {
    const error = await toApiError(new Response('<html>bad gateway</html>', { status: 502 }));
    expect(error.code).toBe('HTTP_502');
    expect(error.fieldErrors).toEqual({});
  });
});

describe('P17 client guards', () => {
  // AC-4
  it('sends the Idempotency-Key and reads a 202 body', async () => {
    const server = fakeServer();
    server.on('POST', '/v1/transfers', { status: 202, body: { id: 't-1', status: 'HELD' } });
    const api = createApiClient({ baseUrl: 'http://api.test', fetchImpl: server.fetch, auth: { getAccessToken: () => 'a', refresh: jest.fn(), onSessionLost: jest.fn() } });

    await expect(api.post('/v1/transfers', { pin: '135792' }, { idempotencyKey: 'k-1' })).resolves.toEqual({ id: 't-1', status: 'HELD' });
    expect(server.calls('POST', '/v1/transfers')[0].idempotencyKey).toBe('k-1');
  });

  // AC-11 / EC-6
  it('drops a reply that arrives after the session changed', async () => {
    const server = fakeServer();
    let epoch = 1;
    server.on('GET', '/v1/transfers', () => {
      epoch = 2;
      return { status: 200, body: { items: [{ id: 'other-account' }] } };
    });
    const api = createApiClient({
      baseUrl: 'http://api.test',
      fetchImpl: server.fetch,
      auth: { getEpoch: () => epoch, getAccessToken: () => 'a', refresh: jest.fn(), onSessionLost: jest.fn() },
    });

    await expect(api.get('/v1/transfers')).rejects.toMatchObject({ status: 401, code: 'SESSION_EXPIRED' });
  });

  // AC-11
  it('passes a caller abort through to fetch', async () => {
    const controller = new AbortController();
    const fetchImpl = jest.fn((_url: string, init: RequestInit) => new Promise<Response>((_resolve, reject) => {
      init.signal?.addEventListener('abort', () => reject(new Error('aborted')));
    }));
    const api = createApiClient({ baseUrl: 'http://api.test', fetchImpl: fetchImpl as never, auth: { getAccessToken: () => 'a', refresh: jest.fn(), onSessionLost: jest.fn() } });
    const pending = api.get('/v1/transfers', { signal: controller.signal });
    controller.abort();
    await expect(pending).rejects.toMatchObject({ code: 'NETWORK' });
  });
});
