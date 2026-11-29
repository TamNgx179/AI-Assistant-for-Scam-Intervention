import { ApiError } from '@/api/errors';
import type { BehaviourEvent } from '@/api/transferTypes';

import { BehaviourCollector } from '../BehaviourCollector';

function port() {
  const batches: { id: string; seq: number; events: BehaviourEvent[] }[] = [];
  const replies: (() => unknown)[] = [];
  let opened = 0;
  const value = {
    batches,
    replies,
    opened: () => opened,
    openBehaviour: jest.fn(async () => {
      opened += 1;
      return { sessionId: 's-' + opened, expiresAt: new Date(Date.now() + 600_000).toISOString() };
    }),
    signals: jest.fn(async (id: string, seq: number, events: BehaviourEvent[]) => {
      batches.push({ id, seq, events: [...events] });
      const reply = replies.shift();
      return (reply ? reply() : { accepted: true, risk: { level: 'LOW', interrupt: false } }) as never;
    }),
  };
  return value;
}

describe('behaviour collector', () => {
  // AC-5
  it('sends bounded numeric batches with increasing seq and no field contents', async () => {
    const p = port();
    const collector = new BehaviourCollector(p as never);
    collector.add('amount_edit', { count: 1, typed_text: 5, 'Bad-Key': 1, huge: 1e12 } as never);
    collector.add('field_paste', { count: 1 });
    await collector.flush();

    expect(p.batches[0].seq).toBe(1);
    expect(p.batches[0].events.map((e) => e.type)).toEqual(['screen_view', 'amount_edit', 'field_paste']);
    expect(p.batches[0].events[1].values).toEqual({ count: 1, typed_text: 5 });
    expect(JSON.stringify(p.batches)).not.toMatch(/9876543210|135792/);

    collector.add('confirm_tap');
    await collector.flush();
    expect(p.batches.map((b) => b.seq)).toEqual([1, 2]);
    expect(collector.snapshot()).toMatchObject({ sessionId: 's-1', signals: { accountPasted: true, confirmAttempts: 1 } });
  });

  // AC-5
  it('keeps at most 100 events and 50 per batch', async () => {
    const p = port();
    const collector = new BehaviourCollector(p as never);
    for (let i = 0; i < 150; i += 1) collector.add('amount_edit', { count: i });
    await collector.flush();
    expect(p.batches[0].events).toHaveLength(50);
    expect(p.batches[0].events[0].values).toEqual({ count: 50 });
  });

  // EC-3
  it('retries a failed batch with the same seq and events', async () => {
    const p = port();
    const risk = jest.fn();
    const collector = new BehaviourCollector(p as never, risk);
    p.replies.push(() => {
      throw new ApiError(0, 'NETWORK');
    });
    await collector.flush();
    expect(collector.risk.level).toBe('UNKNOWN');
    collector.add('confirm_tap');
    await collector.flush();

    expect(p.batches.map((b) => b.seq)).toEqual([1, 1]);
    expect(p.batches[1].events).toEqual(p.batches[0].events);
    expect(risk).toHaveBeenLastCalledWith({ level: 'LOW', interrupt: false });
  });

  // EC-3
  it('opens a new session when the server forgot the old one', async () => {
    const p = port();
    const collector = new BehaviourCollector(p as never);
    p.replies.push(() => {
      throw new ApiError(404, 'SESSION_NOT_FOUND');
    });
    await collector.flush();
    await collector.flush();
    expect(p.batches.map((b) => [b.id, b.seq])).toEqual([
      ['s-1', 1],
      ['s-2', 1],
    ]);
  });

  // AC-11
  it('stops sending after it is disposed', async () => {
    const p = port();
    const collector = new BehaviourCollector(p as never);
    collector.dispose();
    collector.add('confirm_tap');
    await collector.flush();
    expect(p.signals).not.toHaveBeenCalled();
  });
});
