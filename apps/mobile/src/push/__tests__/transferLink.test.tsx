import { act, render, waitFor } from '@testing-library/react-native';
import * as Messaging from '@react-native-firebase/messaging';
import * as Notifications from 'expo-notifications';
import * as Router from 'expo-router';

import { useSession } from '@/session/store';
import { me } from '@/test/fakeServer';

import { TransferNotifications } from '../TransferNotifications';
import { pushTarget, transferIdFrom, validTransferId } from '../transferLink';

const ID = '3f1c2a4e-8b7d-4c3a-9e2f-1a2b3c4d5e6f';
const OTHER = '9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d';
const open = (id: string) => ({ pathname: '/transfers/[id]', params: { id } });

type Tap = (response: unknown) => void;
let tap: Tap = () => undefined;
let opened: (message: unknown) => void = () => undefined;
const foreground = (data: unknown, identifier = 'n-' + Math.random()) =>
  act(() => tap({ notification: { request: { identifier, content: { data } } } }));

beforeEach(() => {
  (Router.router.push as jest.Mock).mockClear();
  (Notifications.addNotificationResponseReceivedListener as jest.Mock).mockImplementation((listener: Tap) => {
    tap = listener;
    return { remove: jest.fn() };
  });
  (Messaging.onNotificationOpenedApp as jest.Mock).mockImplementation((_m: unknown, listener: (m: unknown) => void) => {
    opened = listener;
    return jest.fn();
  });
  (Messaging.getInitialNotification as jest.Mock).mockResolvedValue(null);
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('transfer link', () => {
  // EC-6
  it('accepts only a UUID transferId from the push data', () => {
    expect(transferIdFrom({ transferId: ID, type: 'TRANSFER_HELD' })).toBe(ID);
    expect(transferIdFrom({ transferId: '../v1/admin' })).toBeNull();
    expect(transferIdFrom({ url: 'https://evil.test/' + ID })).toBeNull();
    expect(transferIdFrom(null)).toBeNull();
    expect(validTransferId(ID.toUpperCase())).toBe(true);
  });
});

describe('notification taps', () => {
  // AC-10
  it('opens the transfer from a foreground or background tap, once per notification', async () => {
    await render(<TransferNotifications />);
    await foreground({ transferId: ID }, 'n-1');
    await waitFor(() => expect(Router.router.push).toHaveBeenCalledTimes(1));
    await foreground({ transferId: ID }, 'n-1');
    await act(() => opened({ messageId: 'm-2', data: { transferId: OTHER } }));

    await waitFor(() => expect(Router.router.push).toHaveBeenCalledTimes(2));
    expect((Router.router.push as jest.Mock).mock.calls.map((call) => call[0])).toEqual([open(ID), open(OTHER)]);
  });

  // AC-10 cold start
  it('opens the transfer that launched the app', async () => {
    (Messaging.getInitialNotification as jest.Mock).mockResolvedValue({ messageId: 'm-1', data: { transferId: ID } });
    await render(<TransferNotifications />);
    await waitFor(() => expect(Router.router.push).toHaveBeenCalledWith(open(ID)));
  });

  // AC-10 gate
  it('waits for the PIN gate and opens the transfer once signed in', async () => {
    useSession.setState({ status: 'needsPin' });
    await render(<TransferNotifications />);
    await foreground({ transferId: ID });
    expect(Router.router.push).not.toHaveBeenCalled();

    await act(() => useSession.setState({ status: 'signedIn' }));
    await waitFor(() => expect(Router.router.push).toHaveBeenCalledWith(open(ID)));
  });

  // EC-6
  it('ignores malformed ids and drops a pending tap when the account changes', async () => {
    useSession.setState({ status: 'booting' });
    await render(<TransferNotifications />);
    await foreground({ transferId: 'not-a-uuid' });
    await foreground({ transferId: ID });

    await act(() => useSession.setState({ status: 'signedIn', me: me({ id: 'u-2' }) as never }));
    await act(() => new Promise((resolve) => setTimeout(resolve, 400)));
    expect(Router.router.push).not.toHaveBeenCalled();
  });

  // EC-6
  it('does not navigate if the session ends before the deferred navigation runs', async () => {
    await render(<TransferNotifications />);
    await foreground({ transferId: ID });
    await act(() => useSession.setState({ status: 'signedOut', me: null }));
    await act(() => new Promise((resolve) => setTimeout(resolve, 400)));
    expect(Router.router.push).not.toHaveBeenCalled();
  });

  // P18: a chat notice opens its conversation, after the same gates
  it('opens the conversation of a chat notice and ignores a malformed id', async () => {
    expect(pushTarget({ conversationId: OTHER, type: 'CHAT_MESSAGE' })).toEqual({ kind: 'chat', id: OTHER });
    expect(pushTarget({ conversationId: 'nope' })).toBeNull();
    await render(<TransferNotifications />);
    await foreground({ conversationId: OTHER, type: 'CHAT_MESSAGE' }, 'chat-1');
    await waitFor(() => expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/chat/[id]', params: { id: OTHER } }));
  });
});
