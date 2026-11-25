import { z } from 'zod';

import { messageForCode } from '@/api/messages';

/** Same rules as the platform (PasswordPolicy, Usernames, DisplayNames), so most errors never reach the server. */
const utf8Length = (value: string) => {
  let bytes = 0;
  for (const char of value) {
    const code = char.codePointAt(0) ?? 0;
    bytes += code < 0x80 ? 1 : code < 0x800 ? 2 : code < 0x10000 ? 3 : 4;
  }
  return bytes;
};

export const email = z
  .string()
  .trim()
  .min(1, 'Nhập email.')
  .max(254, messageForCode('EMAIL_INVALID'))
  .regex(/^[^\s@]+@[^\s@]+\.[^\s@]+$/, messageForCode('EMAIL_INVALID'));

export const password = z
  .string()
  .min(8, messageForCode('PASSWORD_TOO_SHORT'))
  .refine((value) => utf8Length(value) <= 72, messageForCode('PASSWORD_TOO_LONG'))
  .refine((value) => /\p{L}/u.test(value), messageForCode('PASSWORD_NEEDS_LETTER'))
  .refine((value) => /\d/.test(value), messageForCode('PASSWORD_NEEDS_DIGIT'))
  .refine((value) => value === value.trim(), messageForCode('PASSWORD_INVALID_CHARACTERS'));

export const username = z
  .string()
  .trim()
  .transform((value) => value.replace(/^@/, '').toLowerCase())
  .refine(
    (value) => /^[a-z][a-z0-9._]{2,29}$/.test(value) && !value.includes('..') && !value.endsWith('.'),
    messageForCode('USERNAME_INVALID'),
  );

export const displayName = z
  .string()
  .trim()
  .min(1, messageForCode('DISPLAY_NAME_INVALID'))
  .max(80, messageForCode('DISPLAY_NAME_INVALID'))
  // eslint-disable-next-line no-control-regex
  .refine((value) => !/[\u0000-\u001f\u007f]/.test(value), messageForCode('DISPLAY_NAME_INVALID'));

export const loginSchema = z.object({ email, password: z.string().min(1, 'Nhập mật khẩu.') });
export const registerSchema = z.object({ displayName, email, username, password });
export const otpEmailSchema = z.object({ email });
export const newPasswordSchema = z
  .object({ password, confirm: z.string() })
  .refine((value) => value.password === value.confirm, { message: 'Mật khẩu nhập lại không khớp.', path: ['confirm'] });
export const usernameSchema = z.object({ username });
export const profileSchema = z.object({ displayName });

export type LoginForm = z.infer<typeof loginSchema>;
export type RegisterForm = z.input<typeof registerSchema>;
