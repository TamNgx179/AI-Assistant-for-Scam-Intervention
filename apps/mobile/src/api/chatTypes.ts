/** P18 chat API shapes (mirror ChatDtos on the platform). */
export type ChatRisk = 'LOW' | 'MEDIUM' | 'HIGH';

export interface ChatPeer {
  accountNumber: string | null;
  username: string | null;
  avatarUrl: string | null;
  deleted: boolean;
}

export interface ChatLastMessage {
  seq: number;
  kind: 'TEXT' | 'IMAGE';
  preview: string;
  fromMe: boolean;
  createdAt: string;
}

export interface Conversation {
  id: string;
  peer: ChatPeer;
  lastMessage: ChatLastMessage | null;
  unread: number;
  myReadSeq: number;
  peerReadSeq: number;
  risk: ChatRisk | null;
  blockedByMe: boolean;
  canSend: boolean;
  updatedAt: string;
}

export interface ChatMessage {
  id: string;
  seq: number;
  kind: 'TEXT' | 'IMAGE';
  text: string | null;
  imageUrl: string | null;
  width: number | null;
  height: number | null;
  fromMe: boolean;
  clientMessageId: string | null;
  createdAt: string;
}

export interface MessagePage {
  items: ChatMessage[];
  hasOlder: boolean;
  peerReadSeq: number;
}

export interface ScanSettings {
  enabled: boolean;
  noticeSeen: boolean;
}
