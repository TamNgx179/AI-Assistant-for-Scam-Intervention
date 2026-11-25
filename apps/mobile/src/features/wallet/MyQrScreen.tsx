import * as Clipboard from 'expo-clipboard';
import { LinearGradient } from 'expo-linear-gradient';
import { router } from 'expo-router';
import { Copy, Share2, X } from 'lucide-react-native';
import { Pressable, ScrollView, Share, StyleSheet, View, useWindowDimensions } from 'react-native';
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

/** "My QR": the payload carries only this user's account number, so a scan resolves to exactly them. */
export function MyQrScreen() {
  const insets = useSafeAreaInsets();
  const { data: me } = useMe();
  const { width, height } = useWindowDimensions();
  // Fits a 360×640 dp phone with the share button on screen.
  const qrSize = Math.round(Math.min(220, width - 140, height * 0.28));
  if (!me) return null;
  const share = () =>
    void Share.share({ message: `Chuyển tiền cho ${me.displayName} trên Fraud Detection: STK ${me.accountNumber}${me.username ? ` (@${me.username})` : ''}` });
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
        <Avatar name={me.displayName} size={56} />
        <Text variant="title" center style={{ marginTop: 10 }}>
          {me.displayName}
        </Text>
        {me.username && (
          <Text variant="body" color={colors.muted} center>
            @{me.username}
          </Text>
        )}
        <View style={styles.qr} accessible accessibilityLabel={`Mã QR của số tài khoản ${me.accountNumber}`}>
          <QRCode value={me.qrPayload} size={qrSize} color={colors.primaryDeep} backgroundColor={colors.white} ecl="M" />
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
            {groupAccount(me.accountNumber)}
          </Text>
          <Copy size={18} color={colors.primary} />
        </Pressable>
        <Text variant="caption" color={colors.muted} center style={{ marginTop: 6 }}>
          Người khác quét mã này trong app Fraud Detection để chuyển tiền cho bạn.
        </Text>
      </Animated.View>
      <Button title="Chia sẻ số tài khoản" kind="secondary" icon={<Share2 size={18} color={colors.ink} />} onPress={share} style={{ marginTop: 16 }} />
      </ScrollView>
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
