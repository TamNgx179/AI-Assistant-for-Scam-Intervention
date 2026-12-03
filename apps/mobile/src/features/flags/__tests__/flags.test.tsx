import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';
import * as SecureStore from 'expo-secure-store';

import type { Features } from '@/api/types';
import { LoginScreen } from '@/features/auth/LoginScreen';
import { RegisterScreen } from '@/features/auth/RegisterScreen';
import { EditProfileScreen } from '@/features/profile/EditProfileScreen';
import { FindRecipientScreen } from '@/features/recipient/FindRecipientScreen';
import { ScanScreen } from '@/features/recipient/ScanScreen';
import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

jest.mock('expo-camera', () => ({
  CameraView: () => null,
  useCameraPermissions: () => [{ granted: true, canAskAgain: true }, jest.fn()],
}));

const secure = (SecureStore as unknown as { __store: Map<string, string> }).__store;
const params = (Router as unknown as { __params: Record<string, string> }).__params;

const ALL_ON: Features = {
  REGISTRATION: true,
  GOOGLE_SIGN_IN: true,
  RECIPIENT_SEARCH: true,
  CHAT: true,
  CHAT_SCAN: true,
  ASSISTANT: true,
  QR_SCAN: true,
  AVATAR_UPLOAD: true,
  USERNAME_CHANGE: true,
  PUSH_NOTIFICATIONS: true, SIGNAL_CALL: true, SIGNAL_SCREEN_CAPTURE: true, PAUSE_CHECK: true,
};
const features = (off: Partial<Features>) => ({ status: 200, body: { features: { ...ALL_ON, ...off } } });

const signedIn = (overrides: Record<string, unknown> = {}) => {
  const profile = me(overrides);
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: profile as never, notice: null });
  return profile;
};

beforeEach(() => {
  secure.clear();
  for (const key of Object.keys(params)) delete params[key];
  (Router.router.push as jest.Mock).mockClear();
});

describe('sign-in and sign-up flags', () => {
  // rule 13 / AC-2
  it('hides Google on the login screen when Google sign-in is off', async () => {
    useSession.setState({ status: 'signedOut', accessToken: null, me: null, notice: null });
    fakeServer().install().on('GET', '/v1/features', features({ GOOGLE_SIGN_IN: false }));
    await renderScreen(<LoginScreen />);

    await waitFor(() => expect(screen.queryByRole('button', { name: 'Tiếp tục với Google' })).toBeNull());
    expect(screen.getByRole('button', { name: 'Đăng nhập' })).toBeTruthy();
  });

  it('keeps Google when the flags cannot be read (the server still decides)', async () => {
    useSession.setState({ status: 'signedOut', accessToken: null, me: null, notice: null });
    const server = fakeServer().install();
    server.on('GET', '/v1/features', { status: 503, body: { code: 'INTERNAL_ERROR' } });
    await renderScreen(<LoginScreen />);

    await waitFor(() => expect(server.calls('GET', '/v1/features')).toHaveLength(1));
    expect(screen.getByRole('button', { name: 'Tiếp tục với Google' })).toBeTruthy();
  });

  it('shows a paused sign-up instead of the form when registration is off', async () => {
    useSession.setState({ status: 'signedOut', accessToken: null, me: null, notice: null });
    const server = fakeServer().install();
    server.on('GET', '/v1/features', features({ REGISTRATION: false }));
    await renderScreen(<RegisterScreen />);

    expect(await screen.findByText(/đang tạm dừng đăng ký tài khoản mới/)).toBeTruthy();
    expect(screen.queryByLabelText('Email')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Tạo tài khoản' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Tiếp tục với Google' })).toBeNull();
    expect(screen.getByRole('link', { name: 'Đăng nhập' })).toBeTruthy();
    expect(server.calls('POST', '/v1/auth/register')).toHaveLength(0);
  });
});

describe('recipient flags', () => {
  // rule 13 / AC-1 (app half)
  it('looks up a whole username exactly when live search is off', async () => {
    signedIn();
    const server = fakeServer().install();
    server
      .on('GET', '/v1/features', features({ RECIPIENT_SEARCH: false }))
      .on('GET', '/v1/accounts/lookup', { status: 200, body: { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null, self: false } });
    await renderScreen(<FindRecipientScreen />);

    expect(await screen.findByText(/Gợi ý khi gõ đang tạm tắt/)).toBeTruthy();
    fireEvent.changeText(screen.getByLabelText('Username hoặc số tài khoản'), 'la');
    await new Promise((resolve) => setTimeout(resolve, 400));
    expect(server.calls('GET', '/v1/accounts/lookup')).toHaveLength(0);

    fireEvent.changeText(screen.getByLabelText('Username hoặc số tài khoản'), '@lan.anh');

    expect(await screen.findByText('@lan.anh')).toBeTruthy();
    expect(server.calls('GET', '/v1/accounts/lookup').map((call) => call.path)).toEqual(['/v1/accounts/lookup?q=lan.anh']);
    expect(server.calls('GET', '/v1/accounts/search')).toHaveLength(0);
  });

  // rule 12 / EC-5
  it('explains a feature switched off meanwhile and reloads the flags', async () => {
    signedIn();
    let searchOn = true;
    const server = fakeServer().install();
    server
      .on('GET', '/v1/features', () => features({ RECIPIENT_SEARCH: searchOn }))
      .on('GET', '/v1/accounts/search', () => {
        searchOn = false;
        return { status: 403, body: { code: 'FEATURE_DISABLED', feature: 'RECIPIENT_SEARCH' } };
      });
    await renderScreen(<FindRecipientScreen />);
    await waitFor(() => expect(server.calls('GET', '/v1/features')).toHaveLength(1));

    fireEvent.changeText(screen.getByLabelText('Username hoặc số tài khoản'), 'an');

    // The 403 reloads the flags at once, so the screen moves straight to exact lookup and explains why.
    expect(await screen.findByText(/Gợi ý khi gõ đang tạm tắt/)).toBeTruthy();
    expect(server.calls('GET', '/v1/accounts/search')).toHaveLength(1);
    expect(server.calls('GET', '/v1/features').length).toBeGreaterThanOrEqual(2);
    expect(screen.getByLabelText('Username hoặc số tài khoản').props.value).toBe('an');
  });

  it('shows a paused scanner without the camera when QR scanning is off', async () => {
    signedIn();
    fakeServer().install().on('GET', '/v1/features', features({ QR_SCAN: false }));
    await renderScreen(<ScanScreen />);

    expect(await screen.findByText('Quét mã QR đang tạm tắt')).toBeTruthy();
    expect(screen.queryByText('Đưa mã QR nhận tiền của người khác vào khung')).toBeNull();
    await fireEvent.press(screen.getByRole('button', { name: 'Nhập username / số tài khoản' }));
    expect(Router.router.push).toHaveBeenCalledWith('/find');
  });
});

describe('profile flags', () => {
  // rule 13 / AC-3
  it('hides photo upload and locks a username change, but keeps removing the photo', async () => {
    const profile = signedIn({ avatarUrl: '/v1/accounts/1234567890/avatar?v=1' });
    const server = fakeServer().install();
    server
      .on('GET', '/v1/features', features({ AVATAR_UPLOAD: false, USERNAME_CHANGE: false }))
      .on('GET', '/v1/me', { status: 200, body: profile });
    await renderScreen(<EditProfileScreen />);

    expect(await screen.findByText('Đổi username đang tạm tắt. Bạn thử lại sau nhé.')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Đổi ảnh' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Gỡ ảnh' })).toBeTruthy();
    expect(screen.getByText('Đổi ảnh đại diện đang tạm tắt. Bạn thử lại sau nhé.')).toBeTruthy();
    expect(screen.getByLabelText('Username').props.editable).toBe(false);
    expect(screen.getByRole('button', { name: 'Lưu username' })).toBeDisabled();
  });

  // EC-4 (app half)
  it('still lets an account without a username choose its first one', async () => {
    const profile = signedIn({ username: null });
    const server = fakeServer().install();
    server
      .on('GET', '/v1/features', features({ USERNAME_CHANGE: false }))
      .on('GET', '/v1/me', { status: 200, body: profile });
    await renderScreen(<EditProfileScreen />);
    await waitFor(() => expect(server.calls('GET', '/v1/features')).toHaveLength(1));

    expect(screen.queryByText('Đổi username đang tạm tắt. Bạn thử lại sau nhé.')).toBeNull();
    expect(screen.getByLabelText('Username').props.editable).not.toBe(false);
  });
});
