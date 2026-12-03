import { usePathname } from 'expo-router';
import { Download, RefreshCw } from 'lucide-react-native';
import { useState } from 'react';
import { Linking, Modal, ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { Text } from '@/ui/Text';
import { colors, elevation, radius, space } from '@/ui/theme';

import type { LatestRelease } from './checkForUpdate';
import { useAppUpdate } from './useAppUpdate';

/** Screens where an optional update must wait: money or a PIN is in flight (spec rule 10). */
const BUSY_ROUTES = [/^\/transfer(\/|$)/, /^\/transfers\//, /^\/verify\//, /^\/create-pin/, /^\/pin-security/];

export function isBusyRoute(pathname: string | null | undefined): boolean {
  return !!pathname && BUSY_ROUTES.some((route) => route.test(pathname));
}

/** Mounted once in the root layout: the "Có bản mới" dialog and the forced-update screen. */
export function AppUpdate() {
  const { decision, dismiss } = useAppUpdate();
  const pathname = usePathname();
  if (decision.kind === 'required') return <ForcedUpdateScreen release={decision.release} />;
  if (decision.kind === 'optional' && !isBusyRoute(pathname)) {
    return <UpdateDialog release={decision.release} onLater={dismiss} />;
  }
  return null;
}

/** "1.0.0 (bản 6)": every merge raises the build number, the name only changes by hand. */
export function versionLabel(release: LatestRelease): string {
  return `${release.versionName} (bản ${release.versionCode})`;
}

function useOpenApk(url: string) {
  const [failed, setFailed] = useState(false);
  const open = () => {
    setFailed(false);
    Linking.openURL(url).catch(() => setFailed(true));
  };
  return { open, failed };
}

function DownloadHint({ failed, url }: { failed: boolean; url: string }) {
  if (!failed) return null;
  const page = url.replace(/\/app\/[^/]*$/, '/app');
  return (
    <Text variant="caption" color={colors.danger} center accessibilityLiveRegion="polite">
      Không mở được liên kết tải. Hãy mở {page} trong trình duyệt.
    </Text>
  );
}

function Notes({ notes }: { notes: string }) {
  if (!notes) return null;
  return (
    <View style={styles.notes}>
      <Text variant="label" color={colors.muted}>
        Có gì mới
      </Text>
      <Text variant="body">{notes}</Text>
    </View>
  );
}

export function UpdateDialog({ release, onLater }: { release: LatestRelease; onLater: () => void }) {
  const { open, failed } = useOpenApk(release.apkUrl);
  return (
    <Modal transparent animationType="fade" statusBarTranslucent onRequestClose={onLater}>
      <View style={styles.backdrop}>
        <Card raised={3} style={styles.dialog}>
          <View style={styles.badge}>
            <Download size={26} color={colors.primary} strokeWidth={2.2} />
          </View>
          <Text variant="heading" center accessibilityRole="header">
            Có bản mới {versionLabel(release)}
          </Text>
          <Text variant="body" color={colors.muted} center>
            Cập nhật để dùng phiên bản Secure Shark mới nhất. Dữ liệu và đăng nhập của bạn được giữ nguyên.
          </Text>
          <Notes notes={release.notes} />
          <DownloadHint failed={failed} url={release.apkUrl} />
          <View style={styles.actions}>
            <Button title="Cập nhật" onPress={open} icon={<Download size={18} color={colors.white} />} />
            <Button title="Để sau" kind="ghost" onPress={onLater} />
          </View>
        </Card>
      </View>
    </Modal>
  );
}

export function ForcedUpdateScreen({ release }: { release: LatestRelease }) {
  const { open, failed } = useOpenApk(release.apkUrl);
  return (
    // Back does nothing: this version is no longer supported (spec rule 8).
    <Modal animationType="fade" statusBarTranslucent onRequestClose={() => undefined}>
      <SafeAreaView style={styles.forced}>
        <ScrollView contentContainerStyle={styles.forcedContent}>
          <View style={[styles.badge, styles.badgeLarge]}>
            <RefreshCw size={36} color={colors.primary} strokeWidth={2.2} />
          </View>
          <Text variant="title" center accessibilityRole="header">
            Cần cập nhật ứng dụng
          </Text>
          <Text variant="body" color={colors.muted} center>
            Phiên bản bạn đang dùng không còn được hỗ trợ. Cập nhật lên bản {versionLabel(release)} để tiếp tục dùng Secure Shark.
          </Text>
          <Card raised={1} style={styles.forcedCard}>
            <Notes notes={release.notes} />
            <Text variant="caption" color={colors.muted}>
              Sau khi tải xong, mở tệp và chọn Cập nhật. Nếu trình duyệt hoặc Play Protect cảnh báo, chọn Vẫn tải xuống và Cài đặt mà không quét. Dữ liệu và đăng nhập của bạn được giữ nguyên.
            </Text>
          </Card>
          <DownloadHint failed={failed} url={release.apkUrl} />
          <Button title="Cập nhật" onPress={open} icon={<Download size={18} color={colors.white} />} />
        </ScrollView>
      </SafeAreaView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: {
    flex: 1,
    backgroundColor: 'rgba(7, 30, 92, 0.45)',
    justifyContent: 'center',
    padding: space.xxl,
  },
  dialog: { borderRadius: radius.xl, padding: space.xxl, gap: space.md, alignItems: 'stretch' },
  badge: {
    alignSelf: 'center',
    width: 56,
    height: 56,
    borderRadius: radius.pill,
    backgroundColor: colors.primarySoft,
    alignItems: 'center',
    justifyContent: 'center',
    ...elevation(1),
  },
  badgeLarge: { width: 84, height: 84, marginBottom: space.sm },
  notes: { backgroundColor: colors.background, borderRadius: radius.md, padding: space.md, gap: space.xs },
  actions: { gap: space.sm, marginTop: space.xs },
  forced: { flex: 1, backgroundColor: colors.background },
  forcedContent: { flexGrow: 1, justifyContent: 'center', padding: space.xxl, gap: space.lg },
  forcedCard: { borderRadius: radius.xl, gap: space.md },
});
