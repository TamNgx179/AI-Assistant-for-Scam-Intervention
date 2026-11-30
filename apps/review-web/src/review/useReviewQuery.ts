import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { ApiError } from '../api/client';
import { useSession } from '../session/session';

/** Private server data is scoped to the staff identity and cancelled when it becomes inactive. */
export function useReviewQuery<T>(key: readonly unknown[], read: (signal: AbortSignal) => Promise<T>, valid = true, allowPolling = true) {
  const session = useSession();
  const client = useQueryClient();
  const scope = session.user ? session.user.id + ':' + session.user.role : '';
  const [deniedScope, setDeniedScope] = useState<string | null>(null);
  const denied = deniedScope === scope && !!scope;
  const isStaff = session.status === 'signedIn' && (session.user?.role === 'ADMIN' || session.user?.role === 'REVIEWER');
  const query = useQuery({
    queryKey: ['review', scope, ...key],
    queryFn: async ({ signal }) => {
      try { return await read(signal); }
      catch (error) {
        if (error instanceof ApiError && error.status === 403) setDeniedScope(scope);
        throw error;
      }
    },
    enabled: valid && isStaff && !denied,
    retry: (count, error) => count < 1 && error instanceof ApiError && (error.status === 0 || error.status >= 500),
    refetchInterval: (state) => allowPolling && !(state.state.error instanceof ApiError && state.state.error.status >= 400 && state.state.error.status < 500) ? 15_000 : false,
    refetchIntervalInBackground: false,
    staleTime: 5_000,
  });
  useEffect(() => {
    if (!denied) return;
    void client.cancelQueries({ queryKey: ['review', scope] });
    client.removeQueries({ queryKey: ['review', scope] });
  }, [client, denied, scope]);
  return { ...query, data: denied ? undefined : query.data, denied: denied || !isStaff };
}
