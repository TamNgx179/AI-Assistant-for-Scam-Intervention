import { type InfiniteData, useInfiniteQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useState } from 'react';

import type { AssistantExchange, AssistantMessage, AssistantPage } from '@/api/assistantTypes';
import { messageFor } from '@/api/messages';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';

export const ASSISTANT_KEY = 'assistant';

/** A question waiting for its answer; a failed one keeps its client id so a retry cannot duplicate. */
export interface PendingQuestion {
  clientMessageId: string;
  text: string;
  status: 'sending' | 'failed';
  error?: string;
  createdAt: string;
}

type Pages = InfiniteData<AssistantPage, number | undefined>;

/** Adds a stored question and answer to the newest page unless it is already there. */
function withExchange(data: Pages | undefined, exchange: AssistantExchange): Pages {
  const pages = data?.pages.length ? data.pages : [{ items: [], hasOlder: false }];
  const [newest, ...older] = pages;
  const known = new Set(pages.flatMap((page) => page.items.map((item) => item.id)));
  const added = [exchange.question, exchange.answer].filter((item) => !known.has(item.id));
  return { pages: [{ ...newest, items: [...newest.items, ...added] }, ...older], pageParams: data?.pageParams ?? [undefined] };
}

/**
 * The caller's assistant chat (P19): stored history (newest page first, older on demand), questions
 * shown at once while waiting for the answer, retry with the same client id, delete all.
 */
export function useAssistant(enabled: boolean) {
  const owner = useSession((s) => s.me?.id);
  const client = useQueryClient();
  const key = [ASSISTANT_KEY, owner];
  const [pending, setPending] = useState<PendingQuestion[]>([]);

  const query = useInfiniteQuery({
    queryKey: key,
    initialPageParam: undefined as number | undefined,
    queryFn: ({ pageParam, signal }) => fd.assistantHistory(pageParam, signal),
    getNextPageParam: (last) => (last.hasOlder && last.items.length ? last.items[0].seq : undefined),
    enabled: !!owner && enabled,
  });

  // Oldest first.
  const messages: AssistantMessage[] = (query.data?.pages ?? []).slice().reverse().flatMap((page) => page.items);

  const run = async (question: PendingQuestion) => {
    setPending((list) => list.map((p) => (p.clientMessageId === question.clientMessageId ? { ...p, status: 'sending', error: undefined } : p)));
    try {
      const exchange = await fd.askAssistant({ clientMessageId: question.clientMessageId, text: question.text });
      client.setQueryData<Pages>(key, (data) => withExchange(data, exchange));
      setPending((list) => list.filter((p) => p.clientMessageId !== question.clientMessageId));
    } catch (cause) {
      setPending((list) => list.map((p) => (p.clientMessageId === question.clientMessageId
        ? { ...p, status: 'failed', error: messageFor(cause) } : p)));
    }
  };

  const ask = (text: string) => {
    const question: PendingQuestion = {
      clientMessageId: Crypto.randomUUID(),
      text,
      status: 'sending',
      createdAt: new Date().toISOString(),
    };
    setPending((list) => [...list, question]);
    void run(question);
  };

  const retry = (clientMessageId: string) => {
    const question = pending.find((p) => p.clientMessageId === clientMessageId);
    if (question) void run(question);
  };

  const clear = async () => {
    await fd.clearAssistant();
    setPending([]);
    client.setQueryData<Pages>(key, { pages: [{ items: [], hasOlder: false }], pageParams: [undefined] });
  };

  const loadOlder = async () => {
    if (query.hasNextPage && !query.isFetchingNextPage) await query.fetchNextPage();
  };

  return {
    messages,
    pending,
    waiting: pending.some((p) => p.status === 'sending'),
    loading: query.isPending && enabled,
    error: query.isError ? messageFor(query.error) : null,
    ask,
    retry,
    clear,
    loadOlder,
  };
}
