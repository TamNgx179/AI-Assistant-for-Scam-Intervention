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
  REQUEST_TIMEOUT: 'Máy chủ phản hồi quá lâu. Thử tải lại.',
  REVIEW_FILTER_INVALID: 'Bộ lọc chưa hợp lệ. Kiểm tra trạng thái, rủi ro và khoảng ngày.',
  REVIEW_LIMIT_INVALID: 'Số lệnh mỗi trang chưa hợp lệ.',
  REVIEW_CURSOR_INVALID: 'Vị trí trang không còn hợp lệ với bộ lọc. Hãy về trang đầu.',
  REVIEW_TRANSFER_NOT_FOUND: 'Chưa tìm thấy lệnh này trong dữ liệu review.',
  REVIEW_UNAVAILABLE: 'Dữ liệu review tạm thời chưa đọc được. Thử tải lại.',
  APPEAL_INPUT_INVALID: 'Kiểm tra lựa chọn và lý do từ 10 đến 500 ký tự.',
  APPEAL_NOT_FOUND: 'Yêu cầu xem xét đã thay đổi. Tải lại trước khi xử lý.',
  APPEAL_ALREADY_RESOLVED: 'Yêu cầu đã được xử lý. Tải lại để xem quyết định.',
  APPEAL_ALREADY_EXISTS: 'Lệnh này đã có yêu cầu xem xét.',
  VERSION_CONFLICT: 'Trạng thái lệnh vừa thay đổi. Tải lại rồi kiểm tra trước khi xử lý.',
  TRANSFER_STATE_CONFLICT: 'Lệnh không còn ở trạng thái cho phép thao tác này.',
  HOLD_EXPIRED: 'Lệnh đã hết hạn giữ. Không thể cho phép xác nhận hoặc huỷ lại.',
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
