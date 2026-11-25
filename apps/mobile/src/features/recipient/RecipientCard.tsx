import { BadgeCheck, Info, UserPlus } from 'lucide-react-native';
import { useState } from 'react';
import { StyleSheet, View } from 'react-native';
import Animated from 'react-native-reanimated';

import { ApiError } from '@/api/errors';
import { messageFor } from '@/api/messages';
import type { Recipient } from '@/api/types';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { maskAccount } from '@/ui/format';
import { enter } from '@/ui/motion';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, radius } from '@/ui/theme';

import { useAddPayee } from '../wallet/queries';

/** Who the money would go to: name, @username and a partly hidden account number. */
export function RecipientCard({ recipient }: { recipient: Recipient }) {
  const add = useAddPayee();
  const [saved, setSaved] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const save = () => {
    setError(null);
    add.mutate(
      { recipient: recipient.accountNumber },
      {
        onSuccess: () => {
          setSaved(true);
          toast('Đã lưu vào danh bạ');
        },
        onError: (cause) => {
          if (cause instanceof ApiError && cause.code === 'PAYEE_EXISTS') setSaved(true);
          setError(messageFor(cause));
        },
      },
    );
  };

  return (
    <Animated.View entering={enter(0)}>
      <Card raised={2} style={styles.card}>
        <View style={styles.row}>
          <Avatar name={recipient.displayName} size={56} />
          <View style={{ flex: 1 }}>
            <View style={styles.nameRow}>
              <Text variant="heading" numberOfLines={2} style={{ flexShrink: 1 }}>
                {recipient.displayName}
              </Text>
              <BadgeCheck size={18} color={colors.primary} accessibilityLabel="Tài khoản Fraud Detection" />
            </View>
            {recipient.username && (
              <Text variant="body" color={colors.muted}>
                @{recipient.username}
              </Text>
            )}
            <Text variant="label" color={colors.muted} style={{ marginTop: 2 }} accessibilityLabel={`Số tài khoản kết thúc bằng ${recipient.accountNumber.slice(-3)}`}>
              STK {maskAccount(recipient.accountNumber)}
            </Text>
          </View>
        </View>
        {recipient.self ? (
          <Notice tone="info" message="Đây là tài khoản của bạn." style={{ marginTop: 16, marginBottom: 0 }} />
        ) : (
          <>
            {error && <Notice tone={saved ? 'info' : 'danger'} message={error} style={{ marginTop: 16, marginBottom: 0 }} />}
            <Button
              title={saved ? 'Đã có trong danh bạ' : 'Lưu vào danh bạ'}
              kind="secondary"
              icon={<UserPlus size={18} color={colors.ink} />}
              onPress={save}
              loading={add.isPending}
              disabled={saved}
              style={{ marginTop: 16 }}
            />
            <View style={styles.soon}>
              <Info size={16} color={colors.accentInk} />
              <Text variant="caption" color={colors.accentInk} style={{ flex: 1 }}>
                Chức năng chuyển tiền sẽ có ở bản cập nhật tới.
              </Text>
            </View>
          </>
        )}
      </Card>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  card: { marginTop: 16 },
  row: { flexDirection: 'row', gap: 14, alignItems: 'center' },
  nameRow: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  soon: { flexDirection: 'row', gap: 8, alignItems: 'center', marginTop: 12, padding: 10, borderRadius: radius.sm, backgroundColor: colors.accentSoft },
});
