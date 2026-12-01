import { useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useEffect, useRef, useState } from 'react';

import { ApiError } from '@/api/errors';
import { messageFor } from '@/api/messages';
import { sessionEpoch } from '@/session/epoch';
import { fd } from '@/session/session';

import type { BehaviourCollector } from './BehaviourCollector';
import { useTransferDraft } from './draft';
import { clearFlow } from './flow';
import { clearIntent, newIntent, pendingIntent, saveIntent } from './intent';

/** Server refusals that prove no transfer was created, so the saved recovery copy can go. */
const DEFINITIVE = ['INSUFFICIENT_BALANCE', 'AMOUNT_OUT_OF_RANGE', 'RECIPIENT_UNAVAILABLE', 'ACCOUNT_NOT_FOUND'];

/**
 * Sends the drafted transfer with a PIN. The intent (idempotency key and the fields that define the
 * transfer) is stored before dispatch and reused on every retry, so an uncertain send never becomes a
 * second transfer; replies from an older session epoch are ignored. On success it opens the receipt.
 */
export function useSendTransfer(owner: string | undefined, collector: BehaviourCollector | null) {
  const draft = useTransferDraft();
  const queryClient = useQueryClient();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const lock = useRef(false);
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  const send = async (pin: string): Promise<boolean> => {
    if (lock.current || pin.length !== 6 || !owner || owner !== draft.owner) return false;
    lock.current = true;
    setBusy(true);
    setError('');
    const epoch = sessionEpoch();
    let dispatched = false;
    try {
      let intent = draft.intent ?? (await pendingIntent(owner));
      if (!intent) {
        if (!draft.recipient || !draft.signals) throw new ApiError(400, 'VALIDATION_FAILED');
        collector?.add('confirm_tap');
        await Promise.race([collector?.flush(), new Promise((resolve) => setTimeout(resolve, 1200))]);
        if (epoch !== sessionEpoch()) return false;
        const snapshot = collector?.snapshot();
        intent = newIntent({
          owner,
          recipient: draft.recipient.accountNumber,
          amountMinor: Number(draft.amount),
          note: draft.note,
          signals: snapshot?.signals ?? draft.signals,
          sessionId: snapshot?.sessionId ?? draft.sessionId,
        });
      }
      if (epoch !== sessionEpoch()) return false;
      await saveIntent(intent);
      if (epoch !== sessionEpoch()) return false;
      draft.set({ intent });
      dispatched = true;
      const result = await fd.createTransfer(intent, pin);
      if (epoch !== sessionEpoch()) return false;
      // If cleanup fails, keep the same intent rather than risking a new transfer.
      await clearIntent(owner);
      if (epoch !== sessionEpoch()) return false;
      draft.clear();
      clearFlow();
      queryClient.setQueryData(['transfer', owner, result.id], result);
      void queryClient.invalidateQueries({ queryKey: ['me'] });
      void queryClient.invalidateQueries({ queryKey: ['history'] });
      void queryClient.invalidateQueries({ queryKey: ['recent-recipients'] });
      // P18: the chat thread and per-pair history show this transfer right away.
      void queryClient.invalidateQueries({ queryKey: ['pair-transfers'] });
      void queryClient.invalidateQueries({ queryKey: ['pair-history'] });
      if (alive.current) {
        // Close the amount screen too, so Back from the receipt returns to where the transfer began
        // (wallet, recipient card or chat), not to an emptied amount form.
        if (router.canDismiss()) router.dismiss(1);
        // P21: a held transfer goes straight into the verification chat with the assistant.
        if (result.status === 'HELD' && result.direction === 'OUT') router.replace({ pathname: '/verify/[id]', params: { id: result.id } });
        else router.replace({ pathname: '/transfers/[id]', params: { id: result.id } });
      }
      return true;
    } catch (e) {
      if (epoch === sessionEpoch() && e instanceof ApiError && DEFINITIVE.includes(e.code)) {
        try {
          await clearIntent(owner);
          if (epoch === sessionEpoch()) draft.set({ intent: null });
        } catch {
          /* Keep recovery when storage is unavailable. */
        }
      }
      if (epoch === sessionEpoch() && alive.current) {
        const uncertain = dispatched && e instanceof ApiError && (e.isNetwork || e.status >= 500);
        setError(messageFor(e) + (uncertain ? ' Lệnh có thể đã được tiếp nhận. Giữ nguyên thông tin và kiểm tra lại.' : ''));
      }
      return false;
    } finally {
      lock.current = false;
      if (alive.current) setBusy(false);
    }
  };

  return { send, busy, error, setError };
}
