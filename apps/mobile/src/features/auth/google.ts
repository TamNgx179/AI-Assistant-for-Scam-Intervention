import { ApiError } from '@/api/errors';
import type { TokenResponse } from '@/api/types';
import { Platform } from 'react-native';
import { config } from '@/config';
import { fd } from '@/session/session';

/** Thrown when the user closes the Google account picker: not an error to show. */
export class GoogleCancelled extends Error {}

let running = false;

/**
 * Google sign-in with the platform's one-time nonce (docs/mobile-setup.md §2.1):
 * /google/start → native picker with that nonce → /google with the ID token.
 * The provider session is signed out afterwards: this app keeps its own session.
 */
export async function signInWithGoogle(): Promise<TokenResponse> {
  if (running) throw new ApiError(409, 'GOOGLE_IN_PROGRESS');
  if (!config.googleWebClientId.endsWith('.apps.googleusercontent.com')) throw new ApiError(503, 'GOOGLE_NOT_CONFIGURED');
  // Loaded on first use, so a build without the native module fails here and not at app start.
  let GoogleOneTapSignIn: typeof import('react-native-nitro-google-signin').GoogleOneTapSignIn;
  try {
    GoogleOneTapSignIn = (require('react-native-nitro-google-signin') as typeof import('react-native-nitro-google-signin')).GoogleOneTapSignIn;
  } catch {
    throw new ApiError(503, 'GOOGLE_UNAVAILABLE');
  }
  running = true;
  try {
    const challenge = await fd.googleStart();
    GoogleOneTapSignIn.configure({
      webClientId: config.googleWebClientId,
      iosClientId: config.googleIosClientId || undefined,
      nonce: challenge.nonce,
      offlineAccess: false,
      autoSelectOnSignIn: false,
    });
    if (Platform.OS === 'android') await GoogleOneTapSignIn.checkPlayServices();
    const result = await GoogleOneTapSignIn.presentExplicitSignIn();
    if (result.type === 'cancelled') throw new GoogleCancelled();
    // P23c: a client-side failure has its own code, so it is never confused with the platform
    // refusing the token (GOOGLE_TOKEN_INVALID, which now only comes from /v1/auth/google).
    if (result.type !== 'success' || !result.data?.idToken) throw new ApiError(401, 'GOOGLE_NO_ID_TOKEN');
    return await fd.google({ challengeId: challenge.challengeId, idToken: result.data.idToken });
  } catch (cause) {
    if (cause instanceof GoogleCancelled || cause instanceof ApiError) throw cause;
    const code = (cause as { code?: string })?.code ?? '';
    if (code === 'SIGN_IN_CANCELLED') throw new GoogleCancelled();
    if (code === 'PLAY_SERVICES_NOT_AVAILABLE') throw new ApiError(503, 'GOOGLE_PLAY_SERVICES_UNAVAILABLE');
    // Google status 10: package name or signing-key SHA-1 not registered for this app (docs/mobile-setup.md 2.3).
    if (code === '10' || code === 'DEVELOPER_ERROR') throw new ApiError(503, 'GOOGLE_DEVELOPER_ERROR');
    // Never show or log the provider's raw message.
    throw new ApiError(503, 'GOOGLE_UNAVAILABLE');
  } finally {
    try {
      await GoogleOneTapSignIn.signOut();
    } catch {
      // A provider cleanup failure must not replace the platform's login result.
    } finally {
      running = false;
    }
  }
}
