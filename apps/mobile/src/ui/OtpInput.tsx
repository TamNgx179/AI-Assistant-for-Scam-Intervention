import { forwardRef, useEffect, useId, useState } from 'react';
import { StyleSheet, TextInput, View, type TextInputInstance } from 'react-native';

import { useFormKeyboard } from './formKeyboard';
import { Text } from './Text';
import { colors, fonts, radius } from './theme';
import { SensitiveMask } from '@/features/safety/SensitiveMask';
import { useSafetySignals } from '@/features/safety/SafetySignals';

export interface OtpInputProps {
  value: string;
  onChange: (value: string) => void;
  /** Called once all digits are entered (also after pasting the whole code). */
  onComplete?: (value: string) => void;
  length?: number;
  error?: string;
  editable?: boolean;
  autoFocus?: boolean;
  label?: string;
}

/**
 * One box per digit (MoMo / banking-app style). A single transparent TextInput sits on top of the
 * boxes, so typing, deleting, pasting the whole code and the OS one-time-code autofill all work like
 * a normal field, and screen readers see one labelled input instead of six.
 */
export const OtpInput = forwardRef<TextInputInstance, OtpInputProps>(function OtpInput(
  { value, onChange, onComplete, length = 6, error, editable = true, autoFocus, label = 'Mã OTP' },
  ref,
) {
  const [focused, setFocused] = useState(false);
  const form = useFormKeyboard();
  const id = useId();
  useEffect(() => () => form?.removeField(id), [form, id]);

  const digits = value.split('');
  const active = Math.min(value.length, length - 1);
  const { sharing } = useSafetySignals();

  // P28a rule 68: no OTP digits and no focusable field while the screen is shared.
  if (sharing) return <SensitiveMask>{null}</SensitiveMask>;

  return (
    <View style={styles.wrap} onLayout={form?.fieldLayout(id)}>
      <View style={styles.row}>
        {Array.from({ length }, (_, index) => {
          const filled = index < digits.length;
          const current = focused && index === active && value.length < length;
          const borderColor = error ? colors.danger : current ? colors.primary : filled ? colors.primarySoft : colors.border;
          return (
            <View
              key={index}
              importantForAccessibility="no-hide-descendants"
              accessibilityElementsHidden
              style={[styles.box, { borderColor }, filled && !error && styles.filled, current && styles.current]}
            >
              <Text style={styles.digit}>{digits[index] ?? ''}</Text>
              {current ? <View style={styles.caret} /> : null}
            </View>
          );
        })}
        <TextInput
          ref={ref}
          value={value}
          onChangeText={(text) => {
            const next = text.replace(/\D/g, '').slice(0, length);
            onChange(next);
            if (next.length === length && next !== value) onComplete?.(next);
          }}
          onFocus={() => {
            setFocused(true);
            form?.fieldFocus(id);
          }}
          onBlur={() => setFocused(false)}
          editable={editable}
          autoFocus={autoFocus}
          keyboardType="number-pad"
          inputMode="numeric"
          textContentType="oneTimeCode"
          autoComplete="one-time-code"
          maxLength={length}
          caretHidden
          contextMenuHidden={false}
          selectionColor="transparent"
          accessibilityLabel={label}
          accessibilityHint={error ?? `Nhập ${length} chữ số`}
          style={styles.input}
        />
      </View>
      {error ? (
        <Text variant="caption" color={colors.danger} accessibilityRole="alert" accessibilityLiveRegion="polite" style={styles.below}>
          {error}
        </Text>
      ) : null}
    </View>
  );
});

const styles = StyleSheet.create({
  wrap: { marginBottom: 14 },
  row: { flexDirection: 'row', gap: 8, justifyContent: 'center' },
  box: {
    flex: 1,
    maxWidth: 56,
    height: 60,
    borderRadius: radius.md,
    borderWidth: 1.5,
    backgroundColor: '#F7F9FE',
    alignItems: 'center',
    justifyContent: 'center',
  },
  filled: { backgroundColor: colors.surface, borderColor: colors.primary },
  current: { backgroundColor: colors.surface, borderWidth: 2 },
  digit: { fontFamily: fonts.bold, fontSize: 24, lineHeight: 30, color: colors.ink },
  caret: { position: 'absolute', width: 2, height: 26, borderRadius: 1, backgroundColor: colors.primary },
  // Covers the boxes: taps anywhere on them focus the real input.
  input: { ...StyleSheet.absoluteFill, opacity: 0.011, color: 'transparent', fontSize: 1 },
  below: { marginTop: 8, textAlign: 'center' },
});
