import { useQuery } from '@tanstack/react-query';
import { router } from 'expo-router';

import { fd } from '@/session/session';
import { useSession } from '@/session/store';

/** Query key of the conversation list. */
export const CONVERSATIONS_KEY = 'conversations';

/** "09:41" today, "Hôm qua", or "28/11" for older days. */
export function chatTime(iso: string, now = new Date()): string {
  const at = new Date(iso);
  const sameDay = at.toDateString() === now.toDateString();
  if (sameDay) return at.toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' });
  const yesterday = new Date(now);
  yesterday.setDate(now.getDate() - 1);
  if (at.toDateString() === yesterday.toDateString()) return 'Hôm qua';
  return at.toLocaleDateString('vi-VN', { day: '2-digit', month: '2-digit' });
}

/** Display name of the other member. */
export const peerName = (peer: { username: string | null; accountNumber: string | null; deleted: boolean }) =>
  peer.deleted ? 'Tài khoản đã xoá' : peer.username ? '@' + peer.username : peer.accountNumber ?? 'Người dùng';

function toDataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error ?? new Error('image read failed'));
    reader.readAsDataURL(blob);
  });
}

/** Loads a chat picture through the API client (members only, token-authenticated, cached for the session). */
export function useChatImage(url: string | null) {
  const signedIn = useSession((s) => !!s.accessToken);
  return useQuery({
    queryKey: ['chat-image', url],
    queryFn: async () => toDataUrl(await fd.chatImage(url as string)),
    enabled: !!url && signedIn,
    staleTime: Infinity,
    gcTime: 30 * 60 * 1000,
    retry: 1,
  });
}

/** Opens (creating once) the chat with a username or account number. */
export async function openChat(recipient: string): Promise<void> {
  const conversation = await fd.startChat(recipient);
  router.push({ pathname: '/chat/[id]', params: { id: conversation.id } });
}
