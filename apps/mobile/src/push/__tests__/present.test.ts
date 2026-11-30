import * as Notifications from 'expo-notifications';
import { Platform } from 'react-native';

import { CHANNEL_ID, presentPush, setActiveConversation } from '../present';

const schedule = Notifications.scheduleNotificationAsync as jest.Mock;
const os = Platform.OS;

beforeEach(() => schedule.mockClear());
afterEach(() => {
  Platform.OS = os;
});

describe('present push', () => {
  // AC-10: Android pushes are data-only; the app draws them with the data so a tap can open the transfer.
  it('shows a data-only Android push on the transfers channel with its data and event id', async () => {
    Platform.OS = 'android';
    const data = { type: 'TRANSFER_EXPIRED', eventId: 'e-1', transferId: '3f1c2a4e-8b7d-4c3a-9e2f-1a2b3c4d5e6f', title: 'Lệnh chuyển đã hết hạn', message: 'Tiền chưa được chuyển.', channelId: 'transfers' };

    await presentPush({ messageId: 'm-1', data });

    expect(schedule).toHaveBeenCalledWith({
      identifier: 'e-1',
      content: { title: 'Lệnh chuyển đã hết hạn', body: 'Tiền chưa được chuyển.', data },
      trigger: { channelId: CHANNEL_ID },
    });
  });

  it('falls back to the notification part and ignores a push without a title', async () => {
    await presentPush({ messageId: 'm-2', notification: { title: 'Thông báo thử', body: 'ok' } });
    await presentPush({ messageId: 'm-3', data: { type: 'X' } });

    expect(schedule).toHaveBeenCalledTimes(1);
    expect(schedule.mock.calls[0][0]).toMatchObject({ identifier: 'm-2', content: { title: 'Thông báo thử', body: 'ok' }, trigger: null });
  });

  // P18: no notice for the chat already on screen
  it('skips a chat notice for the conversation being viewed', async () => {
    setActiveConversation('c-1');
    await presentPush({ data: { title: 'Tin nhắn mới', message: 'x', conversationId: 'c-1' } });
    await presentPush({ data: { title: 'Tin nhắn mới', message: 'x', conversationId: 'c-2', eventId: 'e-2' } });
    setActiveConversation(null);
    expect(schedule).toHaveBeenCalledTimes(1);
    expect(schedule.mock.calls[0][0].content.data.conversationId).toBe('c-2');
  });
});
