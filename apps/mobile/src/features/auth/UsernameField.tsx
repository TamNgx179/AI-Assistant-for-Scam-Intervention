import { useQuery } from '@tanstack/react-query';
import { AtSign, CircleCheck, CircleX } from 'lucide-react-native';
import { forwardRef, useEffect, useState } from 'react';
import { ActivityIndicator, View, type TextInput, type TextInputProps } from 'react-native';

import { messageForCode } from '@/api/messages';
import { fd } from '@/session/session';
import { TextField } from '@/ui/TextField';
import { colors } from '@/ui/theme';

import { username as usernameRule } from './validation';

export type UsernameCheck = 'idle' | 'checking' | 'available' | 'taken' | 'invalid' | 'reserved' | 'current' | 'unknown';

const DEBOUNCE_MS = 400;

const normalize = (raw: string) => raw.trim().replace(/^@/, '').toLowerCase();

/**
 * Live "is this username free?" while typing: waits {@link DEBOUNCE_MS} after the last key, only asks
 * the server about well-formed names, and treats the user's own current name as "current". Offline
 * or a failed check gives "unknown": the server still checks when the form is sent.
 */
export function useUsernameCheck(raw: string, current?: string | null): UsernameCheck {
  const name = normalize(raw);
  const valid = usernameRule.safeParse(raw).success;
  const [settled, setSettled] = useState(name);
  useEffect(() => {
    const timer = setTimeout(() => setSettled(name), DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [name]);
  const isCurrent = !!current && name === current;
  const query = useQuery({
    queryKey: ['username-available', settled],
    queryFn: () => fd.usernameAvailable(settled),
    enabled: valid && !isCurrent && settled === name,
    staleTime: 30_000,
    retry: false,
  });
  if (!name) return 'idle';
  if (isCurrent) return 'current';
  if (!valid) return name.length >= 3 ? 'invalid' : 'idle';
  if (settled !== name) return 'checking';
  if (query.isError) return 'unknown';
  if (!query.data || query.data.username !== name) return 'checking';
  if (query.data.available) return 'available';
  if (query.data.reason === 'RESERVED') return 'reserved';
  return query.data.reason === 'INVALID' ? 'invalid' : 'taken';
}

const MESSAGES: Partial<Record<UsernameCheck, string>> = {
  taken: messageForCode('USERNAME_TAKEN'),
  invalid: messageForCode('USERNAME_INVALID'),
  reserved: messageForCode('USERNAME_RESERVED'),
};

export interface UsernameFieldProps extends Omit<TextInputProps, 'style' | 'value' | 'onChangeText'> {
  value: string;
  onChangeText: (value: string) => void;
  check: UsernameCheck;
  /** Error from the form (validation on submit, or the server). Wins over the live status. */
  error?: string;
  label?: string;
}

/** Username input with the live status icon in the slot where a password field has its eye. */
export const UsernameField = forwardRef<TextInput, UsernameFieldProps>(function UsernameField(
  { value, onChangeText, check, error, label = 'Username', ...props },
  ref,
) {
  const trailing =
    check === 'checking' ? (
      <ActivityIndicator size="small" color={colors.primary} accessibilityLabel="Đang kiểm tra username" />
    ) : check === 'available' ? (
      <View accessible accessibilityRole="image" accessibilityLabel="Username dùng được">
        <CircleCheck size={22} color={colors.success} />
      </View>
    ) : check === 'taken' || check === 'invalid' || check === 'reserved' ? (
      <View accessible accessibilityRole="image" accessibilityLabel="Username không dùng được">
        <CircleX size={22} color={colors.danger} />
      </View>
    ) : null;
  return (
    <TextField
      ref={ref}
      label={label}
      icon={AtSign}
      placeholder="vd: minh.tam"
      autoCapitalize="none"
      autoComplete="username-new"
      {...props}
      value={value}
      onChangeText={onChangeText}
      trailing={trailing}
      error={error ?? MESSAGES[check]}
      success={check === 'available' ? 'Có thể dùng username này' : undefined}
      hint={check === 'current' ? 'Đây là username hiện tại của bạn' : undefined}
    />
  );
});
