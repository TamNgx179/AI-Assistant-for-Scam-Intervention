import { CameraView, useCameraPermissions, type BarcodeScanningResult } from 'expo-camera';
import * as Haptics from 'expo-haptics';
import { router, useFocusEffect } from 'expo-router';
import { Camera, CameraOff, Keyboard, QrCode } from 'lucide-react-native';
import { useCallback, useRef, useState } from 'react';
import { Linking, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useFeatures } from '@/features/flags/useFeatures';
import { Button } from '@/ui/Button';
import { EmptyState } from '@/ui/States';
import { Text } from '@/ui/Text';
import { colors, radius } from '@/ui/theme';

/**
 * Camera QR scanner. Stops after the first code and hands it to the recipient lookup. When an admin
 * switches QR scanning off, the camera never opens and the screen points to typing instead.
 */
export function ScanScreen() {
  const insets = useSafeAreaInsets();
  const [permission, requestPermission] = useCameraPermissions();
  const [active, setActive] = useState(false);
  const handled = useRef(false);
  const scanOn = useFeatures().isOn('QR_SCAN');

  // The camera runs only while this tab is on screen.
  useFocusEffect(
    useCallback(() => {
      handled.current = false;
      setActive(true);
      return () => setActive(false);
    }, []),
  );

  const onScanned = ({ data }: BarcodeScanningResult) => {
    if (handled.current) return;
    handled.current = true;
    setActive(false);
    void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined);
    router.push({ pathname: '/find', params: { q: data } });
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
          message="Secure Shark cần camera để quét mã QR nhận tiền. Bạn vẫn có thể tìm người nhận bằng username."
          action={
            permission.canAskAgain
              ? { title: 'Cho phép camera', onPress: () => void requestPermission() }
              : { title: 'Mở Cài đặt', onPress: () => void Linking.openSettings() }
          }
        />
        <Button title="Nhập username / số tài khoản" kind="ghost" icon={<Keyboard size={18} color={colors.primary} />} onPress={() => router.push('/find')} />
      </View>
    );
  }

  return (
    <View style={styles.dark}>
      {active && (
        <CameraView style={StyleSheet.absoluteFill} facing="back" barcodeScannerSettings={{ barcodeTypes: ['qr'] }} onBarcodeScanned={onScanned} />
      )}
      {/* Dark scrim keeps the instructions readable over a bright camera picture. */}
      <View pointerEvents="none" style={[StyleSheet.absoluteFill, { backgroundColor: 'rgba(5,11,31,0.35)' }]} />
      <View style={[styles.overlay, { paddingTop: insets.top + 24 }]} pointerEvents="box-none">
        <Text variant="title" color={colors.white} center accessibilityRole="header">
          Quét mã QR
        </Text>
        <Text variant="body" color="rgba(255,255,255,0.85)" center style={{ marginTop: 6 }}>
          Đưa mã QR nhận tiền của người khác vào khung
        </Text>
        <View style={styles.frame} accessibilityLabel="Khung quét">
          <QrCode size={40} color="rgba(255,255,255,0.35)" />
        </View>
        <Button
          title="Nhập username / số tài khoản"
          kind="secondary"
          icon={<Keyboard size={18} color={colors.ink} />}
          onPress={() => router.push('/find')}
          style={{ alignSelf: 'stretch', marginHorizontal: 20 }}
        />
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background, paddingHorizontal: 20 },
  dark: { flex: 1, backgroundColor: '#050B1F' },
  overlay: { flex: 1, alignItems: 'center' },
  frame: {
    width: 250,
    height: 250,
    marginVertical: 36,
    borderRadius: radius.xl,
    borderWidth: 3,
    borderColor: colors.white,
    alignItems: 'center',
    justifyContent: 'center',
  },
});
