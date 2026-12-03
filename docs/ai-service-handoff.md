# Ghi chú cho đội AI-service

Tài liệu này dành cho các bạn làm **ai-service**. Phía platform (Java Spring Boot) chưa biết các bạn sẽ chốt cách làm thế nào, nên ghi chú này **không áp đặt cách làm bên trong**. Nó chỉ liệt kê những gì platform cần để chạy đúng, những gì các bạn được tự quyết, và những gì cần báo lại để platform viết adapter khớp với bên các bạn.

Cập nhật 28/11/2026. Sản phẩm tên **Secure Shark**: một ví điện tử nội bộ, người dùng chuyển tiền cho người dùng khác trong app (theo username, số tài khoản 10 số hoặc mã QR), không nối ngân hàng thật.

## Phân công đã chốt với nhóm

**Hai thành viên còn lại phụ trách AI service và toàn bộ nội dung suy luận AI.** Nhóm AI tự chia việc giữa hai người. Chưa có tên hoặc phân công cá nhân trong tài liệu này.

| Bên phụ trách | Công việc và sản phẩm bàn giao |
| --- | --- |
| Hai thành viên AI | Triển khai thực tế ScoreSession, Assess và Converse; phát hiện hành vi bị hối thúc và rủi ro gian lận; chọn đặc trưng, cách kết hợp luật/ML/LLM; prompt và câu hỏi thích ứng; tạo riskLevel, interrupt và recommendation; tích hợp OpenAI API bằng key phía server; quản lý timeout, retry và chi phí API trong AI service |
| Hai thành viên AI | Chọn và xử lý dữ liệu, ghi nguồn/license, chia tập đánh giá, xây ca tiếng Việt, đo chất lượng và độ trễ, kiểm thử prompt injection, hạn chế dữ liệu gửi ra OpenAI và khai báo dữ liệu thực sự được gửi; Dockerfile, cấu hình mẫu và health check của AI service |
| Platform/backend | Thu nhận tín hiệu theo schema, gọi RPC qua adapter, truyền lịch sử hội thoại, kiểm định response theo contract, deadline/circuit breaker/bulkhead, warm-up kết nối, giành lượt và chống xử lý trùng; PIN, quyền sở hữu, luật thả/huỷ, số dư, ledger, outbox và fallback cố định khi phụ thuộc lỗi |
| Platform/backend | Contract và stub phục vụ tích hợp, test server giả lập tại biên gRPC, kiểm thử backend với PostgreSQL/Redis/RabbitMQ và chuẩn bị điểm kết nối tới AI service của hai bạn |

Các file `features/ai/AiClientConfig`, `AiRiskPort` và `GrpcAiRiskAdapter` thuộc lớp tích hợp phía platform. `ScriptedAiConfig` và `stubs/ai-stub` cung cấp kết quả xác định sẵn để kiểm thử. `ScriptedQuestions` chứa câu hỏi dự phòng cố định do platform dùng khi phụ thuộc lỗi. Prompt, mô hình và chính sách hội thoại thích ứng được triển khai trong AI service của hai bạn.

P14 đã kiểm chứng luồng platform qua stub. Chất lượng phát hiện gian lận, nhận biết áp lực và chất lượng hội thoại của AI service thật cần nghiệm thu riêng sau khi hai bạn bàn giao. Mốc 430 test backend và smoke JAR + Node ghi nhận hành vi tích hợp, an toàn giao dịch và khả năng fallback.

Khi bàn giao, hai bạn cung cấp endpoint/giao thức đã thống nhất, phiên bản contract, ví dụ request/response, health check, cách chạy, tên biến môi trường, độ trễ đo được và báo cáo đánh giá dữ liệu. API key được cấu hình phía server qua cơ chế secret của môi trường chạy. Tài liệu bàn giao chỉ chứa tên biến. Hai bên thống nhất thay đổi contract trước khi cập nhật producer/consumer.

Phía platform đã có:
- contract gRPC bản nháp [`proto/ai/v1/risk.proto`](../proto/ai/v1/risk.proto);
- adapter `GrpcAiRiskAdapter` (deadline, circuit breaker, bulkhead);
- stub Node để chạy thử.

Luồng gọi AI phía platform đã có tới P14. Kết nối và nghiệm thu với AI service thật được thực hiện khi hai bạn bàn giao dịch vụ.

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
- **Cách phát hiện:** luật, mô hình ML, LLM, hoặc kết hợp do hai bạn AI thiết kế. Nhóm đã chọn hướng gọi OpenAI API bằng key sẵn có. Hai bạn triển khai client, prompt, cấu hình model và quản lý chi phí trong AI service.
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

Lưu ý cho đội AI: mỗi lần platform khởi động, nó gửi một `ScoreSession` mẫu với `session_id="warm-up"`, một sự kiện `screen_view` và `last_seq=0` (deadline 3 giây) để làm nóng kênh. Cứ trả lời như một lô bình thường, đừng lưu hay tính vào thống kê phiên. Lỗi ở lời gọi này không ảnh hưởng gì.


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

## P14 — cách platform dùng Converse

Platform lưu lịch sử trong PostgreSQL và gửi history của các lượt trước, turnSeq và answer đã lưu tới Converse. Deadline giữ ở 4 giây. Retry cùng lượt dùng kết quả đã lưu, không gọi lại AI nếu lượt đã xong. Process chết có thể khiến cùng lượt được gọi lại sau 10 giây, nên AI service cần xử lý an toàn cặp transferId/turnSeq. Platform kiểm mã sở hữu khi lưu kết quả để loại kết quả từ process cũ.

Converse lỗi, trả kết quả không hợp lệ hoặc Redis tắt khiến intervention chuyển SCRIPTED vĩnh viễn. Hết 6 lượt mà chưa có quyết định phù hợp sẽ đóng UNSURE. AI chỉ trả khuyến nghị, luật thả và PIN do platform kiểm. Payload outbox không chứa câu hỏi, câu trả lời hoặc PIN.

## Part17 mobile boundary
App gửi các sự kiện hành vi dạng số qua session API và hiển thị câu hỏi / recommendation qua transfer API hiện có, không gọi OpenAI trực tiếp. Nhóm AI tiếp tục sở hữu model, prompt và chất lượng tiếng Việt. `call_active` chỉ là trạng thái quan sát được, không phải nội dung cuộc gọi hay bằng chứng gian lận; thiếu tín hiệu không có nghĩa là không có cuộc gọi. Rủi ro trước khi tạo lệnh chỉ là xem trước; hỏi đáp chỉ được lưu từ lượt hiện tại của lệnh HELD. Không có luồng khiếu nại của khách hàng.

## P18 — AnalyzeConversation (việc của đội AI)
RPC mới trong `ai.v1` (không phá vỡ contract cũ): `AnalyzeConversation(AnalyzeConversationRequest) returns (AnalyzeConversationResponse)`, mục tiêu ≤ 3 s, platform đặt deadline 3 s, có circuit breaker riêng.

- **Platform gửi:** `conversation_ref` (mã băm, không phải id người dùng), tối đa 20 dòng `ChatLine { role: CHAT_ROLE_SELF | CHAT_ROLE_OTHER, text, at_ms }`, cũ trước mới sau. SELF là người được bảo vệ (người sẽ thấy cảnh báo); mỗi cuộc trò chuyện được gọi một lần cho mỗi người. Văn bản đã che: số ≥ 9 chữ số → `[SO]`, email → `[EMAIL]`, link → `[LINK tên-miền]`. Không có ảnh, tên, số tài khoản.
- **Platform cần nhận:** `risk_level` LOW / MEDIUM / HIGH (UNSPECIFIED = trả lời hỏng), `reason_codes` nội bộ (không hiện cho người dùng).
- **Chỉ gọi khi** cả hai người bật quét và đã đồng ý; gom tin trong 10 s; tối đa 50 lần / cuộc / ngày. Lỗi, timeout, trả lời hỏng → giữ kết quả cũ, chat vẫn chạy.
- **Platform dùng kết quả:** cảnh báo trong chat cho người được bảo vệ (MEDIUM / HIGH); khi người đó chuyển tiền cho người kia, HIGH → làn đỏ, MEDIUM trong 24 h → giữ lệnh (`CHAT_RISK`).
- **Cần đội AI:** mô hình tiếng Việt cho lừa đảo qua tin nhắn (giả danh, đòi OTP, "tài khoản an toàn", việc nhẹ lương cao, đầu tư…); không suy diễn từ lời của chính người được bảo vệ; độ trễ ≤ 3 s; tập đánh giá. Stub hiện chỉ dò vài cụm từ cố định để demo.

## P19 — AssistantChat (việc của đội AI)
Bàn giao đầy đủ (phân công, luồng, contract, ví dụ, guardrail, bộ đánh giá, cách chạy, checklist): [ai-assistant-handoff.md](ai-assistant-handoff.md).

RPC mới trong `ai.v1` (không phá vỡ contract cũ): `AssistantChat(AssistantChatRequest) returns (AssistantChatResponse)`, mục tiêu ≤ 8 s. Platform đặt deadline 8 s (`app.ai.deadlines.assistant`), circuit breaker riêng và bulkhead riêng (10 lời gọi cùng lúc), để trợ lý chậm không bao giờ chiếm chỗ của quyết định chuyển tiền.

- **Platform gửi:** `user_ref` (mã băm ổn định theo người dùng, không phải id hay số tài khoản), `message` (câu hỏi mới, 1–1000 ký tự), `history` tối đa 10 tin gần nhất của chính người đó với trợ lý (`ASSISTANT_ROLE_USER` / `ASSISTANT_ROLE_ASSISTANT`, cũ trước mới sau), `locale` = `vi`. Mọi văn bản đã che như ChatLine: số ≥ 9 chữ số → `[SO]`, email → `[EMAIL]`, link → `[LINK tên-miền]`.
- **Platform không bao giờ gửi:** tên, số tài khoản, số dư, giao dịch, tin nhắn với người khác, quy tắc phát hiện, ngưỡng, điểm rủi ro hay làn quyết định. Trợ lý không biết và không được tiết lộ cách hệ thống phát hiện lừa đảo.
- **Platform cần nhận:** `answer` (văn bản thuần, không rỗng, ≤ 2000 ký tự sau khi bỏ khoảng trắng hai đầu), `suggestions` tối đa 3 câu hỏi tiếp, mỗi câu ≤ 80 ký tự. Sai bất kỳ điều kiện nào được tính là trả lời hỏng.
- **Khi lỗi, timeout, breaker mở, bulkhead đầy hoặc trả lời hỏng:** platform tự trả lời bằng lời khuyên chung theo chủ đề (OTP / mật khẩu, giả danh công an–ngân hàng, việc nhẹ lương cao, đầu tư, vay, đường dẫn lạ, đã lỡ chuyển tiền, chung), đánh dấu `fallback`, và lưu như câu trả lời thường.
- **Guardrail cần đội AI:** chỉ đưa lời khuyên; không đòi OTP, mật khẩu, PIN hay số tài khoản; không khẳng định chắc chắn "là lừa đảo" hay "không phải lừa đảo"; không hướng dẫn cách lừa người khác; từ chối câu hỏi ngoài chủ đề an toàn tài chính một cách lịch sự; câu trả lời ngắn, tiếng Việt dễ hiểu cho người lớn tuổi. Stub hiện chỉ dò từ khoá để demo (từ P20 không còn tiền tố `[Stub]`).
- **Giới hạn phía platform:** 10 câu / phút và 60 câu / ngày mỗi người; thử lại cùng `clientMessageId` không gọi AI lần nữa.

## P21 — Converse trong chat xác minh (việc của đội AI)

Từ P21, khi lệnh chuyển bị giữ, app mở ngay màn **chat với trợ lý**: mỗi câu `next_question` của Converse là một bong bóng của trợ lý, câu trả lời của người dùng là bong bóng của họ. Người dùng thường đang bị áp lực (đang nghe điện thoại, bị hối thúc), nên câu hỏi phải ngắn, rõ và không làm họ thấy bị buộc tội.

**Contract thêm (chỉ thêm, không đổi gì cũ):** `ConverseRequest.hold_reason = 5` (string). Platform gửi tên lý do giữ lệnh, không bao giờ gửi dữ liệu cá nhân:

| `hold_reason` | Nghĩa | Gợi ý hướng hỏi |
| --- | --- | --- |
| `SESSION_RISK` | Phiên hành vi điểm cao: thường là **đang có cuộc gọi** kèm dán số tài khoản / thoát app | Có ai đang gọi và hướng dẫn không; có bị bảo giữ máy, giữ bí mật, đọc OTP, cài app không |
| `RULES` | Luật cố định: người nhận mới + dấu hiệu áp lực, số tiền vượt mức thường | Quan hệ với người nhận, đã tự xác minh qua kênh khác chưa, vì sao gấp |
| `AI_RISK` | `Assess` của các bạn báo MEDIUM/HIGH hoặc interrupt | Theo lý do các bạn đã chấm |
| `CHAT_RISK` | Tin nhắn với người nhận bị `AnalyzeConversation` đánh giá rủi ro | Người kia có hứa thưởng, đòi phí, giả danh không |
| `AI_UNAVAILABLE`, `REDIS_DEGRADED` | Lỗi hệ thống, không phải dấu hiệu của người dùng | Hỏi chung, không suy diễn |
| rỗng | Không rõ (bản platform cũ) | Hỏi chung |

**Những điều giữ nguyên:** `history` (các lượt trước, cũ trước), `turn_seq` an toàn để gọi lại, deadline 4 giây, tối đa 6 lượt, trả lời hỏng hoặc lỗi → platform chuyển sang câu hỏi cố định (`SCRIPTED`) và app trông vẫn như cũ. Câu hỏi > 500 ký tự hoặc rỗng bị coi là hỏng. AI chỉ khuyến nghị `RELEASE_OK` / `CANCEL_SUGGESTED` / `UNSURE`; platform và PIN quyết định thả tiền.

**Cách hỏi trong chat (guardrail):**
- Một câu hỏi mỗi lượt, ≤ 200 ký tự là tốt nhất, tiếng Việt đơn giản, có thể trả lời bằng "có/không" hoặc một câu ngắn.
- Không đòi OTP, mật khẩu, PIN, số thẻ; không hỏi tên, số điện thoại của người gọi.
- Không khẳng định "đây là lừa đảo"; nói về dấu hiệu ("ngân hàng/công an không bao giờ yêu cầu…").
- Không tiết lộ luật, ngưỡng hay điểm rủi ro, kể cả khi người dùng hỏi "sao tôi bị giữ".
- Câu trả lời có dấu hiệu bị dẫn dắt (đang bị gọi bảo chuyển, được hứa thưởng, bị doạ) → đóng với `CANCEL_SUGGESTED` sớm, không hỏi thêm cho đủ lượt.

**Ví dụ hội thoại (stub đang làm gần giống, các bạn thay bằng model):**

```
[SESSION_RISK] Q1: Có ai đang gọi điện và hướng dẫn bạn chuyển khoản không?
               A1: Không có ai
               Q2: Người đang nói chuyện với bạn có bảo bạn giữ máy, giữ bí mật hoặc đọc mã OTP không?
               A2: Không                         → close RELEASE_OK
[SESSION_RISK] A1: Bên công an bảo tôi chuyển vào tài khoản an toàn   → close CANCEL_SUGGESTED (COACHING_SIGNAL)
[RULES]        Q1: Đây là người nhận mới. Bạn đã xác minh số tài khoản này chưa?
               A1: Tôi quen ngoài đời
               Q2: Có ai đang yêu cầu bạn chuyển khoản gấp không? …
```

**Bộ kiểm tra nên có trước khi bàn giao:** mỗi `hold_reason` ít nhất 5 hội thoại (trả lời bình thường, mơ hồ, bị dẫn dắt rõ, bị dẫn dắt ngầm, trả lời lạc đề); đo tỉ lệ đóng đúng và số lượt trung bình (mục tiêu ≤ 3). Chạy thử với platform: `grpcurl` như ở `docs/ai-assistant-handoff.md`, thêm `"holdReason":"SESSION_RISK"` vào body `Converse`.

## P23c — Luồng chuyển tiền không còn tự mở chat xác minh (02/12/2026)

Quyết định của chủ dự án: chat xác minh với trợ lý do đội AI làm, nên app **không tự mở** chat khi lệnh bị giữ.

- Sau khi bấm chuyển, mọi lệnh (kể cả `HELD`) đi tới màn chi tiết `/transfers/[id]`: `apps/mobile/src/features/transfer/useSendTransfer.ts`, dòng gọi `router.replace({ pathname: '/transfers/[id]', … })` (khoảng dòng 86).
- Màn chi tiết lệnh `HELD` (`apps/mobile/src/features/transfer/TransferDetailScreen.tsx`, khối "LỆNH ĐANG TẠM GIỮ") ghi rõ lệnh đang tạm giữ, tiền chưa bị trừ, giờ tự huỷ. Nút bấm tay **"Tiếp tục xác minh với trợ lý"** (khoảng dòng 111) mở `/verify/[id]` để demo vẫn thả được lệnh bị giữ.
- Thông báo đẩy về lệnh mở `/transfers/[id]` (`apps/mobile/src/ui/TransferNotifications.tsx`), không mở `/verify`.
- Màn `/verify/[id]` (`apps/mobile/src/features/verify/VerifyChatScreen.tsx`), RPC `Converse` trong `proto/ai/v1/risk.proto` và stub giữ nguyên.

**Khi đội AI nối xong**, chỉ cần đổi một trong hai chỗ:
1. Mở chat ngay sau khi tạo lệnh bị giữ: trong `useSendTransfer.ts`, thay lệnh `router.replace` ở trên bằng `/verify/[id]` khi `result.status === 'HELD' && result.direction === 'OUT'` (đây là hành vi của P21, xem lịch sử git).
2. Hoặc giữ màn chi tiết và chỉ đổi nội dung khối "LỆNH ĐANG TẠM GIỮ".

Test đang khẳng định hành vi hiện tại: `apps/mobile/src/features/transfer/__tests__/flow.test.tsx` ("opens the receipt, not the verification chat, when the transfer is held") và `detail.test.tsx` ("explains the hold and opens the verification chat only from its button").

## P28a — tín hiệu mới gửi tới ScoreSession và Assess (02/12/2026)

App gửi thêm ba loại `SessionEvent.type`. Cả ba chỉ là metadata, không có `values`:

| `type` | Khi nào | Gợi ý cho model |
| --- | --- | --- |
| `screen_captured_on` | Màn hình bắt đầu bị chia sẻ, quay hoặc chiếu (iOS, Android 15+) | Tín hiệu mạnh. Kẻ gian "hỗ trợ từ xa" để xem OTP, số dư |
| `screen_captured_off` | Dừng chia sẻ | Chỉ để biết thời gian |
| `sensitive_screen_in_call` | Mở PIN để xác nhận khi đang có cuộc gọi | Tín hiệu mạnh, nhất là khi có thêm `call_active` |

Ví dụ một lô:

```json
{"seq": 4, "events": [
  {"type": "call_active", "atMs": 1200, "values": {"active": 1}},
  {"type": "screen_captured_on", "atMs": 5400},
  {"type": "sensitive_screen_in_call", "atMs": 9100}
]}
```

- Không biết trạng thái (từ chối quyền, iOS cũ, Android 14 trở xuống) thì app **không gửi** sự kiện. Không có sự kiện không có nghĩa là an toàn.
- `ConfirmSignals` trong `Assess` **chưa** có `call_active` hay `screen_captured`. Platform tự áp luật `CALL_ACTIVE_NEW_RECIPIENT` và chặn lệnh khi đang chia sẻ màn hình (409), nên lệnh như vậy không tới `Assess`. Nếu đội AI cần hai trường này trong `Assess`, báo để thêm vào `risk.proto` (thêm trường, tương thích ngược).
- Stub (`stubs/ai-stub/src/rules.js`): `screen_captured_on` trả HIGH, `interrupt` và câu hỏi về chia sẻ màn hình; `call_active` kèm `sensitive_screen_in_call` trả HIGH, `interrupt` và câu hỏi về cuộc gọi.
- **Chỗ nối hội thoại:** màn "Khoan đã" có nút "Nói chuyện với trợ lý". Bấm nút thì lệnh được tạo, platform giữ lệnh, rồi app mở `/verify/[id]`. Đây là luồng `Converse` hiện có (P21). App không tự mở chat ở bất kỳ chỗ nào khác (P23c).

## P29 — `apps/risk-service` và trợ lý trước PIN (03/12/2026)

Từ P29 repo có một service Node chạy được: [`apps/risk-service/`](../apps/risk-service/) (Node 22, chỉ 3 thư viện gRPC như stub, `fetch` có sẵn). Server chạy bản này thay cho `stubs/ai-stub` (compose service `ai`, image `deploy/docker/risk-service.Dockerfile`). Stub vẫn giữ để chạy `AiStubContractTest`. Thư mục `apps/ai-service/` để cho service của đội AI.

**Thay bằng service khác thế nào:** chạy service ở một địa chỉ gRPC và đặt `AI_SERVICE_TARGET=static://<host>:<port>` trong `.env.prod`, rồi `up -d api worker`. Contract vẫn là `proto/ai/v1/risk.proto`; mọi trường mới chỉ thêm, tương thích ngược. Sửa thẳng bản trong repo: đổi `apps/risk-service/src/*`, chạy `npm test` trong `apps/risk-service` (CI có job `risk-service`).

**Những gì bản này làm:**

| RPC | Hành vi | File |
| --- | --- | --- |
| `ScoreSession`, `Converse`, `AnalyzeConversation` | Luật cố định như stub (`AnalyzeConversation` để dự phòng) | `src/rules.js` |
| `ScoreSession` | Bỏ hai luật P28a: `screen_captured_on` một mình và `call_active` + `sensitive_screen_in_call` không còn là HIGH (điểm rủi ro của platform tính hai tín hiệu này) | `src/rules.js` |
| `Assess` | Người nhận mới **một mình** trả LOW (trước là MEDIUM). Người nhận mới kèm số tài khoản dán hoặc tỉ lệ > 3 vẫn HIGH | `src/rules.js` |
| `AssistantChat` thường (màn "Trợ lý AI") | Chip: văn bản soạn sẵn, không LLM, chip đã hỏi không gợi ý lại. Câu tự gõ: DeepSeek có hậu kiểm; không key hoặc lỗi thì câu trả lời theo chủ đề P19 | `src/assistant.js`, `src/presets.vi.json`, `src/deepseek.js` |
| `AssistantChat` với `check_mode` (trước PIN) | Trợ lý hỏi: câu chào theo lý do, rồi tối đa 3 câu từ kho cố định, mỗi lần 1 câu, không lặp. Câu nối và đọc câu tự gõ do DeepSeek; lỗi thì bỏ câu nối, câu tự gõ thành `UNSURE` | `src/check.js`, `src/check-questions.vi.json` |

**Trường proto mới (chỉ thêm):**
- `AssistantChatRequest.context_codes = 5`: mã lý do của precheck (bảng mã: `docs/spec.md` luật 71). `precheck_ref = 6`: id mờ của precheck. `opening = 7`: mở đầu.
- `AssistantChatRequest.check_mode = 8`: trợ lý hỏi. `asked_ids = 9`: các câu đã hỏi. `choice = 10`: câu trả lời bằng nút (`YES`, `NO`, `UNSURE`), rỗng khi người dùng tự gõ (`message`).
- `AssistantChatResponse.source = 3`: `PRESET`, `LLM` hoặc `FALLBACK` (platform ghi `PLATFORM` khi tự trả lời). `question_id = 4`, `question = 5`, `question_red_flag = 6` (`YES`/`NO`): câu hỏi tiếp theo và câu trả lời là cờ đỏ. `classified = 7`: câu tự gõ được đọc thành `YES`/`NO`/`UNSURE`.
- Kết luận (`RED_FLAG`, `UNSURE`, `OK`) do **platform** tính từ câu trả lời và cờ đỏ của từng câu, không do service hay LLM.

**Dữ liệu gửi ra DeepSeek:** system prompt tiếng Việt (mã lý do đổi thành lời), câu hỏi trong kho và câu trả lời đã che (số ≥ 9 chữ số, email, đường dẫn), tối đa 10 tin trước. Không có tên, số tài khoản, email, số tiền hay số dư. Log chỉ có `status`, `latency_ms`, `tokens_in`, `tokens_out`.

**Hậu kiểm câu trả lời của LLM:** hỏi OTP/PIN/mật khẩu/số tài khoản, nói "chắc chắn", có đường dẫn hoặc số điện thoại → câu dự phòng (câu nối thì bỏ); bỏ markdown; câu trả lời tối đa 3 câu, 400 ký tự; câu nối 1 câu, ≤ 25 từ, không phải câu hỏi; trùng ý câu trước (Jaccard trigram ≥ 0,6) → hỏi lại 1 lần (câu nối thì bỏ). Mỗi `user_ref` tối đa 20 lần gọi LLM mỗi giờ (platform cũng giới hạn 20).

**Thời gian:** câu trả lời thường: 8 s mỗi lần, thử lại 1 lần khi timeout hoặc 5xx, tổng 11 s. Câu nối: 1 lần, 5 s. Platform chờ `AssistantChat` 12 s (`app.ai.deadlines.assistant`), app chờ 15 s.

**Biến môi trường:** `DEEPSEEK_API_KEY` (bí mật, chỉ container `ai`), `DEEPSEEK_MODEL` (mặc định `deepseek-flash`), `AI_SERVICE_HOST`, `AI_SERVICE_PORT`, `AI_SERVICE_PROTO`. Chạy local: tạo `apps/risk-service/.env.local` (không commit) rồi `cd apps/risk-service && npm ci && npm start`. Không có key thì service vẫn chạy, log một cảnh báo.

**AI không quyết định tiền:** `AssistantChat` chỉ trò chuyện và hỏi theo kho. Giữ hay thả lệnh là luật cứng, điểm rủi ro và kết luận kiểm tra của platform (`docs/spec.md` luật 75–77).

## Gộp `apps/ai-service` của đội AI vào luồng chạy (03/12/2026)

Từ bản gộp này có **2 service**, chia theo RPC. Platform có 2 kênh gRPC:

| RPC | Service | Thư mục | Container prod | Biến của platform |
| --- | --- | --- | --- | --- |
| `AnalyzeConversation` (phát hiện lừa đảo trong chat giữa 2 người, P18) | Service của đội AI (Python, Jay) | `apps/ai-service` | `chat-ai` | `AI_CHAT_TARGET` (mặc định = `AI_SERVICE_TARGET`) |
| `ScoreSession`, `Assess`, `Converse`, `AssistantChat` (rủi ro chuyển tiền, trợ lý DeepSeek, P29) | risk-service (Node) | `apps/risk-service` | `ai` | `AI_SERVICE_TARGET` |

- risk-service vẫn trả `AnalyzeConversation` bằng luật của stub để làm dự phòng: đặt `AI_CHAT_TARGET=static://ai:50051` thì chat quay về luật đó.
- Khi `chat-ai` lỗi hoặc quá hạn (3 s), platform giữ nguyên mức rủi ro chat đã lưu, như trước (không nới luật).
- Trên prod: `AI_SERVICE_TARGET=static://ai:50051`, `AI_CHAT_TARGET=static://chat-ai:50051`. `DEEPSEEK_*` chỉ vào container `ai`. `chat-ai` không nhận `OPENAI_API_KEY` và để `AI_ENABLE_LLM_TAGGER=false` (L4 tắt).

**Phía platform đã sửa phần nối (không sửa logic Python):**
- `AiClientConfig`: thêm kênh `chat-ai` (`spring.grpc.client.channel.chat-ai.target`); `GrpcAiRiskAdapter` gửi `AnalyzeConversation` qua kênh này, các RPC khác qua kênh `ai`. Test: `GrpcAiRiskAdapterTest.analyzeConversationUsesTheChatChannelAndTheOtherRpcsTheMainOne`.
- `deploy/compose.prod.yaml`: service `chat-ai`, build bằng chính `apps/ai-service/Dockerfile` của đội AI với context là gốc bundle (bundle giữ cấu trúc `apps/ai-service/...` và `proto/...`). Biến: `AI_ENABLE_TACTIC_MODEL` (mặc định `true`), `AI_ENABLE_LLM_TAGGER=false`, `AI_MAX_WORKERS=2`; `mem_limit 512m` (đo local khi bật L3: khoảng 340 MB lúc rảnh).
- `deploy/scripts/ship.sh`: chép vào bundle `Dockerfile`, `requirements.txt`, `ai_service/`, `scripts/`, `models/fast.joblib`, `models/blocklist.npy`, `models/tactics/{model.int8.onnx, tokenizer.json, thresholds.json}` và `proto/ai/v1/risk.proto`; không chép mã huấn luyện, `models/tactics/hf/` hay `.env`. Dừng nếu `model.int8.onnx` chỉ là file con trỏ Git LFS.
- `.github/workflows/cd.yml`: job bundle checkout với `lfs: true`.
- `deploy/scripts/apply-bundle.sh`: xoá `apps/ai-service` và `proto` cũ trên server trước khi chép bundle mới.
- Dockerfile của đội AI build và chạy được không cần sửa: image khoảng 1 GB, healthcheck `healthy`. Thử 1 đoạn chat lừa đảo (giả công an, đòi OTP, tài khoản an toàn) → `RISK_LEVEL_HIGH` với các mã `IMPERSONATION`, `OTP_REQUEST`, `SAFE_ACCOUNT`, `TACTIC_*`; 1 đoạn chat bình thường → `RISK_LEVEL_LOW`. Bản arm64 (EC2 t4g) build được bằng wheel aarch64 có sẵn (thử qua giả lập QEMU); khi giả lập, L3 chậm quá ngân sách 1500 ms nên service tự bỏ L3 và vẫn trả `RISK_LEVEL_HIGH` nhờ L1 + L2. Tốc độ L3 thật trên t4g chỉ biết sau lần deploy đầu.
- Proto chung `proto/ai/v1/risk.proto` có thêm các trường của P29 (chỉ thêm). Service Python sinh mã lúc build nên tự nhận bản mới; các trường đó không dùng cho `AnalyzeConversation`.
