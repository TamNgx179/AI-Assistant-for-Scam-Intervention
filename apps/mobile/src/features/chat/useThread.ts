import { useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useFocusEffect } from 'expo-router';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AppState } from 'react-native';

import type { ChatMessage, Conversation } from '@/api/chatTypes';
import { messageFor } from '@/api/messages';
import { sessionEpoch } from '@/session/epoch';
import { setActiveConversation } from '@/push/present';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';

import { CONVERSATIONS_KEY } from './chatUi';

export const POLL_MS = 3000;

/** A message being sent; failed ones keep their client id so a retry cannot duplicate. */
export interface Pending {
  clientMessageId: string;
  kind: 'TEXT' | 'IMAGE';
  text?: string;
  imageBase64?: string;
  localUri?: string;
  status: 'sending' | 'failed';
  error?: string;
  createdAt: string;
}

/**
 * Thread state (P18): the latest page on open, then only newer messages every {@link POLL_MS} while
 * the screen is focused and the app active, older pages on demand. Sends are idempotent by client
 * message id; the read mark follows the newest message seen. Replies from an older session epoch
 * (sign-out, account switch) are dropped.
 */
export function useThread(conversationId: string | undefined) {
  const owner = useSession((s) => s.me?.id);
  const client = useQueryClient();
  const [messages, setMessages] = useState<Map<number, ChatMessage>>(new Map());
  const [pending, setPending] = useState<Pending[]>([]);
  const [hasOlder, setHasOlder] = useState(false);
  const [peerReadSeq, setPeerReadSeq] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [focused, setFocused] = useState(false);
  // Unknown at startup counts as active; only background / inactive pause polling.
  const [active, setActive] = useState(AppState.currentState !== 'background' && AppState.currentState !== 'inactive');
  const read = useRef(0);
  const loadingOlder = useRef(false);

  const conversation = useQuery({
    queryKey: ['conversation', owner, conversationId],
    queryFn: ({ signal }) => fd.conversation(conversationId!, signal),
    enabled: !!owner && !!conversationId,
    refetchInterval: focused && active ? 15_000 : false,
  });

  const merge = useCallback((items: ChatMessage[]) => {
    if (items.length === 0) return;
    setMessages((current) => {
      const next = new Map(current);
      items.forEach((m) => next.set(m.seq, m));
      return next;
    });
    const sent = new Set(items.map((m) => m.clientMessageId).filter(Boolean));
    if (sent.size) setPending((list) => list.filter((p) => !sent.has(p.clientMessageId)));
  }, []);

  const maxSeq = useMemo(() => Math.max(0, ...messages.keys()), [messages]);
  const minSeq = useMemo(() => (messages.size ? Math.min(...messages.keys()) : 0), [messages]);

  // First page.
  useEffect(() => {
    if (!owner || !conversationId) return;
    const epoch = sessionEpoch();
    let alive = true;
    setLoading(true);
    fd.messages(conversationId, {})
      .then((page) => {
        if (!alive || epoch !== sessionEpoch()) return;
        merge(page.items);
        setHasOlder(page.hasOlder);
        setPeerReadSeq(page.peerReadSeq);
        setError('');
      })
      .catch((cause) => alive && setError(messageFor(cause)))
      .finally(() => alive && setLoading(false));
    return () => {
      alive = false;
    };
  }, [owner, conversationId, merge]);

  useFocusEffect(useCallback(() => {
    setFocused(true);
    setActiveConversation(conversationId ?? null);
    const sub = AppState.addEventListener('change', (state) => setActive(state === 'active'));
    return () => {
      setFocused(false);
      setActiveConversation(null);
      sub.remove();
    };
  }, [conversationId]));

  // Poll newer messages only while someone is looking at the thread.
  const latest = useRef(0);
  latest.current = maxSeq;
  useEffect(() => {
    if (!focused || !active || !owner || !conversationId || loading) return;
    const epoch = sessionEpoch();
    const tick = async () => {
      try {
        const page = await fd.messages(conversationId, { after: latest.current });
        if (epoch !== sessionEpoch()) return;
        merge(page.items);
        setPeerReadSeq(page.peerReadSeq);
      } catch {
        /* the next tick retries; a lasting failure shows on refresh */
      }
    };
    const timer = setInterval(() => void tick(), POLL_MS);
    return () => clearInterval(timer);
  }, [focused, active, owner, conversationId, loading, merge]);

  // Read mark follows the newest message while the thread is visible.
  useEffect(() => {
    if (!focused || !active || !conversationId || maxSeq <= read.current) return;
    const mine = conversation.data?.myReadSeq ?? 0;
    read.current = maxSeq;
    if (maxSeq <= mine) return;
    void fd.readChat(conversationId, maxSeq)
      .then(() => client.invalidateQueries({ queryKey: [CONVERSATIONS_KEY] }))
      .catch(() => {
        read.current = 0;
      });
  }, [focused, active, conversationId, maxSeq, conversation.data?.myReadSeq, client]);

  const loadOlder = useCallback(async () => {
    if (!conversationId || !hasOlder || loadingOlder.current || minSeq <= 1) return;
    loadingOlder.current = true;
    try {
      const page = await fd.messages(conversationId, { before: minSeq });
      merge(page.items);
      setHasOlder(page.hasOlder);
    } catch (cause) {
      setError(messageFor(cause));
    } finally {
      loadingOlder.current = false;
    }
  }, [conversationId, hasOlder, minSeq, merge]);

  const dispatch = useCallback(async (item: Pending) => {
    if (!conversationId) return;
    const epoch = sessionEpoch();
    setPending((list) => list.map((p) => (p.clientMessageId === item.clientMessageId ? { ...p, status: 'sending', error: undefined } : p)));
    try {
      const sent = await fd.sendMessage(conversationId, {
        clientMessageId: item.clientMessageId,
        kind: item.kind,
        ...(item.kind === 'TEXT' ? { text: item.text } : { imageBase64: item.imageBase64 }),
      });
      if (epoch !== sessionEpoch()) return;
      merge([sent]);
      void client.invalidateQueries({ queryKey: [CONVERSATIONS_KEY] });
    } catch (cause) {
      if (epoch !== sessionEpoch()) return;
      setPending((list) => list.map((p) => (p.clientMessageId === item.clientMessageId
        ? { ...p, status: 'failed', error: messageFor(cause) } : p)));
      void conversation.refetch();
    }
  }, [conversationId, merge, client, conversation]);

  const send = useCallback((input: { text?: string; imageBase64?: string; localUri?: string }) => {
    const item: Pending = {
      clientMessageId: Crypto.randomUUID(),
      kind: input.text != null ? 'TEXT' : 'IMAGE',
      text: input.text,
      imageBase64: input.imageBase64,
      localUri: input.localUri,
      status: 'sending',
      createdAt: new Date().toISOString(),
    };
    setPending((list) => [...list, item]);
    void dispatch(item);
  }, [dispatch]);

  const retry = useCallback((clientMessageId: string) => {
    const item = pending.find((p) => p.clientMessageId === clientMessageId);
    if (item) void dispatch(item);
  }, [pending, dispatch]);

  return {
    conversation: conversation.data as Conversation | undefined,
    refetchConversation: () => conversation.refetch(),
    setConversation: (value: Conversation) => client.setQueryData(['conversation', owner, conversationId], value),
    messages: [...messages.values()],
    pending,
    hasOlder,
    peerReadSeq,
    loading,
    error,
    focused: focused && active,
    loadOlder,
    send,
    retry,
  };
}
