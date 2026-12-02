import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { AppState, Linking } from 'react-native';

import {
  CHECK_INTERVAL_MS,
  decide,
  fetchLatest,
  parseRelease,
  shouldCheck,
  type LatestRelease,
} from '../checkForUpdate';

const mockPathname = jest.fn(() => '/');
jest.mock('expo-router', () => ({ usePathname: () => mockPathname() }));

const mockSupported = jest.fn(() => true);
const mockInstalled = jest.fn<number | null, []>(() => 5);
jest.mock('../installedVersion', () => ({
  updatesSupported: () => mockSupported(),
  installedVersionCode: () => mockInstalled(),
}));

// eslint-disable-next-line import/first
import { AppUpdate, isBusyRoute } from '../AppUpdate';
// eslint-disable-next-line import/first
import { resetUpdateState } from '../useAppUpdate';

const API = 'http://api.test';
const SHA = 'a'.repeat(64);

function release(overrides: Partial<LatestRelease> = {}): LatestRelease {
  return {
    versionCode: 6,
    versionName: '1.0.1',
    apkUrl: `${API}/app/secure-shark-1.0.1-6.apk`,
    sha256: SHA,
    minSupportedVersionCode: 0,
    notes: 'Sửa lỗi hiển thị số dư.',
    publishedAt: '2026-12-02T03:00:00Z',
    ...overrides,
  };
}

function respond(body: unknown, status = 200) {
  return jest.fn(async () => ({ ok: status >= 200 && status < 300, status, json: async () => body }) as unknown as Response);
}

describe('parseRelease', () => {
  it('accepts a well-formed latest.json on the API host', () => {
    expect(parseRelease(release(), API)).toEqual(release());
  });

  it.each([
    ['not an object', 'oops'],
    ['versionCode 0', release({ versionCode: 0 })],
    ['versionCode not an integer', { ...release(), versionCode: 6.5 }],
    ['negative minSupportedVersionCode', release({ minSupportedVersionCode: -1 })],
    ['sha256 not hex', release({ sha256: 'xyz' })],
    ['apk on another host', release({ apkUrl: 'https://evil.example/app/secure-shark.apk' })],
    ['apk outside /app/', release({ apkUrl: `${API}/v1/secure-shark.apk` })],
    ['empty versionName', release({ versionName: '' })],
  ])('rejects %s', (_name, raw) => {
    expect(parseRelease(raw, API)).toBeNull();
  });
});

describe('decide', () => {
  it('requires an update below minSupportedVersionCode', () => {
    expect(decide(5, release({ minSupportedVersionCode: 6 })).kind).toBe('required');
  });
  it('offers an update when the installed build is older', () => {
    expect(decide(5, release()).kind).toBe('optional');
  });
  it('does nothing for the same or a newer build, or without a release', () => {
    expect(decide(6, release()).kind).toBe('none');
    expect(decide(7, release()).kind).toBe('none');
    expect(decide(5, null).kind).toBe('none');
  });
});

describe('shouldCheck', () => {
  it('checks the first time, after 6 hours, and always while an update is required', () => {
    expect(shouldCheck(1_000, null, false)).toBe(true);
    expect(shouldCheck(1_000 + CHECK_INTERVAL_MS - 1, 1_000, false)).toBe(false);
    expect(shouldCheck(1_000 + CHECK_INTERVAL_MS, 1_000, false)).toBe(true);
    expect(shouldCheck(1_001, 1_000, true)).toBe(true);
  });
});

describe('fetchLatest', () => {
  it('reads <API>/app/latest.json', async () => {
    const fetchImpl = respond(release());
    await expect(fetchLatest(API, fetchImpl)).resolves.toEqual(release());
    expect(fetchImpl).toHaveBeenCalledWith(`${API}/app/latest.json`, expect.objectContaining({ signal: expect.anything() }));
  });

  it('gives null for a 404, a network error, bad JSON or a timeout', async () => {
    await expect(fetchLatest(API, respond({}, 404))).resolves.toBeNull();
    await expect(fetchLatest(API, jest.fn(async () => { throw new TypeError('Network request failed'); }))).resolves.toBeNull();
    const badJson = jest.fn(async () => ({ ok: true, json: async () => { throw new SyntaxError('bad'); } }) as unknown as Response);
    await expect(fetchLatest(API, badJson)).resolves.toBeNull();
    const hanging = jest.fn((_url: string, init?: RequestInit) => new Promise<Response>((_resolve, reject) => {
      init?.signal?.addEventListener('abort', () => reject(new Error('aborted')));
    }));
    await expect(fetchLatest(API, hanging as unknown as typeof fetch, 20)).resolves.toBeNull();
  });
});

describe('AppUpdate', () => {
  const originalFetch = globalThis.fetch;

  beforeEach(() => {
    resetUpdateState();
    mockSupported.mockReturnValue(true);
    mockInstalled.mockReturnValue(5);
    mockPathname.mockReturnValue('/');
  });

  afterEach(() => {
    globalThis.fetch = originalFetch;
  });

  it('shows "Có bản mới" for a newer build; Cập nhật opens the APK link and Để sau hides it', async () => {
    globalThis.fetch = respond(release());
    const openURL = jest.spyOn(Linking, 'openURL').mockResolvedValue(undefined);
    await render(<AppUpdate />);

    expect(await screen.findByText('Có bản mới 1.0.1 (bản 6)')).toBeTruthy();
    expect(screen.getByText('Sửa lỗi hiển thị số dư.')).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Cập nhật' }));
    expect(openURL).toHaveBeenCalledWith(`${API}/app/secure-shark-1.0.1-6.apk`);

    await fireEvent.press(screen.getByRole('button', { name: 'Để sau' }));
    await waitFor(() => expect(screen.queryByText('Có bản mới 1.0.1 (bản 6)')).toBeNull());
    openURL.mockRestore();
  });

  it('blocks the app below minSupportedVersionCode, with only Cập nhật', async () => {
    globalThis.fetch = respond(release({ minSupportedVersionCode: 6 }));
    await render(<AppUpdate />);

    expect(await screen.findByText('Cần cập nhật ứng dụng')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Cập nhật' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Để sau' })).toBeNull();
  });

  it('says where to download when the link cannot be opened', async () => {
    globalThis.fetch = respond(release({ minSupportedVersionCode: 6 }));
    const openURL = jest.spyOn(Linking, 'openURL').mockRejectedValue(new Error('no browser'));
    await render(<AppUpdate />);
    await fireEvent.press(await screen.findByRole('button', { name: 'Cập nhật' }));
    expect(await screen.findByText(/Không mở được liên kết tải\. Hãy mở http:\/\/api\.test\/app/)).toBeTruthy();
    openURL.mockRestore();
  });

  it('shows nothing for the same build or when latest.json fails', async () => {
    globalThis.fetch = respond(release({ versionCode: 5 }));
    const { unmount } = await render(<AppUpdate />);
    await waitFor(() => expect(globalThis.fetch).toHaveBeenCalled());
    expect(screen.queryByText(/Có bản mới/)).toBeNull();
    await unmount();

    resetUpdateState();
    globalThis.fetch = jest.fn(async () => { throw new TypeError('Network request failed'); });
    await render(<AppUpdate />);
    await waitFor(() => expect(globalThis.fetch).toHaveBeenCalled());
    expect(screen.queryByText(/Có bản mới/)).toBeNull();
    expect(screen.queryByText('Cần cập nhật ứng dụng')).toBeNull();
  });

  it('does not ask the server again within 6 hours, even when the app returns to the foreground', async () => {
    globalThis.fetch = respond(release({ versionCode: 5 }));
    const listeners: ((state: string) => void)[] = [];
    const spy = jest.spyOn(AppState, 'addEventListener').mockImplementation((_type, listener) => {
      listeners.push(listener as (state: string) => void);
      return { remove: jest.fn() } as unknown as ReturnType<typeof AppState.addEventListener>;
    });
    await render(<AppUpdate />);
    await waitFor(() => expect(globalThis.fetch).toHaveBeenCalledTimes(1));
    await act(async () => listeners.forEach((listener) => listener('active')));
    expect(globalThis.fetch).toHaveBeenCalledTimes(1);
    spy.mockRestore();
  });

  it('waits on a busy screen (transfer, verification, PIN) before offering an optional update', async () => {
    mockPathname.mockReturnValue('/verify/123');
    globalThis.fetch = respond(release());
    await render(<AppUpdate />);
    await waitFor(() => expect(globalThis.fetch).toHaveBeenCalled());
    expect(screen.queryByText('Có bản mới 1.0.1 (bản 6)')).toBeNull();
    expect(isBusyRoute('/transfer/amount')).toBe(true);
    expect(isBusyRoute('/pin-security')).toBe(true);
    expect(isBusyRoute('/history')).toBe(false);
  });

  it('never calls the server where APK updates do not apply (iOS, Expo Go, dev build)', async () => {
    mockSupported.mockReturnValue(false);
    globalThis.fetch = respond(release());
    await render(<AppUpdate />);
    await act(async () => undefined);
    expect(globalThis.fetch).not.toHaveBeenCalled();
  });
});
