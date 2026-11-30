import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ShieldCheck } from 'lucide-react-native';
import { Modal, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { messageFor } from '@/api/messages';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { Button } from '@/ui/Button';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { colors, radius } from '@/ui/theme';

export const SCAN_KEY = 'chat-scan';

/** The caller's chat-scan setting (on by default, inactive until the notice was seen). */
export function useChatScan() {
  const owner = useSession((s) => s.me?.id);
  return useQuery({ queryKey: [SCAN_KEY, owner], queryFn: fd.chatScan, enabled: !!owner, staleTime: 60_000 });
}

/**
 * First-open explanation of chat scanning (P18). Scanning stays inactive until the user answers:
 * "Đồng ý" records the notice with scanning on, "Tắt quét" records it with scanning off. Both
 * members must agree before any message of a conversation is analyzed.
 */
export function ScanNotice() {
  const insets = useSafeAreaInsets();
  const client = useQueryClient();
  const owner = useSession((s) => s.me?.id);
  const scan = useChatScan();
  const answer = useMutation({
    mutationFn: async (enabled: boolean) => {
      await fd.chatScanNotice();
      return enabled ? fd.chatScan() : fd.setChatScan(false);
    },
    onSuccess: (settings) => client.setQueryData([SCAN_KEY, owner], settings),
  });
  const visible = !!scan.data && !scan.data.noticeSeen;
  return (
    <Modal visible={visible} transparent animationType="slide" statusBarTranslucent onRequestClose={() => undefined}>
      <View style={styles.backdrop}>
        <View style={[styles.sheet, { paddingBottom: insets.bottom + 16 }]} accessibilityViewIsModal>
          <View style={styles.icon}>
            <ShieldCheck size={32} color={colors.primary} />
          </View>
          <Text variant="title" center accessibilityRole="header">
            Bảo vệ khỏi lừa đảo qua tin nhắn
          </Text>
          <Text center color={colors.muted}>
            Secure Shark có thể gửi khoảng 20 tin nhắn chữ gần nhất của cuộc trò chuyện cho hệ thống AI để cảnh báo khi có dấu hiệu
            lừa đảo. Số tài khoản, số điện thoại và email được che trước khi gửi; ảnh không bao giờ được gửi.
          </Text>
          <Text center color={colors.muted}>
            Chỉ quét khi cả hai người cùng bật. Bạn có thể tắt bất cứ lúc nào trong Hồ sơ.
          </Text>
          {answer.error ? <Notice tone="danger" message={messageFor(answer.error)} style={{ marginBottom: 0 }} /> : null}
          <Button title="Đồng ý, bật bảo vệ" loading={answer.isPending && answer.variables === true} disabled={answer.isPending}
            onPress={() => answer.mutate(true)} />
          <Button title="Tắt quét" kind="secondary" loading={answer.isPending && answer.variables === false} disabled={answer.isPending}
            onPress={() => answer.mutate(false)} />
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: { flex: 1, justifyContent: 'flex-end', backgroundColor: 'rgba(5,11,31,0.45)' },
  sheet: { gap: 14, padding: 20, borderTopLeftRadius: radius.xl, borderTopRightRadius: radius.xl, backgroundColor: colors.background },
  icon: { alignSelf: 'center', width: 64, height: 64, borderRadius: 32, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft },
});
