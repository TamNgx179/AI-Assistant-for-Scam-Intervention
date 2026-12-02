import { CameraView, scanFromURLAsync, useCameraPermissions, type BarcodeScanningResult } from 'expo-camera';
import * as Haptics from 'expo-haptics';
import * as ImagePicker from 'expo-image-picker';
import { router, useFocusEffect } from 'expo-router';
import { CameraOff, ImageUp, Keyboard, QrCode, type LucideIcon } from 'lucide-react-native';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Linking, Pressable, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useFeatures } from '@/features/flags/useFeatures';
import { Button } from '@/ui/Button';
import { EmptyState } from '@/ui/States';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, minTouch } from '@/ui/theme';

const FRAME = 250;
const CORNER = 36;

/** Round dark button with a label under it, like the actions under MoMo's scanner. */
function Action({ Icon, label, onPress, busy = false, style }: {
  Icon: LucideIcon; label: string; onPress: () => void; busy?: boolean; style?: object;
}) {
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} accessibilityState={{ busy }} disabled={busy} onPress={onPress} style={[styles.action, style]}>
      <View style={styles.actionIcon}>
        <Icon size={24} color={colors.white} />
      </View>
      <Text variant="label" color={colors.white} center>
        {label}
      </Text>
    </Pressable>
  );
}

/**
 * MoMo-style QR scanner. The camera stops after the first code and hands it to the recipient lookup.
 * "Tải ảnh QR" (the only action, as requested) reads a QR from a picture in the photo library, such
 * as a screenshot someone sent. When an admin switches QR
 * scanning off, the camera never opens and the screen points to typing instead.
 *
 * P23c (owner's request): no separate "allow the camera" page. The scanner view is always shown; the
 * system permission dialog is asked for directly, and only a permanent refusal adds a small
 * "Mở Cài đặt" line inside the dark view. The frame sits in the middle of the screen and the upload
 * button in the bottom-right corner, just above the tab bar.
 */
export function ScanScreen() {
  const insets = useSafeAreaInsets();
  const [permission, requestPermission] = useCameraPermissions();
  const [active, setActive] = useState(false);
  const [reading, setReading] = useState(false);
  const handled = useRef(false);
  const scanOn = useFeatures().isOn('QR_SCAN');

  // The camera runs only while this tab is on screen.
  useFocusEffect(
    useCallback(() => {
      handled.current = false;
      setActive(true);
      return () => {
        setActive(false);
      };
    }, []),
  );

  const found = (data: string) => {
    if (handled.current) return;
    handled.current = true;
    setActive(false);
    void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined);
    router.push({ pathname: '/find', params: { q: data } });
  };

  const onScanned = ({ data }: BarcodeScanningResult) => found(data);

  // Ask once with the system dialog while the tab is on screen; no in-app permission page.
  const asked = useRef(false);
  useEffect(() => {
    if (!scanOn || !active || !permission || permission.granted || !permission.canAskAgain || asked.current) return;
    asked.current = true;
    void requestPermission().catch(() => undefined);
  }, [scanOn, active, permission, requestPermission]);
  const blocked = !!permission && !permission.granted && !permission.canAskAgain;

  const fromImage = async () => {
    if (reading) return;
    setReading(true);
    try {
      const picked = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], quality: 1 });
      const uri = picked.canceled ? null : picked.assets?.[0]?.uri;
      if (!uri) return;
      const codes = await scanFromURLAsync(uri, ['qr']);
      if (codes[0]?.data) found(codes[0].data);
      else toast('Không tìm thấy mã QR trong ảnh này', 'danger');
    } catch {
      toast('Không đọc được ảnh. Thử ảnh khác nhé', 'danger');
    } finally {
      setReading(false);
    }
  };

  if (!scanOn) {
    return (
      <View style={[styles.page, { paddingTop: insets.top + 40 }]}>
        <EmptyState
          icon={CameraOff}
          title="Quét mã QR đang tạm tắt"
          message="Bạn vẫn tìm được người nhận bằng username hoặc số tài khoản."
        />
        <Button title="Nhập username / số tài khoản" icon={<Keyboard size={18} color={colors.white} />} onPress={() => router.push('/find')} />
      </View>
    );
  }

  return (
    <View style={styles.dark}>
      {active && permission?.granted && (
        <CameraView
          style={StyleSheet.absoluteFill}
          facing="back"
          barcodeScannerSettings={{ barcodeTypes: ['qr'] }}
          onBarcodeScanned={onScanned}
        />
      )}
      {/* Dark scrim keeps the instructions readable over a bright camera picture. */}
      <View pointerEvents="none" style={[StyleSheet.absoluteFill, styles.scrim]} />
      <View style={[styles.overlay, { paddingTop: insets.top + 16 }]} pointerEvents="box-none">
        <Text variant="title" color={colors.white} center accessibilityRole="header">
          Quét mã QR
        </Text>
        <Text color="rgba(255,255,255,0.85)" center style={{ marginTop: 6 }}>
          Đưa mã QR nhận tiền vào khung để chuyển tiền
        </Text>
        {/* The frame is centred in the space left below the instructions. */}
        <View style={styles.middle} pointerEvents="box-none">
          <View style={styles.frame} accessibilityLabel="Khung quét">
            <View style={[styles.corner, styles.tl]} />
            <View style={[styles.corner, styles.tr]} />
            <View style={[styles.corner, styles.bl]} />
            <View style={[styles.corner, styles.br]} />
            <QrCode size={40} color="rgba(255,255,255,0.3)" />
          </View>
          {blocked && (
            <Pressable accessibilityRole="button" onPress={() => void Linking.openSettings()} style={styles.settings} hitSlop={8}>
              <Text variant="label" color={colors.white} center>
                Chưa có quyền camera. Mở Cài đặt để quét, hoặc tải ảnh QR lên.
              </Text>
            </Pressable>
          )}
        </View>
      </View>
      <Action Icon={ImageUp} label="Tải ảnh QR" busy={reading} onPress={() => void fromImage()} style={styles.upload} />
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background, paddingHorizontal: 20 },
  dark: { flex: 1, backgroundColor: '#050B1F' },
  scrim: { backgroundColor: 'rgba(5,11,31,0.35)' },
  overlay: { flex: 1, alignItems: 'center' },
  middle: { flex: 1, alignSelf: 'stretch', alignItems: 'center', justifyContent: 'center', paddingBottom: 56 },
  frame: { width: FRAME, height: FRAME, alignItems: 'center', justifyContent: 'center' },
  settings: { marginTop: 20, paddingHorizontal: 32, minHeight: minTouch, justifyContent: 'center' },
  // Bottom-right, just above the tab bar (the tab bar is laid out below this screen).
  upload: { position: 'absolute', right: 16, bottom: 12 },
  corner: { position: 'absolute', width: CORNER, height: CORNER, borderColor: colors.white },
  tl: { top: 0, left: 0, borderTopWidth: 4, borderLeftWidth: 4, borderTopLeftRadius: 18 },
  tr: { top: 0, right: 0, borderTopWidth: 4, borderRightWidth: 4, borderTopRightRadius: 18 },
  bl: { bottom: 0, left: 0, borderBottomWidth: 4, borderLeftWidth: 4, borderBottomLeftRadius: 18 },
  br: { bottom: 0, right: 0, borderBottomWidth: 4, borderRightWidth: 4, borderBottomRightRadius: 18 },
  action: { width: 96, alignItems: 'center', gap: 8, minHeight: minTouch },
  actionIcon: {
    width: 56,
    height: 56,
    borderRadius: 28,
    alignItems: 'center',
    justifyContent: 'center',
    backgroundColor: 'rgba(255,255,255,0.18)',
  },
});
