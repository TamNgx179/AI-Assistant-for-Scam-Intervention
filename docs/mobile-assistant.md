# Trợ lý AI trên Secure Shark (Part 19)

## Người dùng

**Trợ lý AI** được ghim ở đầu tab **Tin nhắn**, và trên trang chủ có **nút tròn nổi ở góc phải dưới**, ngay trên thanh điều hướng (như nút chat trên các trang web); bấm vào là mở chat với trợ lý. Màn trò chuyện giống một cuộc chat:

- thẻ giới thiệu: trợ lý làm được gì, lời nhắc trợ lý chỉ đưa lời khuyên (không thay ngân hàng hay công an), không gửi OTP, mật khẩu, mã PIN, và số tài khoản, số điện thoại, email được che trước khi gửi cho AI;
- câu hỏi gợi ý khi chưa có lịch sử: "Tin nhắn này có phải lừa đảo?", "Các kiểu lừa đảo phổ biến", "Bị đòi mã OTP thì làm gì?", "Lỡ chuyển tiền cho kẻ gian thì làm gì?";
- câu hỏi hiện ngay, ba chấm "đang trả lời" cho tới khi có câu trả lời, gợi ý hỏi tiếp dưới câu trả lời mới nhất;
- câu hỏi gửi lỗi giữ nguyên, bấm "Gửi lại" dùng đúng mã cũ nên không bị trùng;
- menu **Xoá lịch sử** (có xác nhận) xoá vĩnh viễn mọi câu hỏi và trả lời của chính mình.

Cờ `ASSISTANT` tắt: không hỏi được, mục ghim và nút nổi trên trang chủ ẩn, màn trợ lý báo "đang tạm tắt"; xoá lịch sử vẫn được.

## Dữ liệu gửi cho AI

- Câu hỏi mới và tối đa 10 tin gần nhất của chính người đó với trợ lý, đều đã che như chat (số ≥ 9 chữ số → `[SO]`, email → `[EMAIL]`, link chỉ giữ tên miền).
- Người dùng được gọi bằng mã băm `user_ref`. Không gửi tên, số tài khoản, số dư, giao dịch, tin nhắn với người khác, quy tắc phát hiện, ngưỡng hay điểm rủi ro.
- Câu hỏi được lưu nguyên văn để người dùng xem lại; chỉ bản gửi AI là bản đã che.

## Khi AI không trả lời được

Timeout (8 s), lỗi, breaker mở, quá nhiều lời gọi cùng lúc, hoặc câu trả lời rỗng / quá 2000 ký tự / quá 3 gợi ý / gợi ý quá 80 ký tự → platform trả lời bằng lời khuyên chung theo từ khoá trong câu hỏi (OTP / mật khẩu, giả danh công an–ngân hàng, việc nhẹ lương cao, đầu tư, vay, đường dẫn lạ, đã lỡ chuyển tiền, chung), kèm câu "Trợ lý AI đang bận nên đây là lời khuyên chung", đánh dấu `fallback`. Lời khuyên không bao giờ khẳng định chắc chắn là lừa đảo hay không.

## API (USER)

- `GET /v1/assistant/messages?before=&limit=` (1–50, mặc định 30): tin của chính mình, cũ trước mới sau trong trang, `hasOlder`.
- `POST /v1/assistant/messages {clientMessageId, text}`: `201 {question, answer}`; gửi lại cùng `clientMessageId` → `200` với cặp đã lưu, không gọi AI lần nữa. `text` 1–1000 ký tự (`400 ASSISTANT_TEXT_INVALID`). Giới hạn 10 câu / phút, 60 câu / ngày (`429 RATE_LIMITED` + `Retry-After`), không lưu gì khi bị giới hạn.
- `DELETE /v1/assistant/messages`: `204`, xoá toàn bộ lịch sử của mình.
- Cờ `ASSISTANT` tắt: `GET` / `POST` trả `403 FEATURE_DISABLED`.

Bảng `assistant_message` (V16) xoá theo tài khoản (`ON DELETE CASCADE`). Cấu hình: `app.assistant.*` (giới hạn, số tin lịch sử), `app.ai.deadlines.assistant`, `app.ai.bulkhead.assistant-concurrent-calls`.

## Kiểm tra

- Backend: `./gradlew test --tests '*AssistantIT' --tests '*AssistantFallbackTest' --tests '*AssistantReplyValidationTest'` (PostgreSQL / Redis thật qua Testcontainers, AI là gRPC giả lập trong tiến trình).
- Stub: `cd stubs/ai-stub && node --test`.
- Mobile: `cd apps/mobile && npx jest src/features/assistant`.

Phần trả lời của trợ lý (mô hình, prompt, guardrail, đánh giá) do đội AI làm: [ai-assistant-handoff.md](ai-assistant-handoff.md).
