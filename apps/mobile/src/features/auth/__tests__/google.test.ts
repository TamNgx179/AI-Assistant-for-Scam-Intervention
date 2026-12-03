import { waitFor } from '@testing-library/react-native';
import { Platform } from 'react-native';
import { GoogleOneTapSignIn } from 'react-native-nitro-google-signin';

import { config } from '@/config';
import type { TokenResponse } from '@/api/types';
import { fd } from '@/session/session';
import { tokens } from '@/test/fakeServer';

import { signInWithGoogle } from '../google';

const provider = GoogleOneTapSignIn as jest.Mocked<typeof GoogleOneTapSignIn>;
const os = Platform.OS;
const iosClientId = config.googleIosClientId;
const tokenResponse: TokenResponse = { ...tokens(1), tokenType: 'Bearer' };

beforeEach(() => {
  jest.restoreAllMocks();
  jest.clearAllMocks();
  Platform.OS = 'ios';
  config.googleIosClientId = 'ios.apps.googleusercontent.com';
  provider.checkPlayServices.mockResolvedValue(undefined);
  provider.presentExplicitSignIn.mockResolvedValue({ type: 'success', data: { idToken: 'google-test-id-token' } } as never);
  provider.signOut.mockResolvedValue(undefined);
  jest.spyOn(fd, 'googleStart').mockResolvedValue({ challengeId: 'challenge-1', nonce: 'nonce-1', expiresAt: '2026-12-01T10:00:00Z' });
  jest.spyOn(fd, 'google').mockResolvedValue(tokenResponse);
});

afterEach(() => {
  Platform.OS = os;
  config.googleIosClientId = iosClientId;
  jest.restoreAllMocks();
});

describe('Google Sign-In native integration', () => {
  // AC-5: platform challenge and both OAuth IDs must reach the iOS provider.
  it('uses the backend nonce and iOS/Web client IDs, without requiring Play Services on iOS', async () => {
    await expect(signInWithGoogle()).resolves.toEqual(tokens(1));
    expect(provider.configure).toHaveBeenCalledWith(expect.objectContaining({
      webClientId: 'web.apps.googleusercontent.com',
      iosClientId: 'ios.apps.googleusercontent.com',
      nonce: 'nonce-1',
    }));
    expect(provider.checkPlayServices).not.toHaveBeenCalled();
    expect(fd.google).toHaveBeenCalledWith({ challengeId: 'challenge-1', idToken: 'google-test-id-token' });
    expect(provider.signOut).toHaveBeenCalledTimes(1);
  });

  it('continues to check Play Services on Android', async () => {
    Platform.OS = 'android';
    await signInWithGoogle();
    expect(provider.checkPlayServices).toHaveBeenCalledTimes(1);
  });

  it('keeps a second attempt out while provider cleanup is pending', async () => {
    let finish: () => void = () => undefined;
    provider.signOut.mockImplementationOnce(() => new Promise<void>(resolve => { finish = resolve; }));
    const first = signInWithGoogle();
    await waitFor(() => expect(provider.signOut).toHaveBeenCalledTimes(1));

    await expect(signInWithGoogle()).rejects.toMatchObject({ code: 'GOOGLE_IN_PROGRESS' });
    expect(fd.googleStart).toHaveBeenCalledTimes(1);
    finish();
    await first;
    await expect(signInWithGoogle()).resolves.toEqual(tokens(1));
  });

  it('keeps the platform login result when Google cleanup fails and unlocks the next attempt', async () => {
    provider.signOut.mockRejectedValueOnce(new Error('Provider cleanup failed'));
    await expect(signInWithGoogle()).resolves.toEqual(tokens(1));
    await expect(signInWithGoogle()).resolves.toEqual(tokens(1));
  });
});
