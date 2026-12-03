/** Shapes of the platform API (apps/platform features auth, payee, notification). */

export type Role = 'USER' | 'REVIEWER' | 'ADMIN';

export interface UserSummary {
  id: string;
  email: string;
  emailVerified: boolean;
  username: string | null;
  accountNumber: string;
  role: Role;
}

export interface TokenResponse {
  tokenType: 'Bearer';
  accessToken: string;
  accessTokenExpiresIn: number;
  refreshToken: string;
  refreshTokenExpiresAt: string;
  user: UserSummary;
}

export interface Me {
  id: string;
  email: string;
  emailVerified: boolean;
  username: string | null;
  usernameRequired: boolean;
  /** When the username may be changed again (ISO time); null = now. */
  usernameChangeAvailableAt: string | null;
  /** Path on the API ("/v1/accounts/…/avatar?v=…"), or null when there is no avatar. */
  avatarUrl: string | null;
  accountNumber: string;
  qrPayload: string;
  balanceMinor: number;
  pinSet: boolean;
  hasPassword: boolean;
  googleLinked: boolean;
}

export interface Recipient {
  accountNumber: string;
  username: string | null;
  avatarUrl: string | null;
  self: boolean;
}

/** One row of the live recipient search. */
export interface SearchResult {
  accountNumber: string;
  username: string | null;
  avatarUrl: string | null;
}

export type UsernameReason = 'INVALID' | 'RESERVED' | 'TAKEN';

export interface UsernameAvailability {
  username: string;
  available: boolean;
  reason: UsernameReason | null;
}

export interface Payee {
  id: string;
  accountNumber: string;
  username: string | null;
  avatarUrl: string | null;
  nickname: string | null;
  createdAt: string;
}

export interface GoogleChallenge {
  challengeId: string;
  nonce: string;
  expiresAt: string;
}

export type DevicePlatform = 'ANDROID' | 'IOS';

/** Mobile features an admin can switch off from the review console (GET /v1/features). */
export type FeatureKey =
  | 'REGISTRATION'
  | 'GOOGLE_SIGN_IN'
  | 'RECIPIENT_SEARCH'
  | 'QR_SCAN'
  | 'AVATAR_UPLOAD'
  | 'USERNAME_CHANGE'
  | 'PUSH_NOTIFICATIONS'
  | 'CHAT'
  | 'CHAT_SCAN'
  | 'ASSISTANT'
  | 'SIGNAL_CALL'
  | 'SIGNAL_SCREEN_CAPTURE'
  | 'PAUSE_CHECK';

export type Features = Record<FeatureKey, boolean>;
