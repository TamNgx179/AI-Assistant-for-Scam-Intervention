import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';

import { useSession } from '@/session/store';
import { fakeServer } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { FindRecipientScreen } from '../FindRecipientScreen';

const params = (Router as unknown as { __params: Record<string, string> }).__params;
const other = { accountNumber: '9876543210', username: 'lan.anh', displayName: 'Trần Lan Anh', self: false };

beforeEach(() => {
  for (const key of Object.keys(params)) delete params[key];
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: null, notice: null });
});

const search = async (value: string) => {
  await fireEvent.changeText(screen.getByLabelText('Username hoặc số tài khoản'), value);
  await fireEvent.press(screen.getByRole('button', { name: 'Tìm' }));
};

describe('find recipient', () => {
  // AC-5
  it('shows who will receive the money and saves them to payees', async () => {
    const server = fakeServer().install();
    server
      .on('GET', '/v1/accounts/lookup', { status: 200, body: other })
      .on('POST', '/v1/payees', { status: 201, body: { id: 'p-1', ...other, nickname: null, createdAt: '2026-11-24T00:00:00Z' } });
    await renderScreen(<FindRecipientScreen />);

    await search('@lan.anh');

    expect(await screen.findByText('Trần Lan Anh')).toBeTruthy();
    expect(screen.getByText('@lan.anh')).toBeTruthy();
    expect(screen.getByText('STK 9876 ••• 210')).toBeTruthy();
    expect(server.calls('GET', '/v1/accounts/lookup')[0].path).toBe('/v1/accounts/lookup?q=%40lan.anh');
    expect(screen.getByText(/chuyển tiền sẽ có ở bản cập nhật tới/)).toBeTruthy();

    await fireEvent.press(screen.getByRole('button', { name: 'Lưu vào danh bạ' }));

    expect(await screen.findByRole('button', { name: 'Đã có trong danh bạ' })).toBeDisabled();
    expect(server.calls('POST', '/v1/payees')[0].body).toEqual({ recipient: '9876543210' });
  });

  // AC-5 (QR) / EC-6
  it('looks up a scanned QR and rejects a foreign code', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/accounts/lookup', (request) =>
      request.path.includes('frauddetection')
        ? { status: 200, body: other }
        : { status: 400, body: { code: 'LOOKUP_QUERY_INVALID' } },
    );
    params.q = 'https://evil.example/pay';
    const { unmount } = await renderScreen(<FindRecipientScreen />);
    expect(await screen.findByText('Mã QR này không phải mã nhận tiền của Fraud Detection.')).toBeTruthy();
    await unmount();

    params.q = 'frauddetection://pay?account=9876543210';
    await renderScreen(<FindRecipientScreen />);
    expect(await screen.findByText('Trần Lan Anh')).toBeTruthy();
  });

  // EC-7
  it('recognises the caller and offers no save', async () => {
    fakeServer().install().on('GET', '/v1/accounts/lookup', { status: 200, body: { ...other, self: true } });
    await renderScreen(<FindRecipientScreen />);

    await search('1234567890');

    expect(await screen.findByText('Đây là tài khoản của bạn.')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Lưu vào danh bạ' })).toBeNull();
  });

  // EC-8
  it('reports a recipient already in the payee list', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/accounts/lookup', { status: 200, body: other }).on('POST', '/v1/payees', { status: 409, body: { code: 'PAYEE_EXISTS' } });
    await renderScreen(<FindRecipientScreen />);

    await search('lan.anh');
    await fireEvent.press(await screen.findByRole('button', { name: 'Lưu vào danh bạ' }));

    expect(await screen.findByText('Người này đã có trong danh bạ.')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Đã có trong danh bạ' })).toBeDisabled();
  });

  it('explains a missing account', async () => {
    fakeServer().install().on('GET', '/v1/accounts/lookup', { status: 404, body: { code: 'ACCOUNT_NOT_FOUND' } });
    await renderScreen(<FindRecipientScreen />);

    await search('khong.ai');

    await waitFor(() => expect(screen.getByText('Không tìm thấy tài khoản')).toBeTruthy());
  });
});
