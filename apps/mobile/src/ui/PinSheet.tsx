import { X } from 'lucide-react-native';
import { useEffect, useRef, useState } from 'react';
import { KeyboardAvoidingView, Modal, Pressable, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { Button } from './Button';
import { PinBoxes, type PinBoxesHandle } from './PinBoxes';
import { Notice } from './States';
import { Text } from './Text';
import { colors, minTouch, radius } from './theme';

export interface PinSheetProps {
  visible: boolean;
  onClose: () => void;
  /** Called with the six digits; resolves true when the sheet can close (the caller navigates away). */
  onSubmit: (pin: string) => Promise<boolean>;
  busy?: boolean;
  error?: string;
  subtitle?: string;
  /** When set, the sixth digit does not send by itself: the user presses the confirm button. */
  warning?: string;
  onForgot?: () => void;
}

/**
 * MoMo-style PIN popup: a bottom sheet over the confirm screen with six boxes and the system number
 * keyboard. The sixth digit sends, except while a warning is shown (an active call), where sending
 * needs a deliberate press. The typed PIN is cleared on close, on failure and when the app leaves.
 */
export function PinSheet({ visible, onClose, onSubmit, busy = false, error, subtitle, warning, onForgot }: PinSheetProps) {
  const insets = useSafeAreaInsets();
  const [pin, setPin] = useState('');
  const boxes = useRef<PinBoxesHandle>(null);
  useEffect(() => {
    if (!visible) setPin('');
  }, [visible]);

  const submit = async (value: string) => {
    if (busy || value.length !== 6) return;
    setPin('');
    await onSubmit(value);
  };

  return (
    <Modal
      visible={visible}
      transparent
      animationType="slide"
      statusBarTranslucent
      onRequestClose={onClose}
      // Focus once the window is on screen; autoFocus during the slide-in does not open the keyboard.
      onShow={() => void setTimeout(() => boxes.current?.focus(), 50)}
    >
      {/* A Modal window is not resized by the keyboard on Android either, so pad on both platforms. */}
      <KeyboardAvoidingView style={styles.backdrop} behavior="padding">
        <Pressable style={StyleSheet.absoluteFill} accessibilityLabel="Đóng nhập mã PIN" onPress={busy ? undefined : onClose} />
        <View style={[styles.sheet, { paddingBottom: insets.bottom + 16 }]} accessibilityViewIsModal>
          <View style={styles.handle} />
          <View style={styles.header}>
            <Text variant="heading" accessibilityRole="header" style={{ flex: 1 }}>
              Nhập mã PIN
            </Text>
            <Pressable accessibilityRole="button" accessibilityLabel="Đóng" disabled={busy} onPress={onClose} style={styles.close}>
              <X size={22} color={colors.ink} />
            </Pressable>
          </View>
          {subtitle ? (
            <Text color={colors.muted} center>
              {subtitle}
            </Text>
          ) : null}
          {warning ? <Notice message={warning} style={{ marginBottom: 0 }} /> : null}
          {error ? <Notice tone="danger" message={error} style={{ marginBottom: 0 }} /> : null}
          <PinBoxes
            ref={boxes}
            value={pin}
            onChange={setPin}
            disabled={busy}
            error={!!error}
            autoFocus={visible}
            label="Nhập mã PIN để xác nhận"
            onComplete={(value) => {
              if (!warning) void submit(value);
            }}
          />
          {warning ? <Button title="Xác nhận chuyển tiền" loading={busy} disabled={pin.length !== 6} onPress={() => void submit(pin)} /> : null}
          {busy && !warning ? (
            <Text variant="caption" color={colors.muted} center>
              Đang gửi lệnh…
            </Text>
          ) : null}
          {onForgot ? <Button title="Quên mã PIN" kind="secondary" disabled={busy} onPress={onForgot} /> : null}
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: { flex: 1, justifyContent: 'flex-end', backgroundColor: 'rgba(5,11,31,0.45)' },
  sheet: {
    gap: 14,
    paddingHorizontal: 20,
    paddingTop: 10,
    borderTopLeftRadius: radius.xl,
    borderTopRightRadius: radius.xl,
    backgroundColor: colors.background,
  },
  handle: { alignSelf: 'center', width: 40, height: 4, borderRadius: 2, backgroundColor: colors.border },
  header: { flexDirection: 'row', alignItems: 'center' },
  close: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center', marginRight: -12 },
});
