import { useQuery } from '@tanstack/react-query';
import { Image, StyleSheet, View } from 'react-native';

import { fd } from '@/session/session';
import { useSession } from '@/session/store';

import { initials } from './format';
import { Text } from './Text';
import { colors } from './theme';

const tones = [
  [colors.primarySoft, colors.primary],
  [colors.accentSoft, colors.accentInk],
  [colors.violetSoft, colors.violet],
  [colors.tealSoft, colors.teal],
  [colors.successSoft, colors.success],
] as const;

/** "lan_anh.2920" → "lan anh 2920", so a username gives two initials like a name does. */
const label = (name: string) => name.replace(/^@/, '').replace(/[._]+/g, ' ');

function toDataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error ?? new Error('avatar read failed'));
    reader.readAsDataURL(blob);
  });
}

/**
 * Loads an avatar through the API client, so it carries the session token and shares its refresh
 * (Android's Image does not send custom headers). The URL changes with every upload (`?v=`), so a
 * loaded picture never goes stale.
 */
function useAvatarPhoto(uri: string | null | undefined) {
  const signedIn = useSession((state) => !!state.accessToken);
  const { data } = useQuery({
    queryKey: ['avatar', uri],
    queryFn: async () => toDataUrl(await fd.avatar(uri as string)),
    enabled: !!uri && signedIn,
    staleTime: Infinity,
    gcTime: 30 * 60 * 1000,
    retry: false,
  });
  return uri ? data : undefined;
}

/**
 * The person's photo when they have one, otherwise initials on a tint chosen from the name, so the
 * same person always gets the same colour. Initials also show while the photo loads or if it fails.
 */
export function Avatar({ name, uri, size = 44 }: { name: string; uri?: string | null; size?: number }) {
  const photo = useAvatarPhoto(uri);
  let hash = 0;
  for (const char of name) hash = (hash * 31 + char.charCodeAt(0)) | 0;
  const [bg, fg] = tones[Math.abs(hash) % tones.length];
  const circle = { width: size, height: size, borderRadius: size / 2 };
  return (
    <View accessible={false} importantForAccessibility="no-hide-descendants" style={[styles.circle, circle, { backgroundColor: bg }]}>
      {photo ? (
        <Image source={{ uri: photo }} style={circle} accessible={false} />
      ) : (
        <Text variant="bodyStrong" color={fg} style={{ fontSize: size * 0.36, lineHeight: size * 0.5 }}>
          {initials(label(name))}
        </Text>
      )}
    </View>
  );
}

const styles = StyleSheet.create({ circle: { alignItems: 'center', justifyContent: 'center', overflow: 'hidden' } });
