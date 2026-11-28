import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';

import type { FeatureKey } from '@/api/types';
import { fd } from '@/session/session';

import { onFeatureDisabled } from './events';

export const FEATURES_KEY = ['features'] as const;

/**
 * Which mobile features are on. Read from the public GET /v1/features, kept 30 s and reloaded when
 * the app comes back to the foreground or the server answers FEATURE_DISABLED. Until the list
 * arrives (or if it cannot be read) every feature counts as on: the server still refuses a
 * switched-off feature, so this only decides what the app shows.
 */
export function useFeatures() {
  const client = useQueryClient();
  const { data } = useQuery({
    queryKey: FEATURES_KEY,
    queryFn: async () => (await fd.features()).features,
    staleTime: 30_000,
    retry: false,
  });

  useEffect(() => onFeatureDisabled(() => void client.invalidateQueries({ queryKey: FEATURES_KEY })), [client]);

  return { isOn: (key: FeatureKey) => data?.[key] !== false };
}
