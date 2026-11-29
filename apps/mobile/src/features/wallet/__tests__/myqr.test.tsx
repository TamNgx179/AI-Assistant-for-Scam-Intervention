import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as MediaLibrary from 'expo-media-library';

import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { MyQrScreen } from '../MyQrScreen';

jest.mock('react-native-qrcode-svg', () => {
  const React = require('react');
  // The real QR renders through react-native-svg; the test stands in its toDataURL.
  return ({ getRef }: { getRef?: (ref: unknown) => void }) => {
    React.useEffect(() => getRef?.({ toDataURL: (callback: (value: string) => void) => callback('cXI=') }), [getRef]);
    return null;
  };
});

beforeEach(() => {
  (MediaLibrary.Asset.create as jest.Mock).mockClear();
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
  fakeServer().install().on('GET', '/v1/me', { status: 200, body: me() });
});

describe('my QR', () => {
  // MoMo-style "Tải về máy" replaces sharing the account number as text
  it('saves the QR picture to the photo library with write-only access', async () => {
    await renderScreen(<MyQrScreen />);
    expect(screen.queryByRole('button', { name: 'Chia sẻ số tài khoản' })).toBeNull();

    await fireEvent.press(screen.getByRole('button', { name: 'Tải về máy' }));

    await waitFor(() => expect(MediaLibrary.Asset.create).toHaveBeenCalledWith('file:///cache/secure-shark-qr-1234567890.png'));
    expect(MediaLibrary.requestPermissionsAsync).toHaveBeenCalledWith(true, ['photo']);
  });

  it('saves nothing when the permission is refused', async () => {
    (MediaLibrary.requestPermissionsAsync as jest.Mock).mockResolvedValueOnce({ granted: false });
    await renderScreen(<MyQrScreen />);
    await fireEvent.press(screen.getByRole('button', { name: 'Tải về máy' }));
    await waitFor(() => expect(MediaLibrary.requestPermissionsAsync).toHaveBeenCalled());
    expect(MediaLibrary.Asset.create).not.toHaveBeenCalled();
  });
});
