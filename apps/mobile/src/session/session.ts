import { clearFlow } from '@/features/transfer/flow';
import { useTransferDraft } from '@/features/transfer/draft';
import { sessionEpoch, advanceSession } from './epoch';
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
let tokenQueue: Promise<unknown> = Promise.resolve();
function writeTokens(action:()=>Promise<void>):Promise<void> {
  const next=tokenQueue.then(action,action);tokenQueue=next.catch(()=>undefined);return next;
}


export const api = createApiClient({
  baseUrl: config.apiUrl,
  auth: {
    getEpoch: sessionEpoch,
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

async function accept(tokens: TokenResponse, epoch = sessionEpoch()): Promise<void> {
  if(epoch!==sessionEpoch()) throw new ApiError(401,"SESSION_EXPIRED");
  if (tokens.user.role !== 'USER') {
    // The app is for wallet users; reviewers work in the web console.
    await fd.logout(tokens.refreshToken).catch(() => undefined);
    throw new ApiError(403, 'REVIEWER_ACCOUNT');
  }
  await writeTokens(async()=>{if(epoch===sessionEpoch()) await refreshTokenStore.set(tokens.refreshToken);});
  if(epoch!==sessionEpoch()) throw new ApiError(401,"SESSION_EXPIRED");
  store().set({ accessToken: tokens.accessToken });
}

/** Rotates the refresh token. Throws ApiError 401 when there is none or it was rejected. */
export async function refreshTokens(): Promise<string> {
  const epoch=sessionEpoch();
  const refreshToken = await refreshTokenStore.get();
  if(epoch!==sessionEpoch()) throw new ApiError(401,"SESSION_EXPIRED");
  if (!refreshToken) throw new ApiError(401, 'INVALID_REFRESH_TOKEN');
  const tokens = await fd.refresh(refreshToken);
  await accept(tokens,epoch);
  return tokens.accessToken;
}

/** Loads the profile and moves to the matching screen group. */
export async function loadMe(): Promise<Me> {
  const epoch=sessionEpoch();
  const me = await fd.me();
  if(epoch!==sessionEpoch()) throw new ApiError(401,"SESSION_EXPIRED");
  queryClient.setQueryData(['me'], me);
  store().set({ me, status: me.usernameRequired ? 'needsUsername' : !me.pinSet ? 'needsPin' : 'signedIn' });
  return me;
}

/** After register / login / Google: keep the tokens, then load the profile. */
export async function startSession(tokens: TokenResponse): Promise<void> {
  advanceSession();useTransferDraft.getState().clear();clearFlow();
  const epoch=sessionEpoch();
  store().set({status:'booting',me:null,accessToken:null});
  await queryClient.cancelQueries();queryClient.clear();
  try {
    await accept(tokens,epoch);
    await loadMe();
  } catch (cause) {
    // Never leave the app on the splash ('booting'): a refused account (reviewer) or a failed
    // profile load returns to the sign-in screen with no half-stored session.
    if (epoch===sessionEpoch()) {
      store().set({ status: 'signedOut', accessToken: null, me: null });
      await writeTokens(()=>refreshTokenStore.clear()).catch(()=>undefined);
    }
    throw cause;
  }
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
  const unregister = unregisterPush((token) => fd.unregisterDevice(token)).catch(() => undefined);
  const logout = refreshToken ? fd.logout(refreshToken).catch(() => undefined) : Promise.resolve();
  await clearLocal(null);
  await Promise.all([unregister,logout]);
}

export async function clearLocal(notice: string | null): Promise<void> {
  advanceSession();useTransferDraft.getState().clear();clearFlow();
  store().set({ status: 'signedOut', accessToken: null, me: null, notice });
  await queryClient.cancelQueries();
  queryClient.clear();
  await writeTokens(()=>refreshTokenStore.clear()).catch(()=>undefined);
}
