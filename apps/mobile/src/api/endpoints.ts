import type { ApiClient } from './client';
import type { DevicePlatform, Features, GoogleChallenge, Me, Payee, Recipient, SearchResult, TokenResponse, UsernameAvailability } from './types';

const PUBLIC = { auth: false } as const;

/** Every platform route the app uses, one function each. */
export function endpoints(api: ApiClient) {
  return {
    register: (body: { email: string; password: string; username: string }) =>
      api.post<TokenResponse>('/v1/auth/register', body, PUBLIC),
    login: (body: { email: string; password: string }) => api.post<TokenResponse>('/v1/auth/login', body, PUBLIC),
    googleStart: () => api.post<GoogleChallenge>('/v1/auth/google/start', {}, PUBLIC),
    google: (body: { challengeId: string; idToken: string }) => api.post<TokenResponse>('/v1/auth/google', body, PUBLIC),
    requestOtp: (email: string) => api.post<void>('/v1/auth/password/otp', { email }, PUBLIC),
    verifyOtp: (body: { email: string; otp: string }) => api.post<void>('/v1/auth/password/otp/verify', body, PUBLIC),
    resetPassword: (body: { email: string; otp: string; newPassword: string }) =>
      api.post<void>('/v1/auth/password/reset', body, PUBLIC),
    refresh: (refreshToken: string) => api.post<TokenResponse>('/v1/auth/refresh', { refreshToken }, PUBLIC),
    logout: (refreshToken: string) => api.post<void>('/v1/auth/logout', { refreshToken }),

    features: () => api.get<{ features: Partial<Features> }>('/v1/features', PUBLIC),

    me: () => api.get<Me>('/v1/me'),
    usernameAvailable: (username: string) =>
      api.get<UsernameAvailability>(`/v1/auth/username-available?username=${encodeURIComponent(username)}`, PUBLIC),
    setUsername: (username: string) => api.put<Me>('/v1/me/username', { username }),
    setAvatar: (imageBase64: string) => api.put<Me>('/v1/me/avatar', { imageBase64 }),
    removeAvatar: () => api.delete<void>('/v1/me/avatar'),
    changePassword: (body: { currentPassword: string; newPassword: string }) =>
      api.post<TokenResponse>('/v1/me/password', body),
    deleteAccount: (body: { password?: string; confirmation?: string }) => api.post<void>('/v1/me/deletion', body),
    /** An avatar path from the API ("/v1/accounts/…/avatar?v=…"), fetched with the session like any call. */
    avatar: (path: string) => api.get<Blob>(path, { responseType: 'blob' }),
    search: (q: string) => api.get<SearchResult[]>(`/v1/accounts/search?q=${encodeURIComponent(q)}`),
    lookup: (q: string) => api.get<Recipient>(`/v1/accounts/lookup?q=${encodeURIComponent(q)}`),

    payees: () => api.get<Payee[]>('/v1/payees'),
    addPayee: (recipient: string, nickname?: string) =>
      api.post<Payee>('/v1/payees', { recipient, ...(nickname ? { nickname } : {}) }),
    removePayee: (id: string) => api.delete<void>(`/v1/payees/${encodeURIComponent(id)}`),

    registerDevice: (token: string, platform: DevicePlatform) => api.post<void>('/v1/devices', { token, platform }),
    unregisterDevice: (token: string) => api.delete<void>('/v1/devices', { token }),
    sendTestPush: () => api.post<void>('/v1/devices/test'),
  };
}

export type Endpoints = ReturnType<typeof endpoints>;
