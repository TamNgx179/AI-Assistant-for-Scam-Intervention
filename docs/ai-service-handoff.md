# Ghi chú cho đội AI-service

Tài liệu này dành cho các bạn làm **ai-service**. Phía platform (Java Spring Boot) chưa biết các bạn sẽ chốt cách làm thế nào, nên ghi chú này **không áp đặt cách làm bên trong**. Nó chỉ liệt kê những gì platform cần để chạy đúng, những gì các bạn được tự quyết, và những gì cần báo lại để platform viết adapter khớp với bên các bạn.

Cập nhật 26/11/2026. Sản phẩm tên **Secure Shark**: một ví điện tử nội bộ, người dùng chuyển tiền cho người dùng khác trong app (theo username, số tài khoản 10 số hoặc mã QR), không nối ngân hàng thật.

Phía platform đã có:
- contract gRPC bản nháp [`proto/ai/v1/risk.proto`](../proto/ai/v1/risk.proto);
- adapter `GrpcAiRiskAdapter` (deadline, circuit breaker, bulkhead);
- stub Node để chạy thử.

Luồng chuyển tiền gọi AI thật sẽ được làm ở P12–P14.

Đọc kèm: [architecture.md](architecture.md) (mục "Hợp đồng giao tiếp" và "Luồng 0–2") và [spec.md](spec.md) (rule 5, 6, 9, 11, 13, 31–36).

## 1. Ai-service làm gì trong hệ thống

Platform theo dõi hành vi người dùng trong lúc họ chuyển tiền và hỏi AI ba việc:

| Việc | Khi nào platform gọi | Platform cần nhận lại |
| --- | --- | --- |
| **Chấm hành vi theo phiên** (RPC `ScoreSession`) | Chạy nền, nhiều lần trong một phiên, mỗi khi app gửi lô tín hiệu mới | Mức rủi ro, các dấu hiệu bị hối thúc, có cần can thiệp ngay không, câu hỏi đầu nếu cần |
| **Chấm khi bấm chuyển** (RPC `Assess`) | Chỉ khi điểm phiên thiếu hoặc đã cũ | Mức rủi ro, có cần giữ lệnh không, câu hỏi đầu |
| **Hội thoại xác minh** (RPC `Converse`, tối đa 6 lượt) | Mỗi câu trả lời của người dùng khi lệnh đang bị giữ | Câu hỏi tiếp theo, hoặc đóng hội thoại kèm khuyến nghị |

**AI chỉ đưa khuyến nghị.** Thả hay giữ tiền là platform quyết định. Ai-service không có quyền chuyển tiền, không đọc ghi database của platform và không gọi ngược vào platform.

## 2. Phần các bạn tự quyết

- **Ngôn ngữ và framework:** Python, Node hay gì cũng được.
- **Cách phát hiện:** luật, mô hình ML, LLM, hoặc kết hợp. Gọi OpenAI hay mô hình nào cũng được.
- **Prompt, đặc trưng, cách huấn luyện và đánh giá mô hình.**
- **Trạng thái phiên phía AI:** giữ hay không, giữ ở đâu.
- **Chia nhỏ hay gộp:** một process hay nhiều, một hàm hay nhiều hàm.
- **Tên hàm, tên field và cấu trúc message.** Các tên trong `risk.proto` là bản nháp phía platform đang dùng cho stub và adapter; đổi được trước khi chốt.
- **Giao thức:** platform đang thiết kế theo **gRPC** (vì có deadline và kiểu dữ liệu rõ). Nếu các bạn muốn dùng REST thì vẫn được, chỉ cần báo sớm để platform đổi adapter.

Platform sẽ viết adapter theo contract các bạn chốt. Phần nghiệp vụ còn lại của platform không bị ảnh hưởng.

## 3. Những điều platform cần để chạy đúng

Đây là yêu cầu để hệ thống đạt mục tiêu "chuyển tiền gần như tức thì". Nếu bên các bạn không đạt được con số nào, cứ báo con số thực tế để platform chỉnh, đừng cố gượng.

| Yêu cầu | Mục tiêu platform đang đặt | Vì sao |
| --- | --- | --- |
| Thời gian chấm theo phiên | ≤ 300 ms | Chạy nền liên tục, nhiều phiên cùng lúc |
| Thời gian chấm khi bấm chuyển | ≤ 800 ms | Nằm trên đường người dùng chờ |
| Thời gian một lượt hội thoại | ≤ 4 s | Người dùng đang đọc câu hỏi |
| Kết quả có cấu trúc | Mức rủi ro dạng enum (ví dụ `LOW`/`MEDIUM`/`HIGH`), cờ can thiệp dạng bool, câu hỏi dạng text, mã lý do dạng danh sách | Platform không parse văn bản tự do |
| Gọi lặp an toàn | Gọi lại cùng `(session_id, seq)` hoặc `(transfer_id, turn_seq)` không làm lệch trạng thái | Platform có thể retry khi timeout |
| Health check | Một endpoint hoặc gRPC health để Docker và Prometheus kiểm tra | Phát hiện ai-service chết |
| Đóng gói | Có `Dockerfile` và file `.env.example` (chỉ tên biến) | Chạy chung `docker compose` với platform |
| Bộ nhớ | Platform đang chừa khoảng 160 MB | Cả hệ thống chạy trên một máy nhỏ. Cần nhiều hơn thì báo sớm |
| Dữ liệu cá nhân | Không log số tài khoản đầy đủ, nội dung trả lời hay token. Nếu gửi dữ liệu cho bên thứ ba (OpenAI…), ghi rõ gửi những gì | An toàn dữ liệu và trình bày với giám khảo |

## 4. Platform xử lý thế nào khi AI chậm hoặc lỗi

Để các bạn yên tâm tối ưu theo cách riêng, đây là cách platform tự bảo vệ:

- **Quá thời gian hoặc lỗi:** platform bỏ kết quả và **giữ lệnh** (fail closed). Sau đó hỏi bằng bộ câu hỏi dự phòng có sẵn trong platform. Kết quả AI đến muộn sẽ bị bỏ.
- **Lỗi liên tục:** circuit breaker ngừng gọi AI trong 30 giây, sau đó thử lại.
- **Giới hạn chấm điểm:** tối đa 1 lần mỗi 3 giây và 20 lần mỗi phiên; tối đa 32 lời gọi chấm nền đồng thời. Quá thì bỏ lượt.
- **Dữ liệu sai định dạng:** coi như lỗi, giữ lệnh.

Nghĩa là AI chậm hay lỗi **không bao giờ làm tiền bị chuyển sai**, chỉ làm người dùng bị hỏi xác minh nhiều hơn.

## 5. Dữ liệu platform có thể gửi sang

Platform chỉ gửi metadata hành vi, không gửi nội dung gõ phím, tin nhắn hay danh bạ. Tên field dưới đây theo bản nháp `risk.proto`.

| RPC | Platform gửi | Platform cần nhận |
| --- | --- | --- |
| `ScoreSession` | `session_id`; `user_context` (`is_new_payee`, `amount_vs_baseline`, có thể thiếu); `events[]` (`type`, `at_ms`, `values` là vài số nhỏ); `last_seq` | `risk_level`, `pressure_signals[]`, `interrupt`, `first_question` (bắt buộc khi `interrupt`) |
| `Assess` | `transfer_id`, `amount_minor` (đồng), `is_new_payee`, `amount_vs_baseline`, `signals` (`time_to_confirm_ms`, `account_pasted`, `background_count`, `confirm_tap_count`), `note` (ghi chú chuyển tiền) | `risk_level`, `interrupt`, `first_question`, `reason_codes[]` |
| `Converse` | `transfer_id`, `turn_seq`, `history[]` (`turn_seq`, `question`, `answer`, cũ nhất trước), `answer` | Đúng một trong hai: `next_question`, hoặc `close.recommendation` (`RELEASE_OK` / `CANCEL_SUGGESTED` / `UNSURE`); kèm `reason_codes[]` |

Ghi chú:

- **Loại sự kiện trong phiên:** `screen_view`, `field_paste`, `amount_edit`, `payee_change`, `app_background`, `app_foreground`, `call_active` (chỉ khi người dùng cấp quyền), `confirm_tap`, `idle`.
- **`is_new_payee` và `amount_vs_baseline` do server tính:**
  - người nhận "quen" chỉ khi đã có lệnh chuyển thành công tới đúng người đó; lưu danh bạ không tính;
  - `amount_vs_baseline` là số tiền chia cho mức thường ngày (1.0 = bình thường).
- **Không gửi:** số tài khoản, username, email hay tên người nhận. AI không cần chúng để chấm, và platform không muốn dữ liệu cá nhân rời khỏi hệ thống.

Bên các bạn cần thêm dữ liệu nào thì báo, platform xem có thu được không.

## 6. Cách bàn giao

1. Chốt contract: viết file `.proto` vào `proto/ai/v1/` (nếu dùng gRPC), hoặc gửi mô tả endpoint REST. Kèm ví dụ request và response cho từng hàm.
2. Đặt code ai-service trong `apps/ai-service/` của repo này, hoặc dùng repo riêng rồi gửi link.
3. Từ lúc chốt, mọi thay đổi phá vỡ contract thì tăng version (`ai.v2`) và báo trước, không sửa nghĩa field cũ.
4. Trong lúc chờ, platform dùng bản stub trong `stubs/ai-stub/` theo bản nháp ở mục 1. Khi contract thật có, platform cập nhật stub và adapter cho khớp.

### Bản nháp contract hiện có

Platform đã viết bản nháp gRPC ở [`proto/ai/v1/risk.proto`](../proto/ai/v1/risk.proto) (package `ai.v1`, service `RiskService`, 3 RPC `ScoreSession`, `Assess`, `Converse`). Đây là điểm xuất phát để các bạn sửa, không phải yêu cầu bắt buộc. Một số quy ước đang dùng:

- Mức rủi ro là enum `RISK_LEVEL_LOW` / `MEDIUM` / `HIGH`; khuyến nghị đóng hội thoại là `RECOMMENDATION_RELEASE_OK` / `CANCEL_SUGGESTED` / `UNSURE`. Giá trị `*_UNSPECIFIED` (số 0) luôn bị platform coi là trả lời hỏng.
- `interrupt = true` thì phải có `first_question`, nếu không cũng bị coi là trả lời hỏng.
- `ConverseResponse` trả đúng một trong hai: `next_question` hoặc `close`.
- Tiền là `int64` theo đồng.
- Option `java_package` chỉ ảnh hưởng code Java của platform; ngôn ngữ khác bỏ qua.

Stub tham khảo ở [`stubs/ai-stub/`](../stubs/ai-stub/) (Node, đọc thẳng file proto, có gRPC health `grpc.health.v1`). Chạy thử:

```bash
cd stubs/ai-stub && npm ci && npm start          # nghe 127.0.0.1:50051
AI_STUB_DELAY_MS=900 npm start                   # giả lập trả lời chậm
AI_STUB_MODE=invalid npm start                   # giả lập trả lời hỏng (hoặc error)
```

Platform gọi với deadline 300 ms / 800 ms / 4 s (cấu hình `app.ai.deadlines`), qua circuit breaker (cửa sổ 20 lời gọi, mở khi lỗi ≥ 50% hoặc chậm ≥ 80%, mở 30 s) và bulkhead 20 lời gọi đồng thời (mục 4). Ai-service thật chỉ cần nghe ở một địa chỉ gRPC; platform trỏ tới bằng biến `AI_SERVICE_TARGET` (ví dụ `static://ai-service:50051`).

## 7. Cần các bạn trả lời

- [ ] Dùng gRPC hay REST?
- [ ] Danh sách hàm, input và output thực tế (kèm ví dụ).
- [ ] Thời gian phản hồi đo được của từng hàm (p50 và p95).
- [ ] Ai-service có tự giữ trạng thái phiên không, hay mỗi lần platform phải gửi đủ lịch sử?
- [ ] Có gọi dịch vụ bên ngoài (OpenAI…) không? Gửi những dữ liệu gì?
- [ ] Cần bao nhiêu RAM và CPU khi chạy?
- [ ] Biến môi trường cần có (chỉ tên, không gửi giá trị).
- [ ] Code nằm ở `apps/ai-service/` hay repo riêng?
