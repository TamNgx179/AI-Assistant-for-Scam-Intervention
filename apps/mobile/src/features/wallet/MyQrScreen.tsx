import * as Clipboard from 'expo-clipboard';
import { LinearGradient } from 'expo-linear-gradient';
import { router } from 'expo-router';
import { File, Paths } from 'expo-file-system';
import * as MediaLibrary from 'expo-media-library';
import { Copy, Download, X } from 'lucide-react-native';
import { useEffect, useRef, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, View, useWindowDimensions } from 'react-native';
import QRCode from 'react-native-qrcode-svg';
import Animated, { ZoomIn } from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { groupAccount } from '@/ui/format';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, elevation, heroGradient, minTouch, radius } from '@/ui/theme';

import { useMe } from './queries';
import { useSafetySignals, useSecureWindow } from '@/features/safety/SafetySignals';
import { SensitiveMask } from '@/features/safety/SensitiveMask';

/** The react-native-svg element behind the QR: renders itself to a base64 PNG. */
interface QrRef {
  toDataURL(callback: (base64: string) => void): void;
}

/** "My QR": the payload carries only this user's account number, so a scan resolves to exactly them. */
export function MyQrScreen() {
  const insets = useSafeAreaInsets();
  const { data: me } = useMe();
  const { sharing, markSensitive } = useSafetySignals();
  useSecureWindow();
  // P29 rule 72: opening the receive QR during a call is a score signal.
  useEffect(() => {
    markSensitive?.();
  }, [markSensitive]);
  const { width, height } = useWindowDimensions();
  // Fits a 360×640 dp phone with the share button on screen.
  const qrSize = Math.round(Math.min(210, width - 150, height * 0.25));
  const qr = useRef<QrRef | null>(null);
  const [saving, setSaving] = useState(false);
  if (!me) return null;
  // MoMo-style "Tải về máy": the QR is rendered to a PNG and added to the photo library (write-only access).
  const save = async () => {
    if (saving) return;
    setSaving(true);
    try {
      const permission = await MediaLibrary.requestPermissionsAsync(true, ['photo']);
      if (!permission.granted) {
        toast('Cần cho phép lưu ảnh để tải mã QR về máy');
        return;
      }
      const base64 = await new Promise<string>((resolve, reject) =>
        qr.current ? qr.current.toDataURL(resolve) : reject(new Error('QR not ready')),
      );
      const file = new File(Paths.cache, `secure-shark-qr-${me.accountNumber}.png`);
      file.create({ overwrite: true });
      file.write(base64, { encoding: 'base64' });
      await MediaLibrary.Asset.create(file.uri);
      toast('Đã lưu mã QR vào thư viện ảnh');
    } catch {
      toast('Chưa lưu được mã QR. Thử lại sau nhé');
    } finally {
      setSaving(false);
    }
  };
  return (
    <LinearGradient colors={heroGradient} start={{ x: 0, y: 0 }} end={{ x: 1, y: 1 }} style={[styles.page, { paddingTop: insets.top + 8, paddingBottom: insets.bottom + 16 }]}>
      <View style={styles.header}>
        <Text variant="heading" color={colors.white} accessibilityRole="header" style={{ flex: 1 }}>
          Mã QR nhận tiền
        </Text>
        <Pressable accessibilityRole="button" accessibilityLabel="Đóng" onPress={() => router.back()} style={styles.close}>
          <X size={24} color={colors.white} />
        </Pressable>
      </View>
      <ScrollView contentContainerStyle={{ paddingBottom: 8 }} showsVerticalScrollIndicator={false}>
      <Animated.View entering={ZoomIn.duration(300)} style={[styles.card, elevation(3)]}>
        <Avatar name={me.username ?? me.email} uri={me.avatarUrl} size={56} />
        <Text variant="title" center style={{ marginTop: 10 }}>
          {me.username ? `@${me.username}` : me.email}
        </Text>
        <View style={styles.qr} accessible accessibilityLabel={`Mã QR của số tài khoản ${me.accountNumber}`}>
          <SensitiveMask style={{ width: qrSize, height: qrSize }}>
          <QRCode value={me.qrPayload} size={qrSize} color={colors.primaryDeep} backgroundColor={colors.white} ecl="M" quietZone={12} getRef={(ref: QrRef | null) => { qr.current = ref; }} />
          </SensitiveMask>
        </View>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={`Sao chép số tài khoản ${me.accountNumber}`}
          onPress={() => {
            void Clipboard.setStringAsync(me.accountNumber).then(() => toast('Đã sao chép số tài khoản'));
          }}
          style={styles.account}
        >
          <Text variant="heading" color={colors.primaryDark}>
            {sharing ? '•••• ' + me.accountNumber.slice(-3) : groupAccount(me.accountNumber)}
          </Text>
          <Copy size={18} color={colors.primary} />
        </Pressable>
        <Text variant="caption" color={colors.muted} center style={{ marginTop: 6 }}>
          Người khác quét mã này trong app Secure Shark để chuyển tiền cho bạn.
        </Text>
      </Animated.View>
      </ScrollView>
      {/* Outside the scroll view so the action is always on screen, like MoMo's bottom button. */}
      <Button title="Tải về máy" kind="secondary" loading={saving} disabled={sharing} icon={<Download size={18} color={colors.ink} />} onPress={() => void save()} style={{ marginTop: 12 }} />
    </LinearGradient>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, paddingHorizontal: 20 },
  header: { flexDirection: 'row', alignItems: 'center', minHeight: 56 },
  close: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center', marginRight: -8 },
  card: { marginTop: 8, backgroundColor: colors.surface, borderRadius: radius.xl, padding: 20, alignItems: 'center' },
  qr: { marginTop: 14, padding: 12, borderRadius: radius.lg, borderWidth: 1, borderColor: colors.border },
  account: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    marginTop: 16,
    minHeight: minTouch,
    paddingHorizontal: 16,
    borderRadius: radius.pill,
    backgroundColor: colors.primarySoft,
  },
});
