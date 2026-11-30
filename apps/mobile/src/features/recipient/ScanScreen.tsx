import { CameraView, scanFromURLAsync, useCameraPermissions, type BarcodeScanningResult } from 'expo-camera';
import * as Haptics from 'expo-haptics';
import * as ImagePicker from 'expo-image-picker';
import { router, useFocusEffect } from 'expo-router';
import { Camera, CameraOff, ImageUp, Keyboard, QrCode, type LucideIcon } from 'lucide-react-native';
import { useCallback, useRef, useState } from 'react';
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
function Action({ Icon, label, onPress, busy = false }: { Icon: LucideIcon; label: string; onPress: () => void; busy?: boolean }) {
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} accessibilityState={{ busy }} disabled={busy} onPress={onPress} style={styles.action}>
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

  if (!permission) return <View style={styles.dark} />;

  if (!permission.granted) {
    return (
      <View style={[styles.page, { paddingTop: insets.top + 40 }]}>
        <EmptyState
          icon={Camera}
          title="Cho phép dùng camera"
          message="Secure Shark cần camera để quét mã QR nhận tiền. Bạn vẫn có thể tải ảnh QR lên hoặc tìm người nhận bằng username."
          action={
            permission.canAskAgain
              ? { title: 'Cho phép camera', onPress: () => void requestPermission() }
              : { title: 'Mở Cài đặt', onPress: () => void Linking.openSettings() }
          }
        />
        <Button title="Tải ảnh QR" kind="secondary" loading={reading} icon={<ImageUp size={18} color={colors.ink} />} onPress={() => void fromImage()} style={{ marginBottom: 12 }} />
        <Button title="Nhập username / số tài khoản" kind="secondary" icon={<Keyboard size={18} color={colors.ink} />} onPress={() => router.push('/find')} />
      </View>
    );
  }

  return (
    <View style={styles.dark}>
      {active && (
        <CameraView
          style={StyleSheet.absoluteFill}
          facing="back"
          barcodeScannerSettings={{ barcodeTypes: ['qr'] }}
          onBarcodeScanned={onScanned}
        />
      )}
      {/* Dark scrim keeps the instructions readable over a bright camera picture. */}
      <View pointerEvents="none" style={[StyleSheet.absoluteFill, styles.scrim]} />
      <View style={[styles.overlay, { paddingTop: insets.top + 16, paddingBottom: 16 }]} pointerEvents="box-none">
        <Text variant="title" color={colors.white} center accessibilityRole="header">
          Quét mã QR
        </Text>
        <Text color="rgba(255,255,255,0.85)" center style={{ marginTop: 6 }}>
          Đưa mã QR nhận tiền vào khung để chuyển tiền
        </Text>
        <View style={styles.frame} accessibilityLabel="Khung quét">
          <View style={[styles.corner, styles.tl]} />
          <View style={[styles.corner, styles.tr]} />
          <View style={[styles.corner, styles.bl]} />
          <View style={[styles.corner, styles.br]} />
          <QrCode size={40} color="rgba(255,255,255,0.3)" />
        </View>
        <View style={styles.actions}>
          <Action Icon={ImageUp} label="Tải ảnh QR" busy={reading} onPress={() => void fromImage()} />
        </View>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background, paddingHorizontal: 20 },
  dark: { flex: 1, backgroundColor: '#050B1F' },
  scrim: { backgroundColor: 'rgba(5,11,31,0.35)' },
  overlay: { flex: 1, alignItems: 'center' },
  frame: { width: FRAME, height: FRAME, marginTop: 24, marginBottom: 24, alignItems: 'center', justifyContent: 'center' },
  corner: { position: 'absolute', width: CORNER, height: CORNER, borderColor: colors.white },
  tl: { top: 0, left: 0, borderTopWidth: 4, borderLeftWidth: 4, borderTopLeftRadius: 18 },
  tr: { top: 0, right: 0, borderTopWidth: 4, borderRightWidth: 4, borderTopRightRadius: 18 },
  bl: { bottom: 0, left: 0, borderBottomWidth: 4, borderLeftWidth: 4, borderBottomLeftRadius: 18 },
  br: { bottom: 0, right: 0, borderBottomWidth: 4, borderRightWidth: 4, borderBottomRightRadius: 18 },
  actions: { flexDirection: 'row', justifyContent: 'space-evenly', alignSelf: 'stretch', paddingHorizontal: 12, marginBottom: 20 },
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
