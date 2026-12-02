import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Camera from 'expo-camera';
import * as ImagePicker from 'expo-image-picker';
import * as Router from 'expo-router';

import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { ScanScreen } from '../ScanScreen';

const mockPermission = { current: { granted: true, canAskAgain: true } as { granted: boolean; canAskAgain: boolean } | null };
const mockRequest = jest.fn(async () => ({ granted: true }));
jest.mock('expo-camera', () => ({
  CameraView: () => null,
  useCameraPermissions: () => [mockPermission.current, mockRequest],
  scanFromURLAsync: jest.fn(async () => []),
}));

const scan = Camera.scanFromURLAsync as jest.Mock;
const pick = ImagePicker.launchImageLibraryAsync as jest.Mock;
const payload = 'frauddetection://pay?account=9876543210';

beforeEach(() => {
  mockPermission.current = { granted: true, canAskAgain: true };
  mockRequest.mockClear();
  (Router.router.push as jest.Mock).mockClear();
  scan.mockReset().mockResolvedValue([]);
  pick.mockReset().mockResolvedValue({ canceled: true, assets: null });
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
  fakeServer().install().on('GET', '/v1/features', { status: 200, body: { flags: { QR_SCAN: true } } });
});

describe('scanner', () => {
  // MoMo-style "Tải ảnh QR": read a QR from a picture in the library
  it('opens the recipient from a QR found in an uploaded picture', async () => {
    pick.mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///pics/qr.png' }] });
    scan.mockResolvedValue([{ data: payload, type: 'qr' }]);
    await renderScreen(<ScanScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: 'Tải ảnh QR' }));

    await waitFor(() => expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/find', params: { q: payload } }));
    expect(scan).toHaveBeenCalledWith('file:///pics/qr.png', ['qr']);
  });

  it('stays on the scanner when the picture has no QR and offers only the upload action', async () => {
    pick.mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///pics/cat.png' }] });
    await renderScreen(<ScanScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: 'Tải ảnh QR' }));
    await waitFor(() => expect(scan).toHaveBeenCalled());
    expect(Router.router.push).not.toHaveBeenCalled();

    // Upload is the only action on the camera view.
    expect(screen.queryByRole('button', { name: 'Đèn pin' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Mã QR của tôi' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Nhập username / số tài khoản' })).toBeNull();
  });
  // P23c: no in-app permission page; the system dialog is asked for and the scanner view stays.
  it('asks for the camera with the system dialog and keeps the scanner view', async () => {
    mockPermission.current = { granted: false, canAskAgain: true };
    await renderScreen(<ScanScreen />);
    expect(await screen.findByText('Quét mã QR')).toBeTruthy();
    await waitFor(() => expect(mockRequest).toHaveBeenCalledTimes(1));
    expect(screen.queryByText('Cho phép dùng camera')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Cho phép camera' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Tải ảnh QR' })).toBeTruthy();
    expect(screen.getByLabelText('Khung quét')).toBeTruthy();
  });
  it('points to Settings inside the scanner when the camera was refused for good', async () => {
    mockPermission.current = { granted: false, canAskAgain: false };
    await renderScreen(<ScanScreen />);
    expect(await screen.findByText('Chưa có quyền camera. Mở Cài đặt để quét, hoặc tải ảnh QR lên.')).toBeTruthy();
    expect(mockRequest).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: 'Tải ảnh QR' })).toBeTruthy();
  });
});
