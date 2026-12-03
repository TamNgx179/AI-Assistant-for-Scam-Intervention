import { ApiError } from './errors';

/** Vietnamese text for every stable error code the app can meet. */
const MESSAGES: Record<string, string> = {
  PIN_NOT_SET: 'Bạn cần tạo mã PIN trước khi chuyển tiền.',
  PIN_ALREADY_SET: 'Tài khoản đã có mã PIN. Hãy đăng nhập lại để cập nhật.',
  PIN_TOO_WEAK: 'Mã PIN quá dễ đoán. Chọn mã không lặp và không liên tiếp.',
  PIN_INVALID: 'Mã PIN không đúng.',
  PIN_LOCKED: 'Mã PIN đang tạm khoá do nhập sai nhiều lần.',
  PIN_UNCHANGED: 'Mã PIN mới phải khác mã hiện tại.',
  PIN_RESET_USE_PASSWORD: 'Tài khoản này cần dùng mật khẩu để đặt lại PIN.',
  INSUFFICIENT_BALANCE: 'Số dư không đủ để chuyển tiền.',
  SCREEN_SHARED_AT_CONFIRM: 'Tạm khoá chuyển tiền khi màn hình đang được chia sẻ. Hãy dừng chia sẻ rồi thử lại.',
  AMOUNT_OUT_OF_RANGE: 'Số tiền nằm ngoài hạn mức cho phép.',
  IDEMPOTENCY_KEY_REUSED: 'Thông tin lệnh không khớp. Kiểm tra lịch sử trước khi tạo lệnh mới.',
  IDEMPOTENCY_KEY_IN_PROGRESS: 'Lệnh đang được xử lý. Kiểm tra lại kết quả trước khi gửi tiếp.',
  HOLD_EXPIRED: 'Lệnh đã hết hạn xác minh.',
  RELEASE_NOT_ALLOWED: 'Lệnh chưa đủ điều kiện xác nhận. Hãy kiểm tra trạng thái mới nhất.',
  TRANSFER_STATE_CONFLICT: 'Trạng thái lệnh đã thay đổi. Vui lòng tải lại.',
  VERSION_CONFLICT: 'Lệnh vừa được cập nhật. Vui lòng tải lại.',
  TRANSFER_NOT_FOUND: 'Không tìm thấy giao dịch của bạn.',
  RECIPIENT_UNAVAILABLE: 'Người nhận hiện không thể nhận tiền.',
  TURN_IN_PROGRESS: 'Trợ lý đang xử lý câu trả lời. Vui lòng tải lại sau ít giây.',
  TURN_CONFLICT: 'Câu hỏi đã thay đổi. Hãy tải lại trước khi trả lời.',
  RECOVERY_UNAVAILABLE: 'Chưa lưu được thông tin khôi phục. Lệnh chưa được gửi.',
  NETWORK: 'Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.',
  SESSION_EXPIRED: 'Phiên đăng nhập đã hết. Vui lòng đăng nhập lại.',
  INVALID_CREDENTIALS: 'Email hoặc mật khẩu không đúng.',
  LOGIN_LOCKED: 'Bạn nhập sai quá nhiều lần. Tài khoản tạm khoá đăng nhập.',
  RATE_LIMITED: 'Bạn thao tác quá nhanh. Vui lòng thử lại sau.',
  EMAIL_TAKEN: 'Email này đã được đăng ký.',
  EMAIL_INVALID: 'Email không hợp lệ.',
  USERNAME_TAKEN: 'Username này đã có người dùng.',
  USERNAME_INVALID: 'Username dài 3–30 ký tự, gồm chữ thường, số, dấu chấm, gạch dưới và bắt đầu bằng chữ.',
  USERNAME_ALREADY_SET: 'Tài khoản đã có username.',
  USERNAME_RESERVED: 'Username này không dùng được.',
  USERNAME_UNCHANGED: 'Đây đã là username của bạn.',
  USERNAME_CHANGE_TOO_SOON: 'Username chỉ đổi được 1 lần mỗi 30 ngày.',
  CURRENT_PASSWORD_INVALID: 'Mật khẩu hiện tại không đúng.',
  PASSWORD_UNCHANGED: 'Mật khẩu mới phải khác mật khẩu hiện tại.',
  PASSWORD_NOT_SET: 'Tài khoản đăng nhập bằng Google nên không có mật khẩu để đổi.',
  AVATAR_INVALID: 'Ảnh không hợp lệ. Chọn ảnh JPEG hoặc PNG dưới 1 MB.',
  DELETION_CONFIRMATION_INVALID: 'Thông tin xác nhận không đúng.',
  PASSWORD_TOO_SHORT: 'Mật khẩu phải có ít nhất 8 ký tự.',
  PASSWORD_TOO_LONG: 'Mật khẩu quá dài (tối đa 72 ký tự).',
  PASSWORD_NEEDS_LETTER: 'Mật khẩu phải có ít nhất một chữ cái.',
  PASSWORD_NEEDS_DIGIT: 'Mật khẩu phải có ít nhất một chữ số.',
  PASSWORD_INVALID_CHARACTERS: 'Mật khẩu không được bắt đầu / kết thúc bằng khoảng trắng.',
  OTP_INVALID: 'Mã OTP sai hoặc đã hết hạn.',
  GOOGLE_TOKEN_INVALID: 'Không xác minh được tài khoản Google. Thử lại.',
  // P23c: separate codes for client-side failures, same words for the user.
  GOOGLE_NO_ID_TOKEN: 'Không xác minh được tài khoản Google. Thử lại.',
  GOOGLE_DEVELOPER_ERROR: 'Không xác minh được tài khoản Google. Thử lại.',
  GOOGLE_CHALLENGE_INVALID: 'Phiên đăng nhập Google đã hết hạn. Thử lại.',
  GOOGLE_ACCOUNT_CONFLICT: 'Email này đã gắn với một tài khoản Google khác.',
  GOOGLE_UNAVAILABLE: 'Chưa đăng nhập Google được trên máy này.',
  GOOGLE_NOT_CONFIGURED: 'Đăng nhập Google chưa được cấu hình cho bản build này.',
  GOOGLE_PLAY_SERVICES_UNAVAILABLE: 'Máy chưa có Google Play Services.',
  ACCOUNT_NOT_FOUND: 'Không tìm thấy tài khoản.',
  LOOKUP_QUERY_INVALID: 'Nhập username, số tài khoản 10 số hoặc quét mã QR Secure Shark.',
  PAYEE_EXISTS: 'Người này đã có trong danh bạ.',
  PAYEE_LIMIT_REACHED: 'Danh bạ đã đủ 50 người. Xoá bớt rồi thêm lại.',
  PAYEE_SELF: 'Bạn không thể tự thêm mình vào danh bạ.',
  PAYEE_NOT_FOUND: 'Người này không còn trong danh bạ.',
  PAYEE_NAME_INVALID: 'Tên gợi nhớ dài 1–80 ký tự.',
  FORBIDDEN: 'Tài khoản không có quyền thực hiện thao tác này.',
  ASSISTANT_TEXT_INVALID: 'Câu hỏi cần từ 1 đến 1000 ký tự.',
  ASSISTANT_PENDING: 'Câu hỏi này đang được trả lời. Bạn đợi một chút nhé.',
  FEATURE_DISABLED: 'Tính năng này đang tạm tắt. Bạn thử lại sau nhé.',
  REVIEWER_ACCOUNT: 'Tài khoản kiểm duyệt dùng trang web review, không dùng app.',
};

export function messageFor(error: unknown): string {
  if (error instanceof ApiError) {
    const base = MESSAGES[error.code] ?? (error.status >= 500 ? 'Máy chủ đang gặp sự cố. Thử lại sau.' : 'Có lỗi xảy ra. Thử lại.');
    if ((error.code === 'RATE_LIMITED' || error.code === 'LOGIN_LOCKED' || error.code === 'PIN_LOCKED') && error.retryAfterSeconds) {
      const minutes = Math.ceil(error.retryAfterSeconds / 60);
      return `${base} Thử lại sau ${minutes} phút.`;
    }
    return base;
  }
  return 'Có lỗi xảy ra. Thử lại.';
}

export const messageForCode = (code: string) => MESSAGES[code] ?? 'Giá trị không hợp lệ.';
