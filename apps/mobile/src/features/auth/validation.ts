import { z } from 'zod';

import { messageForCode } from '@/api/messages';

/** Same rules as the platform (PasswordPolicy, Usernames), so most errors never reach the server. */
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

export const loginSchema = z.object({ email, password: z.string().min(1, 'Nhập mật khẩu.') });
const MISMATCH = 'Mật khẩu nhập lại không khớp.';
export const registerSchema = z
  .object({ username, email, password, confirm: z.string() })
  .refine((value) => value.password === value.confirm, { message: MISMATCH, path: ['confirm'] });
export const otpEmailSchema = z.object({ email });
export const newPasswordSchema = z
  .object({ password, confirm: z.string() })
  .refine((value) => value.password === value.confirm, { message: MISMATCH, path: ['confirm'] });
export const usernameSchema = z.object({ username });
export const changePasswordSchema = z
  .object({ current: z.string().min(1, 'Nhập mật khẩu hiện tại.'), password, confirm: z.string() })
  .refine((value) => value.password === value.confirm, { message: MISMATCH, path: ['confirm'] })
  .refine((value) => value.password !== value.current, { message: messageForCode('PASSWORD_UNCHANGED'), path: ['password'] });

export type LoginForm = z.infer<typeof loginSchema>;
export type RegisterForm = z.input<typeof registerSchema>;
