/** Shapes of the platform API (apps/platform features auth, payee, notification). */

export type Role = 'USER' | 'REVIEWER';

export interface UserSummary {
  id: string;
  displayName: string;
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
  displayName: string;
  username: string | null;
  usernameRequired: boolean;
  accountNumber: string;
  qrPayload: string;
  balanceMinor: number;
  hasPassword: boolean;
  googleLinked: boolean;
}

export interface Recipient {
  accountNumber: string;
  username: string | null;
  displayName: string;
  self: boolean;
}

export interface Payee {
  id: string;
  accountNumber: string;
  username: string | null;
  displayName: string;
  nickname: string | null;
  createdAt: string;
}

export interface GoogleChallenge {
  challengeId: string;
  nonce: string;
  expiresAt: string;
}

export type DevicePlatform = 'ANDROID' | 'IOS';
