import { ApiError } from './client';

const MESSAGES: Record<string, string> = {
  INVALID_CREDENTIALS: 'Email hoặc mật khẩu không đúng.',
  REVIEWER_ONLY: 'Tài khoản này không có quyền vào trang này. Hãy dùng app Secure Shark.',
  RATE_LIMITED: 'Bạn thao tác quá nhanh. Thử lại sau ít phút.',
  VALIDATION_FAILED: 'Thông tin chưa hợp lệ.',
  MALFORMED_REQUEST: 'Yêu cầu không hợp lệ.',
  INVALID_REFRESH_TOKEN: 'Phiên đã hết hạn. Hãy đăng nhập lại.',
  REFRESH_TOKEN_REUSED: 'Phiên đã bị kết thúc vì lý do an toàn. Hãy đăng nhập lại.',
  CSRF_HEADER_MISSING: 'Yêu cầu bị chặn vì không đến từ trang này.',
  FORBIDDEN: 'Tài khoản của bạn không có quyền làm việc này.',
  FLAG_VERSION_CONFLICT: 'Flag vừa được người khác đổi. Danh sách đã được tải lại, bạn xem rồi thử lại.',
  FLAG_REASON_INVALID: 'Lý do cần từ 3 đến 200 ký tự.',
  FLAG_NOT_FOUND: 'Không tìm thấy flag này.',
  NETWORK: 'Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.',
};

/** Vietnamese message for an error; never shows server internals. */
export function messageFor(error: unknown): string {
  if (!(error instanceof ApiError)) return 'Đã có lỗi xảy ra. Thử lại sau.';
  if (error.code === 'LOGIN_LOCKED') {
    const minutes = error.retryAfterSeconds ? Math.max(1, Math.ceil(error.retryAfterSeconds / 60)) : 15;
    return `Sai mật khẩu quá nhiều lần. Thử lại sau ${minutes} phút.`;
  }
  if (MESSAGES[error.code]) return MESSAGES[error.code];
  if (error.status >= 500) return 'Máy chủ đang gặp sự cố. Thử lại sau.';
  return 'Đã có lỗi xảy ra. Thử lại sau.';
}
