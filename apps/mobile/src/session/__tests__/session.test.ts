import * as SecureStore from 'expo-secure-store';

import { me, fakeServer, tokens } from '@/test/fakeServer';

import { bootstrap, signOut, startSession } from '../session';
import { useSession } from '../store';
import { registerPush } from '../../push/push';
import { useTransferDraft } from '../../features/transfer/draft';
import { sessionEpoch } from '../epoch';

const secure = (SecureStore as unknown as { __store: Map<string, string> }).__store;

beforeEach(() => {
  secure.clear();
  useSession.setState({ status: 'booting', accessToken: null, me: null, notice: null });
});

describe('bootstrap', () => {
  it('goes to sign-in when no refresh token is stored', async () => {
    fakeServer().install();
    await bootstrap();
    expect(useSession.getState().status).toBe('signedOut');
  });

  it('restores the session and opens the wallet', async () => {
    const server = fakeServer().install();
    secure.set('fd.refreshToken', 'refresh-0');
    server.on('POST', '/v1/auth/refresh', { status: 200, body: tokens(1) }).on('GET', '/v1/me', { status: 200, body: me() });

    await bootstrap();

    expect(useSession.getState()).toMatchObject({ status: 'signedIn', accessToken: 'access-1' });
    expect(secure.get('fd.refreshToken')).toBe('refresh-1');
    expect(server.calls('GET', '/v1/me')[0].authorization).toBe('Bearer access-1');
  });

  // EC-4 (entry): a Google account without a username must pick one first.
  it('sends an account without a username to the username screen', async () => {
    const server = fakeServer().install();
    secure.set('fd.refreshToken', 'refresh-0');
    server.on('POST', '/v1/auth/refresh', { status: 200, body: tokens(1) }).on('GET', '/v1/me', { status: 200, body: me({ username: null, usernameRequired: true }) });

    await bootstrap();

    expect(useSession.getState().status).toBe('needsUsername');
  });

  // EC-3
  it('keeps the stored session and shows the offline screen when the server is unreachable', async () => {
    const server = fakeServer().install();
    secure.set('fd.refreshToken', 'refresh-0');
    server.on('POST', '/v1/auth/refresh', 'network-error');

    await bootstrap();

    expect(useSession.getState().status).toBe('offline');
    expect(secure.get('fd.refreshToken')).toBe('refresh-0');
  });

  // EC-2 at start
  it('clears a rejected session', async () => {
    const server = fakeServer().install();
    secure.set('fd.refreshToken', 'refresh-0');
    server.on('POST', '/v1/auth/refresh', { status: 401, body: { code: 'INVALID_REFRESH_TOKEN' } });

    await bootstrap();

    expect(useSession.getState().status).toBe('signedOut');
    expect(secure.has('fd.refreshToken')).toBe(false);
  });

  // EC-11 at start
  it('refuses a reviewer session restored from storage', async () => {
    const server = fakeServer().install();
    secure.set('fd.refreshToken', 'refresh-0');
    server.on('POST', '/v1/auth/refresh', { status: 200, body: tokens(1, 'REVIEWER') }).on('POST', '/v1/auth/logout', { status: 204 });

    await bootstrap();

    expect(useSession.getState()).toMatchObject({ status: 'signedOut', notice: expect.stringContaining('web review') });
    expect(secure.has('fd.refreshToken')).toBe(false);
  });
});

describe('sign-in and sign-out', () => {
  // EC-11
  it('rejects a reviewer at sign-in and ends that server session', async () => {
    const server = fakeServer().install();
    server.on('POST', '/v1/auth/logout', { status: 204 });

    await expect(startSession(tokens(1, 'REVIEWER') as never)).rejects.toMatchObject({ code: 'REVIEWER_ACCOUNT' });

    expect(server.calls('POST', '/v1/auth/logout')[0].body).toEqual({ refreshToken: 'refresh-1' });
    expect(secure.has('fd.refreshToken')).toBe(false);
    expect(useSession.getState().accessToken).toBeNull();
  });

  // AC-8
  it('forgets the device, ends the server session, then clears everything', async () => {
    const server = fakeServer().install();
    server
      .on('GET', '/v1/me', { status: 200, body: me() })
      .on('POST', '/v1/devices', { status: 204 })
      .on('DELETE', '/v1/devices', { status: 204 })
      .on('POST', '/v1/auth/logout', { status: 204 });
    await startSession(tokens(1) as never);
    await registerPush((token, platform) => server.fetch('http://api.test/v1/devices', { method: 'POST', body: JSON.stringify({ token, platform }) }).then(() => undefined));

    await signOut();

    const order = server.requests.map((request) => `${request.method} ${request.path}`);
    expect(order.slice(-2)).toEqual(['DELETE /v1/devices', 'POST /v1/auth/logout']);
    expect(server.calls('DELETE', '/v1/devices')[0]).toMatchObject({ body: { token: 'fcm-test-token' }, authorization: 'Bearer access-1' });
    expect(server.calls('POST', '/v1/auth/logout')[0].body).toEqual({ refreshToken: 'refresh-1' });
    expect(useSession.getState()).toMatchObject({ status: 'signedOut', accessToken: null, me: null });
    expect(secure.has('fd.refreshToken')).toBe(false);
  });

  // EC-10
  it('still clears the local session when the server cannot be reached', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/me', { status: 200, body: me() });
    await startSession(tokens(1) as never);
    server.on('POST', '/v1/auth/logout', 'network-error').on('DELETE', '/v1/devices', 'network-error');

    await signOut();

    expect(useSession.getState().status).toBe('signedOut');
    expect(secure.has('fd.refreshToken')).toBe(false);
  });
});

describe('P17 session gates', () => {
  // AC-1
  it('sends an account without a PIN to the PIN screen, after the username gate', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/me', { status: 200, body: me({ pinSet: false }) });
    await startSession(tokens(1) as never);
    expect(useSession.getState().status).toBe('needsPin');

    server.on('GET', '/v1/me', { status: 200, body: me({ pinSet: false, username: null, usernameRequired: true }) });
    await startSession(tokens(2) as never);
    expect(useSession.getState().status).toBe('needsUsername');
  });

  // AC-11
  it('never leaves the app on the splash when the profile cannot load', async () => {
    fakeServer().install().on('GET', '/v1/me', 'network-error');
    await expect(startSession(tokens(1) as never)).rejects.toMatchObject({ code: 'NETWORK' });
    expect(useSession.getState()).toMatchObject({ status: 'signedOut', accessToken: null, me: null });
    expect(secure.has('fd.refreshToken')).toBe(false);
  });

  // AC-11
  it('clears the transfer draft and moves to a new epoch on sign-out', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/me', { status: 200, body: me() }).on('POST', '/v1/auth/logout', { status: 204 }).on('DELETE', '/v1/devices', { status: 204 });
    await startSession(tokens(1) as never);
    useTransferDraft.getState().set({ owner: 'u-1', amount: '200000', note: 'tiền nhà' });
    const epoch = sessionEpoch();

    await signOut();

    expect(sessionEpoch()).toBeGreaterThan(epoch);
    expect(useTransferDraft.getState()).toMatchObject({ owner: null, amount: '', intent: null });
  });
});
