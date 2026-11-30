import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';
import * as SecureStore from 'expo-secure-store';

import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { PinSecurityScreen } from '../PinSecurityScreen';
import { PinSetupScreen } from '../PinSetupScreen';

const secure = (SecureStore as unknown as { __store: Map<string, string> }).__store;
const params = (Router as unknown as { __params: Record<string, string> }).__params;

/** Types into the PIN boxes; the sixth digit moves on by itself, like MoMo. */
const enterPin = async (label: string, pin: string) => fireEvent.changeText(screen.getByLabelText(label), pin);
const press = (name: string) => fireEvent.press(screen.getByRole('button', { name }));
const signedIn = (overrides: Record<string, unknown> = {}, status: 'signedIn' | 'needsPin' = 'signedIn') =>
  useSession.setState({ status, accessToken: 'access-1', me: me(overrides) as never, notice: null });
const noPinStored = (pin: string) => [...secure.values()].every((value) => !value.includes(pin));

beforeEach(() => {
  secure.clear();
  for (const key of Object.keys(params)) delete params[key];
  (Router.router.back as jest.Mock).mockClear();
});

describe('create PIN after sign-up', () => {
  // AC-1
  it('asks twice, sends the PIN once and opens the wallet', async () => {
    signedIn({ pinSet: false }, 'needsPin');
    const server = fakeServer().install();
    server.on('PUT', '/v1/me/pin', { status: 204 }).on('GET', '/v1/me', { status: 200, body: me() });
    await renderScreen(<PinSetupScreen />);

    await enterPin('Mã PIN mới', '135792');
    expect(screen.getByLabelText('Nhập lại mã PIN').props.secureTextEntry).toBe(true);
    // No paste menu and no autofill for the PIN, unlike the OTP field.
    expect(screen.getByLabelText('Nhập lại mã PIN').props).toMatchObject({ contextMenuHidden: true, autoComplete: 'off', keyboardType: 'number-pad' });
    await enterPin('Nhập lại mã PIN', '135792');

    await waitFor(() => expect(useSession.getState().status).toBe('signedIn'));
    expect(server.calls('PUT', '/v1/me/pin').map((call) => call.body)).toEqual([{ pin: '135792' }]);
    expect(noPinStored('135792')).toBe(true);
  });

  // AC-1 mismatch
  it('starts over when the two entries differ and sends nothing', async () => {
    signedIn({ pinSet: false }, 'needsPin');
    const server = fakeServer().install();
    await renderScreen(<PinSetupScreen />);

    await enterPin('Mã PIN mới', '135792');
    await enterPin('Nhập lại mã PIN', '135793');

    expect(screen.getByText('Hai mã PIN không khớp. Nhập lại từ đầu.')).toBeTruthy();
    expect(screen.getByLabelText('Mã PIN mới').props.value).toBe('');
    expect(server.calls('PUT', '/v1/me/pin')).toHaveLength(0);
  });

  // EC-2
  it('shows the weak-PIN refusal and lets the user choose again', async () => {
    signedIn({ pinSet: false }, 'needsPin');
    fakeServer().install().on('PUT', '/v1/me/pin', { status: 422, body: { code: 'PIN_TOO_WEAK' } });
    await renderScreen(<PinSetupScreen />);

    await enterPin('Mã PIN mới', '123456');
    await enterPin('Nhập lại mã PIN', '123456');

    expect(await screen.findByText('Mã PIN quá dễ đoán. Chọn mã không lặp và không liên tiếp.')).toBeTruthy();
    expect(screen.getByLabelText('Mã PIN mới').props.value).toBe('');
    expect(useSession.getState().status).toBe('needsPin');
  });

  // AC-1 old account / second device
  it('reloads the profile when the account already has a PIN', async () => {
    signedIn({ pinSet: false }, 'needsPin');
    fakeServer().install().on('PUT', '/v1/me/pin', { status: 409, body: { code: 'PIN_ALREADY_SET' } }).on('GET', '/v1/me', { status: 200, body: me() });
    await renderScreen(<PinSetupScreen />);

    await enterPin('Mã PIN mới', '135792');
    await enterPin('Nhập lại mã PIN', '135792');

    await waitFor(() => expect(useSession.getState().status).toBe('signedIn'));
  });
});

describe('change and reset PIN', () => {
  // AC-2
  it('changes the PIN with the current one and goes back', async () => {
    signedIn();
    const server = fakeServer().install();
    server.on('POST', '/v1/me/pin/change', { status: 204 });
    await renderScreen(<PinSecurityScreen />);

    await enterPin('Mã PIN hiện tại', '135792');
    await enterPin('Mã PIN mới', '246813');
    await enterPin('Nhập lại mã PIN mới', '246813');

    await waitFor(() => expect(Router.router.back).toHaveBeenCalled());
    expect(server.calls('POST', '/v1/me/pin/change')[0].body).toEqual({ currentPin: '135792', newPin: '246813' });
    expect(noPinStored('246813')).toBe(true);
  });

  // EC-2
  it('reports a wrong or locked current PIN and starts again', async () => {
    signedIn();
    fakeServer().install().on('POST', '/v1/me/pin/change', { status: 423, body: { code: 'PIN_LOCKED' } });
    await renderScreen(<PinSecurityScreen />);

    await enterPin('Mã PIN hiện tại', '135792');
    await enterPin('Mã PIN mới', '246813');
    await enterPin('Nhập lại mã PIN mới', '246813');

    expect(await screen.findByText(/Mã PIN đang tạm khoá/)).toBeTruthy();
    expect(screen.getByLabelText('Mã PIN hiện tại').props.value).toBe('');
    expect(Router.router.back).not.toHaveBeenCalled();
  });

  // AC-2 forgot PIN, password account
  it('resets a forgotten PIN with the account password', async () => {
    params.mode = 'reset';
    signedIn({ hasPassword: true });
    const server = fakeServer().install();
    server.on('POST', '/v1/me/pin/reset', { status: 204 });
    await renderScreen(<PinSecurityScreen />);

    await fireEvent.changeText(screen.getByLabelText('Mật khẩu tài khoản'), 'Secret#2026');
    await enterPin('Mã PIN mới', '246813');
    await enterPin('Nhập lại mã PIN mới', '246813');

    await waitFor(() => expect(Router.router.back).toHaveBeenCalled());
    expect(server.calls('POST', '/v1/me/pin/reset')[0].body).toEqual({ newPin: '246813', password: 'Secret#2026' });
  });

  // AC-2 forgot PIN, Google-only account
  it('resets a forgotten PIN with an email OTP when the account has no password', async () => {
    params.mode = 'reset';
    signedIn({ hasPassword: false, googleLinked: true });
    const server = fakeServer().install();
    server.on('POST', '/v1/me/pin/reset/otp', { status: 204 }).on('POST', '/v1/me/pin/reset', { status: 204 });
    await renderScreen(<PinSecurityScreen />);

    await press('Gửi mã OTP qua email');
    expect(await screen.findByText('Đã gửi mã OTP đến email của bạn.')).toBeTruthy();
    await press('Gửi mã OTP qua email');
    expect(server.calls('POST', '/v1/me/pin/reset/otp')).toHaveLength(1);

    await fireEvent.changeText(screen.getByLabelText('Mã OTP email'), '482913');
    await enterPin('Mã PIN mới', '246813');
    await enterPin('Nhập lại mã PIN mới', '246813');

    await waitFor(() => expect(Router.router.back).toHaveBeenCalled());
    expect(server.calls('POST', '/v1/me/pin/reset')[0].body).toEqual({ newPin: '246813', otp: '482913' });
  });
});
