/**
 * New-version check against <API_URL>/app/latest.json (P23, docs/mobile-release.md). Pure
 * functions, so every case is tested without a device. Anything unexpected means "no update":
 * a broken or missing latest.json must never stop the app.
 */

export interface LatestRelease {
  versionCode: number;
  versionName: string;
  apkUrl: string;
  sha256: string;
  minSupportedVersionCode: number;
  notes: string;
  publishedAt: string;
}

export type UpdateDecision =
  | { kind: 'none' }
  | { kind: 'optional'; release: LatestRelease }
  | { kind: 'required'; release: LatestRelease };

export const NO_UPDATE: UpdateDecision = { kind: 'none' };

/** Minimum time between two checks, unless an update is required. */
export const CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000;
export const FETCH_TIMEOUT_MS = 10_000;

function origin(url: string): string | null {
  const match = /^(https?:\/\/[^/?#]+)/i.exec(url);
  return match ? match[1].toLowerCase() : null;
}

function isCount(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value >= 0;
}

/**
 * Validates the JSON. The APK must live under /app/ on the API's own host, so a tampered or
 * misconfigured file cannot send users to download an app from somewhere else.
 */
export function parseRelease(raw: unknown, apiUrl: string): LatestRelease | null {
  if (typeof raw !== 'object' || raw === null) return null;
  const value = raw as Record<string, unknown>;
  const { versionCode, versionName, apkUrl, sha256, minSupportedVersionCode, notes, publishedAt } = value;
  if (!isCount(versionCode) || versionCode < 1) return null;
  if (!isCount(minSupportedVersionCode)) return null;
  if (typeof versionName !== 'string' || versionName.length === 0 || versionName.length > 32) return null;
  if (typeof apkUrl !== 'string' || typeof sha256 !== 'string' || !/^[0-9a-f]{64}$/.test(sha256)) return null;
  const apiOrigin = origin(apiUrl);
  if (!apiOrigin || origin(apkUrl) !== apiOrigin || !apkUrl.slice(apiOrigin.length).startsWith('/app/')) return null;
  return {
    versionCode,
    versionName,
    apkUrl,
    sha256,
    minSupportedVersionCode,
    notes: typeof notes === 'string' ? notes.slice(0, 500) : '',
    publishedAt: typeof publishedAt === 'string' ? publishedAt : '',
  };
}

export function decide(installedVersionCode: number, release: LatestRelease | null): UpdateDecision {
  if (!release) return NO_UPDATE;
  if (installedVersionCode < release.minSupportedVersionCode) return { kind: 'required', release };
  if (installedVersionCode < release.versionCode) return { kind: 'optional', release };
  return NO_UPDATE;
}

/** True when a check is due: never checked, the interval passed, or the user is blocked. */
export function shouldCheck(now: number, lastCheckedAt: number | null, required: boolean): boolean {
  if (required || lastCheckedAt === null) return true;
  return now - lastCheckedAt >= CHECK_INTERVAL_MS;
}

/** Fetches and validates latest.json. Network errors, timeouts and bad JSON all give null. */
export async function fetchLatest(
  apiUrl: string,
  fetchImpl: typeof fetch = globalThis.fetch,
  timeoutMs: number = FETCH_TIMEOUT_MS,
): Promise<LatestRelease | null> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetchImpl(`${apiUrl}/app/latest.json`, {
      headers: { Accept: 'application/json' },
      signal: controller.signal,
    });
    if (!response.ok) return null;
    return parseRelease(await response.json(), apiUrl);
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}
