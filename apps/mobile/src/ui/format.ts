/** 50000000 → "50.000.000 ₫" (VND has no minor unit in practice; balanceMinor is whole dong). */
export function formatMoney(amount: number): string {
  const digits = Math.trunc(Math.abs(amount)).toString().replace(/\B(?=(\d{3})+(?!\d))/g, '.');
  return `${amount < 0 ? '-' : ''}${digits} ₫`;
}

/** "1234567890" → "1234 567 890" for reading aloud / copying by eye. */
export function groupAccount(account: string): string {
  return account.length === 10 ? `${account.slice(0, 4)} ${account.slice(4, 7)} ${account.slice(7)}` : account;
}

/** "1234567890" → "1234 ••• 890": enough to recognise, not enough to copy. */
export function maskAccount(account: string): string {
  return account.length === 10 ? `${account.slice(0, 4)} ••• ${account.slice(7)}` : account;
}

/** Up to two initials for an avatar, Vietnamese names included ("Nguyễn Minh Tâm" → "MT"). */
export function initials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  const picked = parts.length === 1 ? [parts[0]] : parts.slice(-2);
  return picked.map((part) => part.charAt(0).toLocaleUpperCase('vi')).join('');
}

/** Greeting by local hour. */
export function greeting(hour = new Date().getHours()): string {
  if (hour < 4) return 'Chào buổi tối';
  if (hour < 11) return 'Chào buổi sáng';
  if (hour < 14) return 'Chào buổi trưa';
  if (hour < 18) return 'Chào buổi chiều';
  return 'Chào buổi tối';
}

/** "2026-12-26T10:00:00Z" → "26/12/2026" in local time (no Intl dependency). */
export function formatDate(iso: string): string {
  const date = new Date(iso);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(date.getDate())}/${pad(date.getMonth() + 1)}/${date.getFullYear()}`;
}
