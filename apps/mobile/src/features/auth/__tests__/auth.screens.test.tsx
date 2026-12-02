import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';
import * as SecureStore from 'expo-secure-store';
import { GoogleOneTapSignIn } from 'react-native-nitro-google-signin';

import { useSession } from '@/session/store';
import { fakeServer, me, tokens } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { ForgotPasswordScreen } from '../ForgotPasswordScreen';
import { LoginScreen } from '../LoginScreen';
import { RegisterScreen } from '../RegisterScreen';
import { UsernameScreen } from '../UsernameScreen';

const secure = (SecureStore as unknown as { __store: Map<string, string> }).__store;

beforeEach(() => {
  secure.clear();
  useSession.setState({ status: 'signedOut', accessToken: null, me: null, notice: null });
});

const type = async (label: string, value: string) => fireEvent.changeText(screen.getByLabelText(label), value);

describe('login', () => {
  it('signs in and opens the wallet', async () => {
    const server = fakeServer().install();
    server.on('POST', '/v1/auth/login', { status: 200, body: tokens(1) }).on('GET', '/v1/me', { status: 200, body: me() });
    await renderScreen(<LoginScreen />);

    await type('Email', 'Minh@Example.com');
    await type('Mật khẩu', 'matkhau2024');
    await fireEvent.press(screen.getByRole('button', { name: 'Đăng nhập' }));

    await waitFor(() => expect(useSession.getState().status).toBe('signedIn'));
    expect(server.calls('POST', '/v1/auth/login')[0].body).toEqual({ email: 'minh@example.com', password: 'matkhau2024' });
    expect(secure.get('fd.refreshToken')).toBe('refresh-1');
  });

  // P20 fix: no brand text in the hero, no subtitle, one header; Google and "Đăng ký" on the same page
  it('shows only the welcome header, with Google and the sign-up link', async () => {
    fakeServer().install();
    await renderScreen(<LoginScreen />);

    expect(screen.getAllByRole('header').map((node) => node.props.children)).toEqual(['Chào mừng trở lại']);
    expect(screen.queryByText('Secure Shark')).toBeNull();
    expect(screen.queryByText('Đăng nhập để quản lý ví và chuyển tiền an toàn.')).toBeNull();
    expect(await screen.findByText('Hoặc tiếp tục với')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Đăng ký' })).toBeTruthy();
  });

  it('shows the credential error in Vietnamese', async () => {
    fakeServer().install().on('POST', '/v1/auth/login', { status: 401, body: { code: 'INVALID_CREDENTIALS' } });
    await renderScreen(<LoginScreen />);

    await type('Email', 'minh@example.com');
    await type('Mật khẩu', 'sai-mat-khau1');
    await fireEvent.press(screen.getByRole('button', { name: 'Đăng nhập' }));

    expect(await screen.findByText('Email hoặc mật khẩu không đúng.')).toBeTruthy();
  });

  it('shows how long a locked login has to wait', async () => {
    fakeServer().install().on('POST', '/v1/auth/login', { status: 429, body: { code: 'LOGIN_LOCKED' }, headers: { 'Retry-After': '840' } });
    await renderScreen(<LoginScreen />);

    await type('Email', 'minh@example.com');
    await type('Mật khẩu', 'matkhau2024');
    await fireEvent.press(screen.getByRole('button', { name: 'Đăng nhập' }));

    expect(await screen.findByText(/Thử lại sau 14 phút/)).toBeTruthy();
  });

  it('validates before calling the server', async () => {
    const server = fakeServer().install();
    await renderScreen(<LoginScreen />);

    await type('Email', 'khong-phai-email');
    await fireEvent.press(screen.getByRole('button', { name: 'Đăng nhập' }));

    expect(await screen.findByText('Email không hợp lệ.')).toBeTruthy();
    expect(screen.getByText('Nhập mật khẩu.')).toBeTruthy();
    // Only the public feature-flag read (P10); no login attempt.
    expect(server.requests.filter((call) => call.path !== '/v1/features')).toHaveLength(0);
  });

  // EC-11
  it('refuses a reviewer account', async () => {
    const server = fakeServer().install();
    server.on('POST', '/v1/auth/login', { status: 200, body: tokens(1, 'REVIEWER') }).on('POST', '/v1/auth/logout', { status: 204 });
    await renderScreen(<LoginScreen />);

    await type('Email', 'reviewer@example.com');
    await type('Mật khẩu', 'matkhau2024');
    await fireEvent.press(screen.getByRole('button', { name: 'Đăng nhập' }));

    expect(await screen.findByText(/dùng trang web review/)).toBeTruthy();
    expect(useSession.getState().status).toBe('signedOut');
    expect(secure.has('fd.refreshToken')).toBe(false);
  });

  // EC-5
  it('says nothing when the Google picker is closed', async () => {
    const server = fakeServer().install();
    server.on('POST', '/v1/auth/google/start', { status: 200, body: { challengeId: 'c-1', nonce: 'n-1', expiresAt: '2026-11-24T10:00:00Z' } });
    await renderScreen(<LoginScreen />);

    await fireEvent.press(screen.getByRole('button', { name: 'Tiếp tục với Google' }));

    await waitFor(() => expect(GoogleOneTapSignIn.presentExplicitSignIn).toHaveBeenCalled());
    expect(GoogleOneTapSignIn.configure).toHaveBeenCalledWith(expect.objectContaining({ nonce: 'n-1', webClientId: 'web.apps.googleusercontent.com' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Tiếp tục với Google' })).toBeEnabled());
    expect(screen.queryByRole('alert')).toBeNull();
    expect(server.calls('POST', '/v1/auth/google')).toHaveLength(0);
  });

  it('signs in with Google using the nonce from the platform', async () => {
    const server = fakeServer().install();
    server
      .on('POST', '/v1/auth/google/start', { status: 200, body: { challengeId: 'c-2', nonce: 'n-2', expiresAt: '2026-11-24T10:00:00Z' } })
      .on('POST', '/v1/auth/google', { status: 201, body: tokens(2) })
      .on('GET', '/v1/me', { status: 200, body: me({ username: null, usernameRequired: true }) });
    (GoogleOneTapSignIn.presentExplicitSignIn as jest.Mock).mockResolvedValueOnce({ type: 'success', data: { idToken: 'google-id-token' } });
    await renderScreen(<LoginScreen />);

    await fireEvent.press(screen.getByRole('button', { name: 'Tiếp tục với Google' }));

    // AC-3 (client part): a new Google account must pick a username next.
    await waitFor(() => expect(useSession.getState().status).toBe('needsUsername'));
    expect(server.calls('POST', '/v1/auth/google')[0].body).toEqual({ challengeId: 'c-2', idToken: 'google-id-token' });
    expect(GoogleOneTapSignIn.signOut).toHaveBeenCalled();
  });
  // P23c AC-2: client-side Google failures have their own codes, same words for the user, no backend call.
  it.each([
    ['a non-success result', { type: 'noSavedCredentialFound', data: null }],
    ['a success without an ID token', { type: 'success', data: { idToken: null } }],
  ])('treats %s as GOOGLE_NO_ID_TOKEN', async (_name, result) => {
    const server = fakeServer().install();
    server.on('POST', '/v1/auth/google/start', { status: 200, body: { challengeId: 'c-3', nonce: 'n-3', expiresAt: '2026-11-24T10:00:00Z' } });
    (GoogleOneTapSignIn.presentExplicitSignIn as jest.Mock).mockResolvedValueOnce(result);
    const { signInWithGoogle } = require('../google') as typeof import('../google');
    await expect(signInWithGoogle()).rejects.toMatchObject({ code: 'GOOGLE_NO_ID_TOKEN' });
    expect(server.calls('POST', '/v1/auth/google')).toHaveLength(0);
  });
  it('treats native status 10 as GOOGLE_DEVELOPER_ERROR and shows the usual message', async () => {
    const server = fakeServer().install();
    server.on('POST', '/v1/auth/google/start', { status: 200, body: { challengeId: 'c-4', nonce: 'n-4', expiresAt: '2026-11-24T10:00:00Z' } });
    (GoogleOneTapSignIn.presentExplicitSignIn as jest.Mock).mockRejectedValueOnce(Object.assign(new Error('DEVELOPER_ERROR: raw provider text'), { code: '10' }));
    await renderScreen(<LoginScreen />);
    await fireEvent.press(screen.getByRole('button', { name: 'Tiếp tục với Google' }));
    expect(await screen.findByText('Không xác minh được tài khoản Google. Thử lại.')).toBeTruthy();
    expect(screen.queryByText(/raw provider text/)).toBeNull();
    expect(server.calls('POST', '/v1/auth/google')).toHaveLength(0);
    const { messageForCode } = require('@/api/messages') as typeof import('@/api/messages');
    expect(messageForCode('GOOGLE_DEVELOPER_ERROR')).toBe(messageForCode('GOOGLE_TOKEN_INVALID'));
    expect(messageForCode('GOOGLE_NO_ID_TOKEN')).toBe(messageForCode('GOOGLE_TOKEN_INVALID'));
  });
});

// R-1 / P9 rule 9
describe('register', () => {
  // P23c AC-3: Google sign-in lives on the login screen only.
  it('has no Google button and no "Hoặc tiếp tục với" divider', async () => {
    fakeServer().install();
    await renderScreen(<RegisterScreen />);
    expect(screen.getByRole('button', { name: 'Tạo tài khoản' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Tiếp tục với Google' })).toBeNull();
    expect(screen.queryByText('Hoặc tiếp tục với')).toBeNull();
  });
  it('asks for username first, then email, password and its confirmation, with no display name', async () => {
    fakeServer().install();
    await renderScreen(<RegisterScreen />);

    // Field order as rendered: positions of each input's label in the host tree.
    const tree = JSON.stringify(screen.toJSON());
    const order = ['Username', 'Email', 'Mật khẩu', 'Nhập lại mật khẩu'].map((label) => tree.indexOf(`"accessibilityLabel":"${label}"`));
    expect(order.every((position) => position >= 0)).toBe(true);
    expect([...order].sort((a, b) => a - b)).toEqual(order);
    expect(screen.queryByLabelText('Tên hiển thị')).toBeNull();
    expect(screen.queryByText(/Người khác tìm và chuyển tiền cho bạn bằng tên này/)).toBeNull();
    expect(screen.queryByText(/Ví an toàn, có AI chặn lừa đảo/)).toBeNull();
  });

  // AC-1
  it('shows a red X for a taken username and a green check for a free one while typing', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/auth/username-available', (request) => {
      const name = decodeURIComponent(request.path.split('username=')[1]);
      return { status: 200, body: { username: name, available: name !== 'minh', reason: name === 'minh' ? 'TAKEN' : null } };
    });
    await renderScreen(<RegisterScreen />);

    await type('Username', 'Minh');
    expect(await screen.findByLabelText('Username không dùng được', {}, { timeout: 3000 })).toBeTruthy();
    expect(screen.getByText('Username này đã có người dùng.')).toBeTruthy();

    await type('Username', '@minh.tam');
    expect(await screen.findByLabelText('Username dùng được', {}, { timeout: 3000 })).toBeTruthy();
    expect(screen.getByText('Có thể dùng username này')).toBeTruthy();
    // Only settled, well-formed names were sent: no request per keystroke.
    expect(server.calls('GET', '/v1/auth/username-available').map((call) => call.path)).toEqual([
      '/v1/auth/username-available?username=minh',
      '/v1/auth/username-available?username=minh.tam',
    ]);
  });

  it('puts server conflicts on the matching field', async () => {
    fakeServer().install().on('POST', '/v1/auth/register', { status: 409, body: { code: 'EMAIL_TAKEN' } });
    await renderScreen(<RegisterScreen />);

    await type('Username', '@Minh.Tam');
    await type('Email', 'minh@example.com');
    await type('Mật khẩu', 'matkhau2024');
    await type('Nhập lại mật khẩu', 'matkhau2024');
    await fireEvent.press(screen.getByRole('button', { name: 'Tạo tài khoản' }));

    expect(await screen.findByText('Email này đã được đăng ký.')).toBeTruthy();
  });

  // EC-12
  it('refuses a confirmation that does not match without calling the server', async () => {
    const server = fakeServer().install();
    await renderScreen(<RegisterScreen />);

    await type('Username', 'minh.tam');
    await type('Email', 'minh@example.com');
    await type('Mật khẩu', 'matkhau2024');
    await type('Nhập lại mật khẩu', 'matkhau2025');
    await fireEvent.press(screen.getByRole('button', { name: 'Tạo tài khoản' }));

    expect(await screen.findByText('Mật khẩu nhập lại không khớp.')).toBeTruthy();
    expect(server.calls('POST', '/v1/auth/register')).toHaveLength(0);
  });

  it('sends a normalised username and validates the password rules', async () => {
    const server = fakeServer().install();
    server.on('POST', '/v1/auth/register', { status: 201, body: tokens(3) }).on('GET', '/v1/me', { status: 200, body: me() });
    await renderScreen(<RegisterScreen />);

    await type('Username', '@Minh.Tam');
    await type('Email', 'minh@example.com');
    await type('Mật khẩu', 'chiconchu');
    await type('Nhập lại mật khẩu', 'chiconchu');
    await fireEvent.press(screen.getByRole('button', { name: 'Tạo tài khoản' }));
    expect(await screen.findByText('Mật khẩu phải có ít nhất một chữ số.')).toBeTruthy();

    await type('Mật khẩu', 'chiconchu1');
    await type('Nhập lại mật khẩu', 'chiconchu1');
    await fireEvent.press(screen.getByRole('button', { name: 'Tạo tài khoản' }));

    await waitFor(() => expect(useSession.getState().status).toBe('signedIn'));
    expect(server.calls('POST', '/v1/auth/register')[0].body).toEqual({
      username: 'minh.tam',
      email: 'minh@example.com',
      password: 'chiconchu1',
    });
  });

  // AC-7
  it('links to the policy', async () => {
    fakeServer().install();
    await renderScreen(<RegisterScreen />);

    await fireEvent.press(screen.getByRole('link', { name: 'Chính sách & điều khoản' }));

    expect(Router.router.push).toHaveBeenCalledWith('/policy');
  });
});

describe('forgot password', () => {
  it('asks for the code before the new password and rejects a wrong code on the boxes', async () => {
    const server = fakeServer().install();
    let codeIsRight = false;
    server
      .on('POST', '/v1/auth/password/otp', { status: 202 })
      .on('POST', '/v1/auth/password/otp/verify', () => (codeIsRight ? { status: 204 } : { status: 400, body: { code: 'OTP_INVALID' } }))
      .on('POST', '/v1/auth/password/reset', { status: 204 });
    await renderScreen(<ForgotPasswordScreen />);

    await type('Email', 'Minh@Example.com');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi mã' }));
    expect(await screen.findByText('Nhập mã xác minh')).toBeTruthy();
    expect(server.calls('POST', '/v1/auth/password/otp')[0].body).toEqual({ email: 'minh@example.com' });
    expect(screen.getByRole('button', { name: /Gửi lại sau \d+s/ })).toBeDisabled();
    // No password field yet: the code comes first.
    expect(screen.queryByLabelText('Mật khẩu mới')).toBeNull();

    // Typing the 6th digit checks the code at once; letters and dashes are ignored.
    await type('Mã OTP', '12a34-56');
    expect(await screen.findByText('Mã OTP sai hoặc đã hết hạn.')).toBeTruthy();
    expect(server.calls('POST', '/v1/auth/password/otp/verify')[0].body).toEqual({ email: 'minh@example.com', otp: '123456' });
    expect(screen.queryByLabelText('Mật khẩu mới')).toBeNull();

    codeIsRight = true;
    await type('Mã OTP', '65432');
    expect(screen.getByRole('button', { name: 'Xác nhận mã' })).toBeDisabled();
    await type('Mã OTP', '654321');
    expect(await screen.findByText('Đặt mật khẩu mới')).toBeTruthy();

    await type('Mật khẩu mới', 'matkhau2025');
    await type('Nhập lại mật khẩu mới', 'matkhau2026');
    await fireEvent.press(screen.getByRole('button', { name: 'Đổi mật khẩu' }));
    expect(await screen.findByText('Mật khẩu nhập lại không khớp.')).toBeTruthy();
    expect(server.calls('POST', '/v1/auth/password/reset')).toHaveLength(0);

    await type('Nhập lại mật khẩu mới', 'matkhau2025');
    await fireEvent.press(screen.getByRole('button', { name: 'Đổi mật khẩu' }));
    await waitFor(() => expect(useSession.getState().notice).toMatch(/Đã đổi mật khẩu/));
    expect(server.calls('POST', '/v1/auth/password/reset')[0].body).toEqual({ email: 'minh@example.com', otp: '654321', newPassword: 'matkhau2025' });
  });

  it('goes back to the code step when the code expired while the password was typed', async () => {
    const server = fakeServer().install();
    server
      .on('POST', '/v1/auth/password/otp', { status: 202 })
      .on('POST', '/v1/auth/password/otp/verify', { status: 204 })
      .on('POST', '/v1/auth/password/reset', { status: 400, body: { code: 'OTP_INVALID' } });
    await renderScreen(<ForgotPasswordScreen />);

    await type('Email', 'minh@example.com');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi mã' }));
    await screen.findByText('Nhập mã xác minh');
    await type('Mã OTP', '123456');
    await screen.findByText('Đặt mật khẩu mới');
    await type('Mật khẩu mới', 'matkhau2025');
    await type('Nhập lại mật khẩu mới', 'matkhau2025');
    await fireEvent.press(screen.getByRole('button', { name: 'Đổi mật khẩu' }));

    expect(await screen.findByText('Nhập mã xác minh')).toBeTruthy();
    expect(screen.getByText(/Mã đã hết hạn hoặc không còn dùng được/)).toBeTruthy();
    expect(screen.getByLabelText('Mã OTP').props.value).toBe('');
  });
});

// EC-4
describe('username', () => {
  it('shows USERNAME_TAKEN on the field and opens the wallet once set', async () => {
    const server = fakeServer().install();
    useSession.setState({ status: 'needsUsername', accessToken: 'access-1', me: me({ username: null, usernameRequired: true }) as never });
    let taken = true;
    server
      .on('PUT', '/v1/me/username', () => (taken ? { status: 409, body: { code: 'USERNAME_TAKEN' } } : { status: 200, body: me() }))
      .on('GET', '/v1/me', { status: 200, body: me() });
    await renderScreen(<UsernameScreen />);

    await type('Username', 'minh');
    await fireEvent.press(screen.getByRole('button', { name: 'Tiếp tục' }));
    expect(await screen.findByText('Username này đã có người dùng.')).toBeTruthy();

    taken = false;
    await type('Username', 'minh.tam');
    await fireEvent.press(screen.getByRole('button', { name: 'Tiếp tục' }));

    await waitFor(() => expect(useSession.getState().status).toBe('signedIn'));
    expect(server.calls('PUT', '/v1/me/username')[1].body).toEqual({ username: 'minh.tam' });
  });
});
