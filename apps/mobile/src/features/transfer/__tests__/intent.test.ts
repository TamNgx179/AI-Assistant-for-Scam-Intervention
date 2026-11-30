import * as SecureStore from 'expo-secure-store';

import { clearIntent, newIntent, pendingIntent, saveIntent } from '../intent';

const secure = (SecureStore as unknown as { __store: Map<string, string> }).__store;
const signals = { msFromOpenToConfirm: 9000, accountPasted: false, backgroundCount: 0, confirmAttempts: 1 };
const make = (note = 'tiền nhà') => newIntent({ owner: 'u-1', recipient: '9876543210', amountMinor: 200_000, note, signals });

beforeEach(() => {
  secure.clear();
  jest.restoreAllMocks();
});

describe('pending transfer intent', () => {
  // AC-4
  it('keeps the same idempotency key across a restart until it is cleared', async () => {
    const intent = make();
    expect(intent.key).toMatch(/^[0-9a-f-]{36}$/);
    await saveIntent(intent);

    expect(await pendingIntent('u-1')).toEqual(intent);
    expect(await pendingIntent('u-2')).toBeNull();
    expect([...secure.values()].join()).not.toMatch(/pin|password|token/i);

    await clearIntent('u-1');
    expect(await pendingIntent('u-1')).toBeNull();
  });

  // EC-1
  it('refuses to keep an oversized intent instead of sending without recovery', async () => {
    await expect(saveIntent({ ...make(), note: 'ệ'.repeat(140), recipient: 'x'.repeat(2000) })).rejects.toMatchObject({ code: 'RECOVERY_UNAVAILABLE' });
    expect(secure.size).toBe(0);
  });

  // EC-1
  it('reports storage that cannot be written', async () => {
    jest.spyOn(SecureStore, 'setItemAsync').mockRejectedValueOnce(new Error('keystore locked'));
    await expect(saveIntent(make())).rejects.toMatchObject({ code: 'RECOVERY_UNAVAILABLE' });
  });

  // EC-1
  it('treats a corrupt or foreign stored intent as unavailable, never as a new transfer', async () => {
    secure.set('fd.pending.u-1', '{not json');
    await expect(pendingIntent('u-1')).rejects.toMatchObject({ code: 'RECOVERY_UNAVAILABLE' });

    secure.set('fd.pending.u-1', JSON.stringify({ ...make(), owner: 'u-2' }));
    await expect(pendingIntent('u-1')).rejects.toMatchObject({ code: 'RECOVERY_UNAVAILABLE' });

    secure.set('fd.pending.u-1', JSON.stringify({ ...make(), signals: { ...signals, confirmAttempts: 999 } }));
    await expect(pendingIntent('u-1')).rejects.toMatchObject({ code: 'RECOVERY_UNAVAILABLE' });
  });
});
