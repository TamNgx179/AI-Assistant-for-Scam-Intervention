import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import type { Me, Payee } from '@/api/types';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';

export function useMe() {
  return useQuery({
    queryKey: ['me'],
    queryFn: async () => {
      const me = await fd.me();
      useSession.getState().set({ me });
      return me;
    },
    initialData: () => useSession.getState().me ?? undefined,
  });
}

export function usePayees() {
  return useQuery({ queryKey: ['payees'], queryFn: fd.payees });
}

export function useAddPayee() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ recipient, nickname }: { recipient: string; nickname?: string }) => fd.addPayee(recipient, nickname),
    onSuccess: (payee) => client.setQueryData<Payee[]>(['payees'], (list) => (list ? [payee, ...list] : list)),
  });
}

export function useRemovePayee() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => fd.removePayee(id),
    onSuccess: (_, id) => client.setQueryData<Payee[]>(['payees'], (list) => list?.filter((payee) => payee.id !== id)),
  });
}

/** Keeps the cached profile and the session store in step after a profile change. */
function useSaveMe() {
  const client = useQueryClient();
  return (me: Me) => {
    client.setQueryData(['me'], me);
    useSession.getState().set({ me });
  };
}

export function useSetUsername() {
  const save = useSaveMe();
  return useMutation({ mutationFn: (username: string) => fd.setUsername(username), onSuccess: save });
}

export function useSetAvatar() {
  const save = useSaveMe();
  return useMutation({ mutationFn: (imageBase64: string) => fd.setAvatar(imageBase64), onSuccess: save });
}

export function useRemoveAvatar() {
  const client = useQueryClient();
  const save = useSaveMe();
  return useMutation({
    mutationFn: () => fd.removeAvatar(),
    onSuccess: () => {
      const me = client.getQueryData<Me>(['me']);
      if (me) save({ ...me, avatarUrl: null });
    },
  });
}
