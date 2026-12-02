import { Eye, EyeOff, type LucideIcon } from 'lucide-react-native';
import { forwardRef, useEffect, useId, useState, type ReactNode } from 'react';
import { Pressable, StyleSheet, TextInput, View, type TextInputProps, type TextInputInstance } from 'react-native';

import { useFormKeyboard } from './formKeyboard';
import { Text } from './Text';
import { colors, fonts, minTouch, radius } from './theme';

export interface TextFieldProps extends Omit<TextInputProps, 'style'> {
  label: string;
  icon?: LucideIcon;
  error?: string;
  hint?: string;
  /** Positive status under the field (green), e.g. "username is free". Ignored while there is an error. */
  success?: string;
  password?: boolean;
  /** Content for the right-hand slot (where the password eye sits), e.g. a status icon. */
  trailing?: ReactNode;
}

/**
 * Labelled input, 56 dp tall, with a leading icon, an optional password toggle or trailing status
 * icon, and an error / success line read by screen readers.
 */
export const TextField = forwardRef<TextInputInstance, TextFieldProps>(function TextField(
  { label, icon: Icon, error, hint, success, password, trailing, editable = true, onFocus, onBlur, ...props },
  ref,
) {
  const [focused, setFocused] = useState(false);
  const [visible, setVisible] = useState(false);
  // Inside an auth form, report position and focus so the form can keep this field above the keyboard.
  const form = useFormKeyboard();
  const id = useId();
  useEffect(() => () => form?.removeField(id), [form, id]);
  const borderColor = error ? colors.danger : focused ? colors.primary : colors.border;
  return (
    <View style={styles.field} onLayout={form?.fieldLayout(id)}>
      <Text variant="label" color={colors.ink} style={styles.label}>
        {label}
      </Text>
      <View style={[styles.row, { borderColor }]}>
        {Icon && <Icon size={20} color={focused ? colors.primary : colors.subtle} accessible={false} />}
        <TextInput
          ref={ref}
          {...props}
          accessibilityLabel={label}
          accessibilityHint={error ?? success ?? hint}
          editable={editable}
          secureTextEntry={password && !visible}
          placeholderTextColor={colors.subtle}
          autoCorrect={false}
          onFocus={(event) => {
            setFocused(true);
            form?.fieldFocus(id);
            onFocus?.(event);
          }}
          onBlur={(event) => {
            setFocused(false);
            onBlur?.(event);
          }}
          style={[styles.input, !editable && { color: colors.muted }, (password || trailing) ? { paddingRight: 0 } : null]}
        />
        {trailing && !password ? <View style={styles.eye}>{trailing}</View> : null}
        {password && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={visible ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
            onPress={() => setVisible((value) => !value)}
            hitSlop={4}
            style={styles.eye}
          >
            {visible ? <EyeOff size={20} color={colors.muted} /> : <Eye size={20} color={colors.muted} />}
          </Pressable>
        )}
      </View>
      {error ? (
        <Text variant="caption" color={colors.danger} accessibilityRole="alert" accessibilityLiveRegion="polite" style={styles.below}>
          {error}
        </Text>
      ) : success ? (
        <Text variant="caption" color={colors.success} accessibilityLiveRegion="polite" style={styles.below}>
          {success}
        </Text>
      ) : hint ? (
        <Text variant="caption" color={colors.muted} style={styles.below}>
          {hint}
        </Text>
      ) : null}
    </View>
  );
});

const styles = StyleSheet.create({
  field: { marginBottom: 14 },
  label: { marginBottom: 6 },
  row: {
    minHeight: 56,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingLeft: 16,
    borderRadius: radius.md,
    borderWidth: 1.5,
    backgroundColor: '#F7F9FE',
  },
  input: { flex: 1, minWidth: 0, fontFamily: fonts.regular, fontSize: 15, color: colors.ink, paddingVertical: 14, paddingRight: 14 },
  eye: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center' },
  below: { marginTop: 6 },
});
