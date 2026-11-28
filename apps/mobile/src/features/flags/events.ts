/**
 * The API client reports a FEATURE_DISABLED answer here; mounted useFeatures() hooks listen and
 * reload the flags. Kept free of imports so the session module can use it without a cycle.
 */
const listeners = new Set<() => void>();

export function onFeatureDisabled(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function reportFeatureDisabled() {
  listeners.forEach((listener) => listener());
}
