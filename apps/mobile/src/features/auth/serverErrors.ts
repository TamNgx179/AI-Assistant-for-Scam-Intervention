import type { FieldValues, Path, UseFormSetError } from 'react-hook-form';

import { ApiError } from '@/api/errors';
import { messageFor, messageForCode } from '@/api/messages';

/** Codes that belong to one field even though the server returns them as the top-level code. */
const CODE_FIELD: Record<string, string> = {
  EMAIL_TAKEN: 'email',
  USERNAME_TAKEN: 'username',
  USERNAME_ALREADY_SET: 'username',
  USERNAME_UNCHANGED: 'username',
  USERNAME_CHANGE_TOO_SOON: 'username',
  CURRENT_PASSWORD_INVALID: 'current',
  PASSWORD_UNCHANGED: 'password',
  DELETION_CONFIRMATION_INVALID: 'confirmation',
  OTP_INVALID: 'otp',
};

/**
 * Puts server validation errors on their form fields and returns the message for anything
 * that is not about a field (or null when everything was placed on a field).
 */
export function applyServerErrors<T extends FieldValues>(error: unknown, setError: UseFormSetError<T>, fields: readonly string[]): string | null {
  if (!(error instanceof ApiError)) return messageFor(error);
  let placed = false;
  const serverFieldAlias: Record<string, string> = { newPassword: 'password' };
  for (const [field, code] of Object.entries(error.fieldErrors)) {
    const target = serverFieldAlias[field] ?? field;
    if (fields.includes(target)) {
      setError(target as Path<T>, { message: messageForCode(code) });
      placed = true;
    }
  }
  const codeField = CODE_FIELD[error.code];
  if (codeField && fields.includes(codeField)) {
    setError(codeField as Path<T>, { message: messageForCode(error.code) });
    return null;
  }
  return placed ? null : messageFor(error);
}
