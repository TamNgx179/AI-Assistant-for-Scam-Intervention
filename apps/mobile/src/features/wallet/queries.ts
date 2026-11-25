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

export function useUpdateName() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (displayName: string) => fd.updateProfile(displayName),
    onSuccess: (me: Me) => {
      client.setQueryData(['me'], me);
      useSession.getState().set({ me });
    },
  });
}
