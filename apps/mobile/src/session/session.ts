import { createApiClient } from '@/api/client';
import { endpoints } from '@/api/endpoints';
import { ApiError } from '@/api/errors';
import { messageFor } from '@/api/messages';
import type { Me, TokenResponse } from '@/api/types';
import { config } from '@/config';
import { reportFeatureDisabled } from '@/features/flags/events';
import { unregisterPush } from '@/push/push';

import { queryClient } from './queryClient';
import { useSession } from './store';
import { refreshTokenStore } from './tokens';

const store = () => useSession.getState();

export const api = createApiClient({
  baseUrl: config.apiUrl,
  auth: {
    getAccessToken: () => store().accessToken,
    refresh: () => refreshTokens(),
    onSessionLost: () => void clearLocal('Phiên đăng nhập đã hết. Vui lòng đăng nhập lại.'),
  },
  onApiError: (error) => {
    if (error.code === 'FEATURE_DISABLED') reportFeatureDisabled();
  },
});

/** Typed platform routes bound to the app's client. */
export const fd = endpoints(api);

async function accept(tokens: TokenResponse): Promise<void> {
  if (tokens.user.role !== 'USER') {
    // The app is for wallet users; reviewers work in the web console.
    await fd.logout(tokens.refreshToken).catch(() => undefined);
    throw new ApiError(403, 'REVIEWER_ACCOUNT');
  }
  await refreshTokenStore.set(tokens.refreshToken);
  store().set({ accessToken: tokens.accessToken });
}

/** Rotates the refresh token. Throws ApiError 401 when there is none or it was rejected. */
export async function refreshTokens(): Promise<string> {
  const refreshToken = await refreshTokenStore.get();
  if (!refreshToken) throw new ApiError(401, 'INVALID_REFRESH_TOKEN');
  const tokens = await fd.refresh(refreshToken);
  await accept(tokens);
  return tokens.accessToken;
}

/** Loads the profile and moves to the matching screen group. */
export async function loadMe(): Promise<Me> {
  const me = await fd.me();
  queryClient.setQueryData(['me'], me);
  store().set({ me, status: me.usernameRequired ? 'needsUsername' : 'signedIn' });
  return me;
}

/** After register / login / Google: keep the tokens, then load the profile. */
export async function startSession(tokens: TokenResponse): Promise<void> {
  await accept(tokens);
  await loadMe();
}

/** App start: restore from the stored refresh token, if any. */
export async function bootstrap(): Promise<void> {
  store().set({ status: 'booting' });
  const refreshToken = await refreshTokenStore.get().catch(() => null);
  if (!refreshToken) {
    store().set({ status: 'signedOut' });
    return;
  }
  try {
    await refreshTokens();
    await loadMe();
  } catch (cause) {
    if (cause instanceof ApiError && (cause.isNetwork || cause.status >= 500)) {
      // Keep the session: the server is unreachable, not refusing us.
      store().set({ status: 'offline' });
      return;
    }
    await clearLocal(cause instanceof ApiError && cause.code === 'REVIEWER_ACCOUNT' ? messageFor(cause) : null);
  }
}

/** Sign out: forget this device for push, end the server session, then wipe local state whatever happens. */
export async function signOut(): Promise<void> {
  const refreshToken = await refreshTokenStore.get().catch(() => null);
  await unregisterPush((token) => fd.unregisterDevice(token)).catch(() => undefined);
  if (refreshToken) await fd.logout(refreshToken).catch(() => undefined);
  await clearLocal(null);
}

export async function clearLocal(notice: string | null): Promise<void> {
  await refreshTokenStore.clear().catch(() => undefined);
  queryClient.clear();
  store().set({ status: 'signedOut', accessToken: null, me: null, notice });
}
