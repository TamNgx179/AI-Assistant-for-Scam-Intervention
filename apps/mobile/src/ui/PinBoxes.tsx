import { forwardRef, useEffect, useImperativeHandle, useRef, useState } from 'react';
import { AppState, Keyboard, Pressable, StyleSheet, TextInput, View, type TextInputInstance } from 'react-native';

import { Text } from './Text';
import { colors, radius } from './theme';
import { SensitiveMask } from '@/features/safety/SensitiveMask';
import { useSafetySignals } from '@/features/safety/SafetySignals';

export interface PinBoxesProps {
  value: string;
  onChange: (value: string) => void;
  /** Called once when the sixth digit is entered. */
  onComplete?: (value: string) => void;
  disabled?: boolean;
  label?: string;
  error?: boolean;
  autoFocus?: boolean;
}

export interface PinBoxesHandle {
  focus(): void;
}

const LENGTH = 6;

/**
 * MoMo-style PIN entry: six large boxes over one hidden secure input that opens the system number
 * keyboard. Digits are never drawn (a dot marks a filled box), and autofill, suggestions and the
 * paste menu are off, unlike the OTP field. Leaving the app clears what was typed.
 */
export const PinBoxes = forwardRef<PinBoxesHandle, PinBoxesProps>(function PinBoxes(
  { value, onChange, onComplete, disabled = false, label = 'Mã PIN', error = false, autoFocus = true },
  ref,
) {
  const { sharing } = useSafetySignals();
  const input = useRef<TextInputInstance>(null);
  const [focused, setFocused] = useState(false);
  const change = useRef(onChange);
  change.current = onChange;

  useImperativeHandle(ref, () => ({ focus: () => input.current?.focus() }), []);

  useEffect(() => {
    const sub = AppState.addEventListener('change', (state) => {
      if (state !== 'active') change.current('');
    });
    return () => sub.remove();
  }, []);

  // Re-open the keyboard when the field is cleared for another attempt (wrong PIN, next step).
  useEffect(() => {
    if (!disabled && value === '' && autoFocus) {
      const timer = setTimeout(() => input.current?.focus(), 150);
      return () => clearTimeout(timer);
    }
  }, [value, disabled, autoFocus]);

  const active = Math.min(value.length, LENGTH - 1);
  // P28a rule 68: no PIN field while the screen is shared.
  if (sharing) {
    return (
      <View style={styles.wrap}>
        <Text variant="label" center color={colors.muted}>
          {label}
        </Text>
        <SensitiveMask>{null}</SensitiveMask>
      </View>
    );
  }
  return (
    <View style={styles.wrap}>
      <Text variant="label" center color={colors.muted}>
        {label}
      </Text>
      <Pressable
        accessible={false}
        onPress={() => (disabled ? Keyboard.dismiss() : input.current?.focus())}
        style={styles.row}
      >
        {Array.from({ length: LENGTH }, (_, index) => {
          const filled = index < value.length;
          const current = focused && !disabled && index === active && value.length < LENGTH;
          return (
            <View
              key={index}
              importantForAccessibility="no-hide-descendants"
              accessibilityElementsHidden
              style={[
                styles.box,
                filled && styles.filled,
                current && styles.current,
                error && styles.error,
              ]}
            >
              {filled ? <View style={styles.dot} /> : current ? <View style={styles.caret} /> : null}
            </View>
          );
        })}
        <TextInput
          ref={input}
          value={value}
          onChangeText={(text) => {
            const next = text.replace(/\D/g, '').slice(0, LENGTH);
            onChange(next);
            if (next.length === LENGTH && next !== value) onComplete?.(next);
          }}
          onFocus={() => setFocused(true)}
          onBlur={() => setFocused(false)}
          editable={!disabled}
          autoFocus={autoFocus && !disabled}
          keyboardType="number-pad"
          inputMode="numeric"
          secureTextEntry
          autoComplete="off"
          autoCorrect={false}
          importantForAutofill="no"
          textContentType="none"
          contextMenuHidden
          caretHidden
          maxLength={LENGTH}
          selectionColor="transparent"
          accessibilityLabel={label}
          accessibilityHint={`Đã nhập ${value.length} trên ${LENGTH} số`}
          style={styles.input}
        />
      </Pressable>
    </View>
  );
});

const styles = StyleSheet.create({
  wrap: { gap: 12, marginVertical: 4 },
  row: { flexDirection: 'row', gap: 8, justifyContent: 'center' },
  box: {
    flex: 1,
    maxWidth: 52,
    aspectRatio: 0.9,
    borderRadius: radius.sm,
    borderWidth: 1.5,
    borderColor: colors.border,
    backgroundColor: colors.surface,
    alignItems: 'center',
    justifyContent: 'center',
  },
  filled: { borderColor: colors.primary },
  current: { borderColor: colors.primary, borderWidth: 2 },
  error: { borderColor: colors.danger },
  dot: { width: 14, height: 14, borderRadius: 7, backgroundColor: colors.ink },
  caret: { width: 2, height: 24, borderRadius: 1, backgroundColor: colors.primary },
  // Covers the boxes so a tap anywhere on them focuses the real input.
  input: { ...StyleSheet.absoluteFill, opacity: 0.011, color: 'transparent', fontSize: 1 },
});
