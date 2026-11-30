import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as ImagePicker from 'expo-image-picker';
import * as Router from 'expo-router';
import * as SecureStore from 'expo-secure-store';
import { Alert, type AlertButton } from 'react-native';

import { useSession } from '@/session/store';
import { fakeServer, me, tokens } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';
import { HomeScreen } from '@/features/wallet/HomeScreen';
import { Avatar } from '@/ui/Avatar';

import { ChangePasswordScreen } from '../ChangePasswordScreen';
import { DeleteAccountScreen } from '../DeleteAccountScreen';
import { EditProfileScreen } from '../EditProfileScreen';
import { PolicyScreen } from '../PolicyScreen';
import { ProfileScreen } from '../ProfileScreen';

const secure = (SecureStore as unknown as { __store: Map<string, string> }).__store;

/** Presses the confirming (non-cancel) button of the next native alert. */
const confirmAlerts = () =>
  jest.spyOn(Alert, 'alert').mockImplementation((_title, _message, buttons?: AlertButton[]) => {
    buttons?.find((button) => button.style !== 'cancel')?.onPress?.();
  });

const signedIn = (overrides: Record<string, unknown> = {}) => {
  const profile = me(overrides);
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: profile as never, notice: null });
  return profile;
};

const type = async (label: string, value: string) => fireEvent.changeText(screen.getByLabelText(label), value);

beforeEach(() => {
  secure.clear();
  jest.restoreAllMocks();
  (Router.router.push as jest.Mock).mockClear();
  (Router.router.back as jest.Mock).mockClear();
});

describe('home', () => {
  // AC-3
  it('shows @username and no AI card or safety tips', async () => {
    const profile = signedIn();
    fakeServer().install().on('GET', '/v1/me', { status: 200, body: profile });
    await renderScreen(<HomeScreen />);

    expect(await screen.findByText('@minh')).toBeTruthy();
    expect(screen.queryByText('AI bảo vệ mọi lần chuyển tiền')).toBeNull();
    expect(screen.queryByText('Mẹo an toàn')).toBeNull();
  });
});

describe('profile', () => {
  // rule 7 / rule 13
  // P18: chat scanning switch
  it('switches chat scanning off from Profile', async () => {
    const profile = signedIn();
    const api = fakeServer().install()
      .on('GET', '/v1/me', { status: 200, body: profile })
      .on('GET', '/v1/me/chat-scan', { status: 200, body: { enabled: true, noticeSeen: true } })
      .on('POST', '/v1/me/chat-scan/notice', { status: 200, body: { enabled: true, noticeSeen: true } })
      .on('PUT', '/v1/me/chat-scan', { status: 200, body: { enabled: false, noticeSeen: true } });
    await renderScreen(<ProfileScreen />);

    const toggle = await screen.findByLabelText('Quét tin nhắn lừa đảo');
    await waitFor(() => expect(toggle.props.value).toBe(true));
    await fireEvent(toggle, 'valueChange', false);
    await waitFor(() => expect(api.calls('PUT', '/v1/me/chat-scan')[0]?.body).toEqual({ enabled: false }));
    await waitFor(() => expect(screen.getByLabelText('Quét tin nhắn lừa đảo').props.value).toBe(false));
  });

  it('offers edit, password change, policy and deletion for a password account', async () => {
    const profile = signedIn();
    fakeServer().install().on('GET', '/v1/me', { status: 200, body: profile });
    await renderScreen(<ProfileScreen />);

    // The sign-in method row was removed from the account info card.
    expect(screen.queryByText('Đăng nhập')).toBeNull();
    // Only real notifications now: no test-push row.
    expect(screen.queryByText('Gửi thông báo thử')).toBeNull();
    await fireEvent.press(screen.getByRole('button', { name: 'Chỉnh sửa thông tin' }));
    await fireEvent.press(screen.getByRole('button', { name: 'Đổi mật khẩu' }));
    await fireEvent.press(screen.getByRole('button', { name: 'Chính sách & điều khoản' }));
    await fireEvent.press(screen.getByRole('button', { name: 'Xoá tài khoản' }));
    expect((Router.router.push as jest.Mock).mock.calls.map((call) => call[0])).toEqual([
      '/profile-edit',
      '/change-password',
      '/policy',
      '/delete-account',
    ]);
  });

  // AC-5 (Google part)
  it('hides password change for a Google-only account', async () => {
    const profile = signedIn({ hasPassword: false, googleLinked: true });
    fakeServer().install().on('GET', '/v1/me', { status: 200, body: profile });
    await renderScreen(<ProfileScreen />);

    expect(screen.queryByRole('button', { name: 'Đổi mật khẩu' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Xoá tài khoản' })).toBeTruthy();
  });
});

describe('edit profile', () => {
  // AC-4
  it('changes the username after a confirmation and checks it while typing', async () => {
    const profile = signedIn();
    const server = fakeServer().install();
    server
      .on('GET', '/v1/me', { status: 200, body: profile })
      .on('GET', '/v1/auth/username-available', { status: 200, body: { username: 'minh.moi', available: true, reason: null } })
      .on('PUT', '/v1/me/username', { status: 200, body: me({ username: 'minh.moi', usernameChangeAvailableAt: '2026-12-26T10:00:00Z' }) });
    confirmAlerts();
    await renderScreen(<EditProfileScreen />);

    expect(screen.queryByText('Đây là username hiện tại của bạn')).toBeNull();
    await type('Username', 'Minh.Moi');
    expect(await screen.findByText('Có thể dùng username này', {}, { timeout: 3000 })).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Lưu username' }));

    await waitFor(() => expect(server.calls('PUT', '/v1/me/username')).toHaveLength(1));
    expect(server.calls('PUT', '/v1/me/username')[0].body).toEqual({ username: 'minh.moi' });
    expect(Alert.alert).toHaveBeenCalledWith('Đổi thành @minh.moi?', expect.stringContaining('30 ngày'), expect.anything());
    await waitFor(() => expect(useSession.getState().me?.username).toBe('minh.moi'));
  });

  // EC-2 (client)
  it('locks the username until the next allowed date', async () => {
    const profile = signedIn({ usernameChangeAvailableAt: '2026-12-26T10:00:00Z' });
    fakeServer().install().on('GET', '/v1/me', { status: 200, body: profile });
    await renderScreen(<EditProfileScreen />);

    expect(screen.getByText(/Có thể đổi lại từ ngày 26\/12\/2026/)).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Lưu username' })).toBeDisabled();
    expect(screen.getByLabelText('Username').props.editable).toBe(false);
  });

  it('uploads the picked photo as a resized JPEG', async () => {
    const profile = signedIn();
    const server = fakeServer().install();
    server
      .on('GET', '/v1/me', { status: 200, body: profile })
      .on('PUT', '/v1/me/avatar', { status: 200, body: me({ avatarUrl: '/v1/accounts/1234567890/avatar?v=1' }) });
    (ImagePicker.launchImageLibraryAsync as jest.Mock).mockResolvedValueOnce({ canceled: false, assets: [{ uri: 'file:///photo.jpg' }] });
    await renderScreen(<EditProfileScreen />);

    await fireEvent.press(screen.getByRole('button', { name: 'Chọn ảnh' }));

    await waitFor(() => expect(server.calls('PUT', '/v1/me/avatar')).toHaveLength(1));
    expect(server.calls('PUT', '/v1/me/avatar')[0].body).toEqual({ imageBase64: 'c21hbGwtanBlZw==' });
    expect(ImagePicker.launchImageLibraryAsync).toHaveBeenCalledWith(expect.objectContaining({ allowsEditing: true, aspect: [1, 1] }));
    expect(await screen.findByRole('button', { name: 'Đổi ảnh' })).toBeTruthy();
  });
});

describe('change password', () => {
  // AC-5
  it('changes the password and keeps this phone signed in with the new session', async () => {
    const profile = signedIn();
    const server = fakeServer().install();
    server.on('POST', '/v1/me/password', { status: 200, body: tokens(5) }).on('GET', '/v1/me', { status: 200, body: profile });
    await renderScreen(<ChangePasswordScreen />);

    await type('Mật khẩu hiện tại', 'matkhau2024');
    await type('Mật khẩu mới', 'matkhauMoi2025');
    await type('Nhập lại mật khẩu mới', 'matkhauMoi2025');
    await fireEvent.press(screen.getByRole('button', { name: 'Đổi mật khẩu' }));

    await waitFor(() => expect(Router.router.back).toHaveBeenCalled());
    expect(server.calls('POST', '/v1/me/password')[0].body).toEqual({ currentPassword: 'matkhau2024', newPassword: 'matkhauMoi2025' });
    expect(secure.get('fd.refreshToken')).toBe('refresh-5');
    expect(useSession.getState().status).toBe('signedIn');
  });

  it('shows a wrong current password on its field', async () => {
    signedIn();
    fakeServer().install().on('POST', '/v1/me/password', { status: 400, body: { code: 'CURRENT_PASSWORD_INVALID' } });
    await renderScreen(<ChangePasswordScreen />);

    await type('Mật khẩu hiện tại', 'saimatkhau1');
    await type('Mật khẩu mới', 'matkhauMoi2025');
    await type('Nhập lại mật khẩu mới', 'matkhauMoi2025');
    await fireEvent.press(screen.getByRole('button', { name: 'Đổi mật khẩu' }));

    expect(await screen.findByText('Mật khẩu hiện tại không đúng.')).toBeTruthy();
  });
});

describe('delete account', () => {
  // AC-6 / EC-10
  it('needs the right password, then signs out with a notice', async () => {
    signedIn();
    secure.set('fd.refreshToken', 'refresh-1');
    let wrong = true;
    const server = fakeServer().install();
    server.on('POST', '/v1/me/deletion', () =>
      wrong ? { status: 400, body: { code: 'DELETION_CONFIRMATION_INVALID' } } : { status: 204 },
    );
    confirmAlerts();
    await renderScreen(<DeleteAccountScreen />);

    expect(screen.getByText(/Không thể khôi phục/)).toBeTruthy();
    await type('Mật khẩu hiện tại', 'saimatkhau1');
    await fireEvent.press(screen.getByRole('button', { name: 'Xoá vĩnh viễn tài khoản' }));
    expect(await screen.findByText('Mật khẩu không đúng.')).toBeTruthy();
    expect(useSession.getState().status).toBe('signedIn');

    wrong = false;
    await type('Mật khẩu hiện tại', 'matkhau2024');
    await fireEvent.press(screen.getByRole('button', { name: 'Xoá vĩnh viễn tài khoản' }));

    await waitFor(() => expect(useSession.getState().status).toBe('signedOut'));
    expect(useSession.getState().notice).toBe('Tài khoản của bạn đã được xoá.');
    expect(secure.get('fd.refreshToken')).toBeUndefined();
    expect(server.calls('POST', '/v1/me/deletion')[1].body).toEqual({ password: 'matkhau2024' });
  });

  it('asks a Google-only account to type its username', async () => {
    signedIn({ hasPassword: false, googleLinked: true });
    const server = fakeServer().install();
    server.on('POST', '/v1/me/deletion', { status: 204 });
    confirmAlerts();
    await renderScreen(<DeleteAccountScreen />);

    await type('Gõ @minh để xác nhận', '@minh');
    await fireEvent.press(screen.getByRole('button', { name: 'Xoá vĩnh viễn tài khoản' }));

    await waitFor(() => expect(useSession.getState().status).toBe('signedOut'));
    expect(server.calls('POST', '/v1/me/deletion')[0].body).toEqual({ confirmation: '@minh' });
  });
});

describe('avatar', () => {
  // AC-4: Android's Image drops custom headers, so the photo is fetched with the session token.
  it('loads the photo with the session token and keeps the initials until it arrives', async () => {
    signedIn();
    const server = fakeServer().install();
    server.on('GET', '/v1/accounts/1234567890/avatar', { status: 404, body: { code: 'NOT_FOUND' } });
    await renderScreen(<Avatar name="lan_anh" uri="/v1/accounts/1234567890/avatar?v=1" />);

    await waitFor(() => expect(server.calls('GET', '/v1/accounts/1234567890/avatar')).toHaveLength(1));
    expect(server.calls('GET', '/v1/accounts/1234567890/avatar')[0].authorization).toBe('Bearer access-1');
    expect(screen.getByText('LA', { includeHiddenElements: true })).toBeTruthy();
  });
});

describe('policy', () => {
  // AC-7
  it('reads the privacy policy and terms', async () => {
    await renderScreen(<PolicyScreen />);

    expect(screen.getByText('2. Dữ liệu chúng tôi thu thập')).toBeTruthy();
    expect(screen.getByText('7. Khi bạn xoá tài khoản')).toBeTruthy();
    expect(screen.getByText('8. Điều khoản sử dụng')).toBeTruthy();
  });
});
