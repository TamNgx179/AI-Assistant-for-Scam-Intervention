import type { CheckAnswer, PrecheckChatReply, Transfer, TransferIntent, TransferPrecheck, TransferSignals, SessionBatch, BehaviourEvent } from './transferTypes';
import type { AssistantExchange, AssistantPage } from './assistantTypes';
import type { ChatMessage, Conversation, MessagePage, ScanSettings } from './chatTypes';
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

    createPin: (pin: string) => api.put<void>('/v1/me/pin',{pin}),
    changePin: (body: {currentPin:string;newPin:string}) => api.post<void>('/v1/me/pin/change',body),
    resetPin: (body: {newPin:string;password?:string;otp?:string}) => api.post<void>('/v1/me/pin/reset',body),
    pinResetOtp: () => api.post<void>('/v1/me/pin/reset/otp',{}),
    openBehaviour: () => api.post<{sessionId:string;expiresAt:string}>('/v1/sessions',{}),
    signals: (id:string,seq:number,events:BehaviourEvent[]) => api.post<SessionBatch>('/v1/sessions/'+encodeURIComponent(id)+'/signals',{seq,events}),
    createTransfer: (intent:TransferIntent,pin:string) => api.post<Transfer>('/v1/transfers',{
      recipient:intent.recipient,amountMinor:intent.amountMinor,note:intent.note,signals:intent.signals,sessionId:intent.sessionId,pin,
      pauseAnswer:intent.pauseAnswer,precheckId:intent.precheckId
    },{idempotencyKey:intent.key}),
    // P28a: would this transfer pause before the PIN? Writes nothing on the server.
    precheckTransfer: (body:{recipient:string;amountMinor:number;signals:TransferSignals;sessionId?:string}) =>
      api.post<TransferPrecheck>('/v1/transfers/precheck',body),
    // P29 addendum: the assistant's check of a WARN / HIGH precheck. No body opens it (greeting and
    // question 1); then a button answer (choice) or the user's own words (message).
    precheckAssistant: (id:string,answer:{choice?:CheckAnswer;message?:string}={}) =>
      api.post<PrecheckChatReply>('/v1/transfers/precheck/'+encodeURIComponent(id)+'/assistant',answer),
    transfer: (id:string,signal?:AbortSignal) => api.get<Transfer>('/v1/transfers/'+encodeURIComponent(id),{signal}),
    // P18 chat
    startChat: (recipient: string) => api.post<Conversation>('/v1/conversations', { recipient }),
    conversations: (cursor?: string, signal?: AbortSignal) =>
      api.get<{ items: Conversation[]; nextCursor: string | null }>('/v1/conversations' + (cursor ? '?cursor=' + encodeURIComponent(cursor) : ''), { signal }),
    conversation: (id: string, signal?: AbortSignal) => api.get<Conversation>('/v1/conversations/' + encodeURIComponent(id), { signal }),
    messages: (id: string, page: { before?: number; after?: number }, signal?: AbortSignal) =>
      api.get<MessagePage>('/v1/conversations/' + encodeURIComponent(id) + '/messages'
        + (page.after != null ? '?after=' + page.after : page.before != null ? '?before=' + page.before : ''), { signal }),
    sendMessage: (id: string, body: { clientMessageId: string; kind: 'TEXT' | 'IMAGE'; text?: string; imageBase64?: string }) =>
      api.post<ChatMessage>('/v1/conversations/' + encodeURIComponent(id) + '/messages', body),
    readChat: (id: string, seq: number) => api.put<void>('/v1/conversations/' + encodeURIComponent(id) + '/read', { seq }),
    blockChat: (id: string) => api.post<Conversation>('/v1/conversations/' + encodeURIComponent(id) + '/block', {}),
    unblockChat: (id: string) => api.delete<Conversation>('/v1/conversations/' + encodeURIComponent(id) + '/block'),
    reportChat: (id: string, reason: string, messageId?: string) =>
      api.post<void>('/v1/conversations/' + encodeURIComponent(id) + '/report', { reason, ...(messageId ? { messageId } : {}) }),
    chatImage: (path: string) => api.get<Blob>(path, { responseType: 'blob' }),
    chatScan: () => api.get<ScanSettings>('/v1/me/chat-scan'),
    setChatScan: (enabled: boolean) => api.put<ScanSettings>('/v1/me/chat-scan', { enabled }),
    chatScanNotice: () => api.post<ScanSettings>('/v1/me/chat-scan/notice', {}),
    pairTransfers: (peer: string, cursor?: string, signal?: AbortSignal) =>
      api.get<{ items: Transfer[]; nextCursor: string | null }>('/v1/transfers?limit=25&peer=' + encodeURIComponent(peer)
        + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''), { signal }),
    // P19 safety assistant
    assistantHistory: (before?: number, signal?: AbortSignal) =>
      api.get<AssistantPage>('/v1/assistant/messages' + (before != null ? '?before=' + before : ''), { signal }),
    askAssistant: (body: { clientMessageId: string; text: string }) => api.post<AssistantExchange>('/v1/assistant/messages', body),
    clearAssistant: () => api.delete<void>('/v1/assistant/messages'),
    history: (cursor?:string,signal?:AbortSignal) => api.get<{items:Transfer[];nextCursor:string|null}>('/v1/transfers?limit=25'+(cursor?'&cursor='+encodeURIComponent(cursor):''),{signal}),
    answer: (id:string,turnSeq:number,answer:string) => api.post<Transfer>('/v1/transfers/'+encodeURIComponent(id)+'/answers',{turnSeq,answer}),
    release: (id:string,expectedVersion:number,pin:string) => api.post<Transfer>('/v1/transfers/'+encodeURIComponent(id)+'/release',{expectedVersion,pin}),
    cancel: (id:string,expectedVersion:number) => api.post<Transfer>('/v1/transfers/'+encodeURIComponent(id)+'/cancel',{expectedVersion}),

    registerDevice: (token: string, platform: DevicePlatform) => api.post<void>('/v1/devices', { token, platform }),
    unregisterDevice: (token: string) => api.delete<void>('/v1/devices', { token }),
    sendTestPush: () => api.post<void>('/v1/devices/test'),
  };
}

export type Endpoints = ReturnType<typeof endpoints>;
