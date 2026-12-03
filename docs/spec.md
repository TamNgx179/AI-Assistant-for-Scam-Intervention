# Đặc tả yêu cầu — Secure Shark (AI Assistant for Scam Intervention)

Đây là yêu cầu nghiệm thu cho **Secure Shark**: platform (platform-api, platform-worker), hai service AI (`risk-service`, `chat-ai`) và hạ tầng (PostgreSQL, Redis, RabbitMQ, Caddy, Prometheus, Grafana). Thiết kế nằm trong [architecture.md](architecture.md).

**Cập nhật 03/12/2026: đã có code, test và chạy trên production tới P29.**

| Phần | Nội dung | Rule |
| --- | --- | --- |
| P1–P12 | Hạ tầng, tài khoản, ví, danh bạ, thông báo đẩy, feature flag, outbox, tạo lệnh và phân làn | 1–8, 15–18, 26, 37–60 |
| P13–P16 | Phiên hành vi, PIN, hội thoại xác minh, worker, web review | 9–14, 19–25, 31–36 |
| P17–P19 | App chuyển tiền, chat 1-1, trợ lý AI | mục cuối |
| P20–P23 | Deploy EC2, giám sát, CI/CD, load test, phát hành APK | 27–30 |
| P28a | Cảnh báo lừa đảo 3 mức, chia sẻ màn hình | 61–70 |
| P29 | Điểm rủi ro tổng hợp, trợ lý hỏi trước PIN, DeepSeek, `chat-ai` | 71–80 |

Platform luôn là nơi quyết định giữ hay thả lệnh. AI chỉ chấm điểm, hỏi lại và giải thích; AI lỗi thì lệnh bị giữ, không bao giờ được thả.

Phân công: platform, app, web và `risk-service` do nhóm platform làm. `chat-ai` (`apps/ai-service`, phát hiện lừa đảo trong chat) do đội AI làm; spec này chỉ quy định cách platform gọi và xử lý khi nó lỗi, không đặc tả chất lượng mô hình.

## Objective

Xây phần platform giúp tạm giữ lệnh chuyển tiền có dấu hiệu bị lừa và chỉ cho tiền đi khi luật của platform cho phép. Phần này phải chứng minh được ba điều:

- AI theo dõi hành vi người dùng **liên tục trong phiên** và chấm điểm chạy nền, có thể can thiệp trước cả khi người dùng bấm chuyển.
- Lúc bấm "Chuyển", quyết định giữ/thả trả về rất nhanh (làn xanh và làn có điểm sẵn p95 dưới 150 ms phía server) và **fail closed** khi AI, Redis hoặc RabbitMQ gặp sự cố.
- Mỗi lệnh được ghi sổ **đúng một lần**, kể cả khi bấm lặp, gửi lại, crash giữa chừng hay hai request đua nhau.
- Phần xử lý bất đồng bộ (outbox, RabbitMQ, worker) và phần giám sát (Prometheus, Grafana) phản ánh đúng trạng thái hệ thống, có thể demo trên một máy EC2 trong ngân sách $20.

## Source basis

| Source id | Kind | Supports |
| --- | --- | --- |
| `DOC-1` | tài liệu người dùng: `fintech-architecture-proposal.md` (upload 23/11/2026) | Luồng đồng bộ, outbox, event, fail closed, signal, contract AI, mục tiêu khoảng 1.000 users |
| `DOC-2` | tài liệu người dùng: proposal cuộc thi (`proposal.md`) | Hạn nộp 03/12/2026, giữ URL đến hết 11/12/2026 |
| `DEC-1` | quyết định trong trao đổi 23/11/2026 | 2 service (platform + AI), worker là process riêng cùng codebase, Java Spring Boot, $20 AWS, bỏ read replica/ALB/RDS/Amazon MQ |
| `REF-1` | tham chiếu cấu trúc: githot-lens `docs/product-spec.md`, `docs/worker-recovery-spec.md` | Cách viết business rule, edge case, tiêu chí nghiệm thu có bằng chứng |
| `ARCH-1` | `docs/architecture.md` của project này | Cấu trúc package, bảng, key Redis, topology RabbitMQ, metric |
| `EXT-1` | giá AWS công khai (tra 23/11/2026) | Lựa chọn t4g.small, CPU Standard, chi phí IPv4 |
| `DEC-2` | quyết định trong bàn giao 24/11/2026 | Đăng nhập email / Google thay số điện thoại, quên mật khẩu bằng OTP email, ví nội bộ kiểu MoMo, có thông báo đẩy |
| `DEC-3` | quyết định 26/11/2026 (P9, P10) | Bỏ tên hiển thị; đổi username có kiểm soát, avatar, đổi mật khẩu, xoá tài khoản; feature flag trên web console, role ADMIN |

## Scope

### In scope

- Đăng ký và đăng nhập bằng **email + mật khẩu** hoặc **Google**, quên mật khẩu bằng OTP email, JWT access token + refresh token xoay vòng, đăng xuất. Tài khoản REVIEWER và ADMIN được tạo bằng seed.
- Ví nội bộ: mỗi tài khoản có số tài khoản 10 số, username và mã QR; tìm người nhận khi gõ, tra chính xác; số dư giả lập cấp khi đăng ký.
- Hồ sơ: đổi username có kiểm soát, ảnh đại diện, đổi mật khẩu, xoá tài khoản; danh bạ người nhận đã lưu.
- Thông báo đẩy qua FCM (bảo mật, giao dịch, nhắc lệnh bị giữ).
- Chat 1-1 có quét lừa đảo nền (`chat-ai`), trợ lý AI hỏi đáp (DeepSeek), cảnh báo khi chia sẻ màn hình.
- Điểm rủi ro tổng hợp trước PIN và trợ lý hỏi lại 3 câu (P29).
- Phát hành APK Android ở `/app`, app tự báo bản mới.
- Web console: đăng nhập bằng cookie cho REVIEWER / ADMIN, feature flag cho tính năng mobile.
- Phiên theo dõi hành vi: mở phiên, nhận lô tín hiệu liên tục, chấm điểm nền qua `ScoreSession`, can thiệp sớm, phân làn xanh/xám/đỏ khi bấm chuyển.
- Tạo lệnh chuyển có idempotency, luật rủi ro cố định, gọi `Assess` có deadline, quyết định `RELEASED` hoặc `HELD`.
- Hội thoại xác minh qua `Converse`, câu hỏi dự phòng khi AI lỗi, thả hoặc huỷ lệnh bị giữ, ghi sổ một lần.
- Redis giữ idempotency fast path, phiên hành vi, rate limit và cache baseline. PostgreSQL giữ hội thoại và quyền xử lý từng lượt.
- Transactional outbox, publisher confirm, topology RabbitMQ có DLQ.
- platform-worker: consumer read model (1–2 consumer), hết hạn hold, xử lý `ASSESSING` bị kẹt, dọn dữ liệu, ShedLock, shutdown an toàn.
- API review chỉ đọc cho web console.
- Prometheus (scrape, metric riêng, alert rule), Grafana (datasource và dashboard provision từ repo).
- Deploy Docker Compose trên một EC2 t4g.small, giới hạn bộ nhớ, HTTPS qua Caddy, load test k6.

### Out of scope

- Chất lượng mô hình phát hiện lừa đảo trong chat (đội AI sở hữu `chat-ai`).
- Chuyển tiền thật, kết nối ngân hàng.
- Đăng nhập bằng Apple hay nhà cung cấp khác ngoài Google; OTP SMS; đổi email.
- Feature flag theo phần trăm người dùng, theo nhóm hoặc theo phiên bản app.
- Phát hành app lên App Store / Google Play (app chạy bằng bản build cài trực tiếp).
- Alertmanager gửi thông báo ra ngoài, ALB, RDS, Amazon MQ, ElastiCache, read replica, multi-AZ.
- Chi tiết UI mobile và web (chỉ cần gọi đúng hợp đồng API).

## Constraints

- Hạn nộp 03/12/2026 23:59:59 giờ Việt Nam. Môi trường online chạy liên tục đến hết 11/12/2026.
- Một EC2 t4g.medium (ARM64, 4 GB; nâng từ t4g.small ngày 03/12/2026 để chạy thêm `chat-ai`), Docker Compose, AWS Budgets cảnh báo chi phí.
- Java 21, Spring Boot, một codebase và một JAR chạy hai profile `api` và `worker`. Không tách thêm microservice.
- PostgreSQL là nguồn chuẩn duy nhất. Redis không bật persistence và không được là nơi duy nhất giữ dữ liệu nào.
- Tiền lưu và tính bằng số nguyên đồng (`bigint` / `long`). Không dùng `float` hay `double` cho tiền.
- Bộ nhớ container có giới hạn trong `deploy/compose.prod.yaml`. Bí mật (JWT, DeepSeek, Firebase, Brevo) chỉ nằm trong `.env.prod` trên server.
- Mọi test thay đổi tiền hoặc trạng thái chạy trên PostgreSQL, Redis và RabbitMQ thật (Testcontainers). Không mock service trong các test này.
- Actuator, Prometheus, Grafana, RabbitMQ management, PostgreSQL và Redis không mở ra internet.
- Không log token, mật khẩu, mã OTP, số tài khoản đầy đủ, lý do đổi flag hay nội dung câu trả lời. Metric không có label chứa userId, transferId hay số tài khoản.

## Business rules

1. Mọi `POST /v1/transfers` phải có header `Idempotency-Key` dạng UUID. Thiếu hoặc sai dạng trả 400.
2. Cùng user và cùng key: body giống hệt (so `request_hash`) trả lại đúng kết quả lần đầu với 200. Body khác trả 409 `IDEMPOTENCY_KEY_REUSED`. Unique `(user_id, idempotency_key)` trong PostgreSQL là chuẩn, key Redis `idem:*` (TTL 24 giờ) chỉ là đường kiểm tra nhanh.
3. `isNewPayee` và `amountVsBaseline` do server tính; giá trị client gửi cho các trường này bị bỏ qua. Lô tín hiệu phiên chỉ nhận loại sự kiện trong danh sách cho phép của `architecture.md` và không chứa nội dung gõ phím, tin nhắn hay danh bạ; sự kiện lạ bị bỏ qua. Signal từ client bị chặn khoảng giá trị: `msFromOpenToConfirm` 0–3.600.000, `backgroundCount` 0–100, `confirmAttempts` 0–20.
4. Luật cố định đánh dấu **cần giữ** khi có ít nhất một điều kiện: người nhận mới và (dán số tài khoản hoặc xác nhận dưới 5 giây hoặc app xuống nền từ 2 lần); số tiền lớn hơn 3 lần baseline; xác nhận từ 3 lần trở lên. Ngưỡng nằm trong cấu hình, không hard-code.
5. Khi bấm chuyển, lệnh được phân làn. **Xanh** (luật không bắt gì, người nhận quen, số tiền trong baseline, và điểm phiên nếu có là `LOW` còn mới ≤ 5 giây) thì `RELEASED` ngay, không gọi AI. **Đỏ** (luật bắt dấu hiệu rõ, hoặc điểm phiên `HIGH`/`interrupt=true`) thì `HELD` ngay. **Xám** (còn lại) gọi `Assess`, chỉ `RELEASED` khi `Assess` trả `LOW` và `interrupt=false` trong deadline. Điểm phiên chỉ được giữ thêm, không bao giờ thả thêm: điểm `MEDIUM` còn mới giữ lệnh xám ngay (`hold_reason=SESSION_RISK`, không gọi `Assess`); điểm `LOW`, thiếu hoặc cũ thì vẫn gọi `Assess`. Lý do: `ScoreSession` chấm khi user có thể chưa chọn người nhận hay số tiền, nên một điểm `LOW` không đủ để thả lệnh.
6. Ở làn xám, AI timeout (quá 800 ms với `Assess`), lỗi, circuit mở, bulkhead đầy hoặc user hết rate limit AI đều dẫn tới `HELD` với câu hỏi dự phòng (mode `SCRIPTED`). Không có lỗi nào dẫn tới `RELEASED`.
7. Trạng thái transfer hợp lệ: `ASSESSING → RELEASED | HELD`; `HELD → RELEASED | CANCELLED | EXPIRED`. `RELEASED`, `CANCELLED`, `EXPIRED` là trạng thái cuối. Mọi chuyển trạng thái đi qua `TransferStateMachine`, kiểm `version` (optimistic lock) và ghi một outbox event trong cùng transaction.
8. Ghi sổ chỉ xảy ra khi chuyển sang `RELEASED`, trong cùng transaction: trừ số dư người gửi, **cộng số dư người nhận**, tạo hai `ledger_entry` với unique `(transfer_id, chiều)`. Số dư không đủ tại thời điểm thả trả 422 và lệnh giữ nguyên trạng thái.
9. Lệnh `HELD` chỉ được thả khi intervention đã đóng và một trong hai điều kiện đúng: AI khuyến nghị `RELEASE_OK`; hoặc intervention đóng với lý do `SCRIPTED_DONE`, đã trả lời đủ 2 câu dự phòng và đã qua 60 giây kể từ lúc giữ. Khuyến nghị `CANCEL_SUGGESTED` hoặc `UNSURE` không cho thả, người dùng chỉ được huỷ hoặc chờ hết hạn.
10. Người dùng được huỷ lệnh `HELD` bất cứ lúc nào. Huỷ không đổi số dư.
11. Hội thoại tối đa 6 lượt hỏi. Đến lượt thứ 6 mà AI chưa đóng thì platform đóng với khuyến nghị `UNSURE`.
12. Mỗi lượt được giành bằng UPDATE có điều kiện trên PostgreSQL. Transaction ngắn kết thúc trước khi gọi AI. Mã sở hữu lượt được kiểm lại khi ghi kết quả. Lượt bỏ dở được giành lại sau 10 giây. `turnSeq` trùng lượt vừa xử lý trả kết quả đã lưu, lệch khác trả 409. Cách này giữ một đường xử lý khi Redis tắt và tránh giữ kết nối DB lúc chờ AI.
13. `Converse` có deadline 4.000 ms. Lỗi hoặc timeout trong hội thoại chuyển intervention sang mode `SCRIPTED` cho các lượt còn lại, không quay lại AI trong cùng intervention.
14. Lệnh `HELD` quá 15 phút kể từ lúc giữ (`expires_at`) bị worker chuyển sang `EXPIRED`. Lệnh kẹt `ASSESSING` quá 30 giây bị worker chuyển sang `HELD` mode `SCRIPTED`. Worker thực hiện qua public port `TransferMaintenance` của module transfer và state machine, không update trạng thái bằng SQL trực tiếp.
15. Rate limit cửa sổ cố định trên Redis: tạo lệnh 10/phút/user, trả lời 30/phút/user, mở phiên 20/phút/user, lô tín hiệu 60/phút/phiên. Giới hạn của tài khoản và ví đã có nằm ở rule 39. Vượt trả 429 kèm `Retry-After`.
16. Khi Redis không dùng được: idempotency dựa vào unique DB; hội thoại đọc từ `dialogue_turn`; giành lượt và kiểm quyền ghi kết quả dùng PostgreSQL như khi Redis hoạt động; bộ đếm sai PIN vẫn có hiệu lực; baseline tính từ 30 lệnh gần nhất; rate limit được bỏ qua (fail open) và tăng `redis_degraded_total`; **không gọi AI** (vì không kiểm được quota AI và không có điểm phiên); lô tín hiệu vẫn trả 202 nhưng `risk` là `UNKNOWN`; lệnh ở làn xanh vẫn được thả theo luật, các làn khác thành `HELD` mode `SCRIPTED`. Không dùng bộ đếm trong RAM để thay.
17. Outbox event được ghi trong cùng transaction với thay đổi nghiệp vụ. Publisher chỉ đánh dấu `SENT` sau khi RabbitMQ confirm. Lỗi publish thì lùi lần thử theo backoff 1 s nhân đôi, tối đa 60 s, và không bao giờ xoá event chưa gửi.
18. Message RabbitMQ là persistent, `message_id` bằng id outbox. Exchange, queue và DLX được khai báo sẵn trong `deploy/rabbitmq/definitions.json` và khai báo lại (idempotent) bằng `RabbitTopology` khi ứng dụng khởi động.
19. Consumer dùng manual ack, prefetch 5, số consumer cấu hình 1–2 (`WORKER_CONSUMERS`). Chỉ ack sau khi transaction DB commit.
20. Consumer idempotent: event đã có trong `processed_event(event_id, consumer)` thì ack và bỏ qua. Read model chỉ cập nhật khi `transferVersion` của event lớn hơn version đang lưu.
21. Lỗi xử lý tạm thời được retry tối đa 3 lần trong consumer (1 s, 2 s, 4 s), sau đó reject không requeue để vào DLQ. Lỗi vĩnh viễn (JSON sai, schemaVersion không hỗ trợ, thiếu trường bắt buộc) vào DLQ ngay. Không tự tiêu thụ lại DLQ.
22. Job định kỳ của worker có ShedLock nên chỉ chạy một nơi dù có nhiều process worker. Mỗi job xử lý theo lô có giới hạn (expiry 100 dòng, cleanup 1.000 dòng) và ghi `worker_job_last_success_timestamp_seconds`.
23. Khi nhận SIGTERM, worker ngừng nhận message mới, hoàn tất message đang xử lý trong tối đa 20 giây. Message chưa ack được RabbitMQ giao lại. API cũng tắt có thời hạn 20 giây.
24. Outbox `SENT` và `processed_event` quá 7 ngày bị xoá. Transfer, intervention, dialogue_turn và ledger_entry không bị xoá trong thời gian demo.
25. API review chỉ cho role `REVIEWER` và `ADMIN`. Danh sách và thống kê đọc từ `review_transfer_view` và luôn trả kèm `asOf` (thời điểm event mới nhất đã chiếu). Chi tiết một lệnh đọc transcript từ bảng gốc.
26. Tài nguyên không thuộc người gọi trả 404, không trả 403, để không lộ sự tồn tại.
27. Prometheus scrape platform-api, platform-worker, RabbitMQ, Redis và PostgreSQL mỗi 15 giây, giữ dữ liệu 3 ngày. Metric riêng của platform có tên và label đúng như trong `architecture.md`.
28. Alert rule bắt buộc trong `deploy/prometheus/alerts.yml`: `ApiDown` (api `up==0` 1 phút), `WorkerDown` (worker `up==0` 2 phút), `AiTimeoutRateHigh` (timeout trên 20% lời gọi trong 5 phút), `AiCircuitOpen` (mở quá 1 phút), `OutboxBacklog` (event chờ lâu nhất quá 60 s trong 2 phút), `DlqNotEmpty` (DLQ > 0 trong 1 phút), `ReadModelLagHigh` (quá 120 s trong 5 phút), `WorkerJobStalled` (job không thành công quá 3 chu kỳ), `DbPoolSaturated` (có kết nối chờ trong 2 phút), `JvmHeapHigh` (heap trên 90% trong 5 phút), `RedisDown` (exporter báo `redis_up==0` 1 phút).
29. Grafana được provision từ repo: datasource Prometheus và 4 dashboard (Platform, AI dependency, Async pipeline, Infra). Tắt truy cập ẩn danh, mật khẩu admin lấy từ biến môi trường. Không sửa dashboard bằng tay trên server mà không lưu lại JSON vào repo.
30. Chỉ Caddy nghe cổng 80/443 ra internet. Caddy chỉ proxy `/v1/*` và phục vụ web static. Các cổng khác chỉ bind trong mạng Docker hoặc `127.0.0.1`.
31. Phiên chỉ thuộc user đã mở nó, hết hạn sau 15 phút không có tín hiệu. Tín hiệu hoặc lệnh dùng `sessionId` của user khác, hoặc phiên đã hết hạn, bị từ chối (404) hoặc coi như không có điểm phiên.
32. Endpoint tín hiệu luôn trả 202 trong mục tiêu dưới 30 ms phía server và **không bao giờ chờ AI**. Response mang `RiskSnapshot` mới nhất đang có.
33. Lô tín hiệu có `seq` tăng dần. Lô có `seq` ≤ `lastSeq` bị bỏ qua (gửi lặp hoặc lệch thứ tự), không chấm lại. Mỗi lô tối đa 50 sự kiện.
34. Chấm điểm nền: mỗi phiên tối đa 1 lần mỗi 3 giây và 20 lần; executor tối đa 32 việc đồng thời và hàng chờ 100, đầy thì bỏ lượt và tăng `session_scoring_dropped_total`. `ScoreSession` có deadline 300 ms; lỗi giữ snapshot cũ.
35. Snapshot có `interrupt=true` khiến lô tín hiệu kế tiếp trả cờ can thiệp và câu hỏi đầu. Can thiệp sớm không tự tạo lệnh và không trừ tiền.
36. Điểm phiên cũ hơn 5 giây hoặc chấm trên `seq` thấp hơn sự kiện cuối có ý nghĩa (ví dụ vừa `field_paste`) thì coi là cũ. Điểm cũ chỉ mất quyền giúp thả lệnh (làn xanh cần điểm `LOW` còn mới; làn xám vẫn gọi `Assess`). Điểm `HIGH` hoặc `interrupt=true` vẫn đẩy lệnh sang làn đỏ dù đã cũ (fail closed).
37. **Đăng ký:** nhận `username`, `email`, `password`.
    - Email được chuẩn hoá (trim, chữ thường) và là duy nhất.
    - Username theo rule 41.
    - Mật khẩu ít nhất 8 ký tự và tối đa 72 byte, có ít nhất một chữ và một số, không bắt đầu / kết thúc bằng khoảng trắng, lưu BCrypt.
    - Thành công trả token ngay. Role luôn là `USER`; số dư khởi tạo 50.000.000 đ (cấu hình được); số tài khoản 10 số ngẫu nhiên, không trùng và không trùng số đã "nghỉ hưu".
    - Email hoặc username đã có trả 409.
38. **Đăng nhập:**
    - Email không có, sai mật khẩu, hay tài khoản chỉ có Google đều trả cùng 401 `INVALID_CREDENTIALS`, trong thời gian tương đương.
    - Sai 5 lần liên tiếp thì khoá email đó 15 phút (429 `LOGIN_LOCKED` kèm `Retry-After`); đăng nhập đúng đặt lại bộ đếm.
39. **Rate limit đã có (mỗi phút, trừ khi ghi khác):**
    - đăng ký 5 / IP; đăng nhập 5 / email và 20 / IP; refresh 30 / user; Google 20 / IP;
    - OTP 5 / IP và 3 / email / 10 phút; đặt lại mật khẩu 5 / IP;
    - lookup 30 / user; search 90 / user; kiểm username 30 / IP; thêm danh bạ 20 / user;
    - đổi flag 30 / admin;
    - đổi mật khẩu và xoá tài khoản 5 / user / 15 phút.
40. **Token:**
    - Access token là JWT HS256 hạn 15 phút, chứa `sub` (userId) và `role`.
    - Refresh token là chuỗi ngẫu nhiên 256 bit, chỉ lưu bản băm SHA-256, hạn 30 ngày, **xoay vòng** mỗi lần refresh.
    - Dùng lại token đã xoay thì thu hồi cả chuỗi. Đăng xuất thu hồi chuỗi hiện tại.
41. **Username:**
    - 3–30 ký tự `[a-z][a-z0-9._]`, chữ thường, duy nhất.
    - Các tên dành riêng (ví dụ `admin`, `support`, `secureshark`, `shark`) không dùng được.
    - `GET /v1/auth/username-available` công khai, trả `available` và `reason` (`TAKEN`, `INVALID`, `RESERVED`).
    - Tài khoản Google mới chưa có username phải chọn trước khi vào ví.
42. **Đổi username:**
    - Tối đa 1 lần mỗi 30 ngày, tính từ lần *đổi* gần nhất; lần chọn đầu tiên không tính.
    - Username cũ bị giữ 30 ngày; chỉ chủ cũ lấy lại được.
    - Đổi sớm trả 409 `USERNAME_CHANGE_TOO_SOON`; `GET /v1/me` trả `usernameChangeAvailableAt`.
43. **Google Sign-In:**
    - `google/start` cấp nonce một lần (lưu băm, hạn ngắn).
    - ID token phải hợp lệ theo khoá công khai của Google: `iss`, `aud` = web client id, `azp` thuộc danh sách client cho phép, còn hạn, `email_verified`, đúng nonce.
    - Lần đầu tạo tài khoản (201). Email đã có tài khoản đã xác minh thì liên kết. Email có tài khoản chưa xác minh thì Google lấy lại tài khoản: bỏ mật khẩu, thu hồi phiên và xoá máy của người đã đặt mật khẩu đó.
44. **Quên mật khẩu:**
    - Mã 6 số gửi email, hạn 10 phút, tối đa 5 lần thử, gửi lại sau 60 giây, tối đa 10 mã / ngày.
    - `password/otp` luôn trả 202 dù email có tài khoản hay không.
    - Đặt lại thành công thu hồi mọi phiên.
45. **Đổi mật khẩu** (`POST /v1/me/password`):
    - chỉ với tài khoản có mật khẩu (tài khoản chỉ Google trả 409 `PASSWORD_NOT_SET`);
    - mật khẩu hiện tại sai trả 400 `CURRENT_PASSWORD_INVALID`; mật khẩu mới trùng cũ trả 400 `PASSWORD_UNCHANGED`;
    - thành công thu hồi mọi phiên, gửi thông báo bảo mật, trả cặp token mới cho máy đang dùng.
46. **Xoá tài khoản** (`POST /v1/me/deletion`, USER):
    - xác nhận bằng mật khẩu, hoặc gõ đúng username / email với tài khoản chỉ Google;
    - xoá hẳn hàng `app_user`; FK cascade xoá danh bạ (của mình và các dòng trỏ tới mình), thiết bị, phiên, ảnh;
    - số tài khoản được ghi vào `retired_account_number` và không bao giờ cấp lại; username bị giữ 30 ngày, không chủ.
47. **Ảnh đại diện:**
    - JPEG hoặc PNG, ≤ 1 MB, mỗi cạnh ≤ 4096 px, kiểm từ header trước khi giải mã;
    - server cắt vuông, thu về 256 px, vẽ lại thành JPEG nền trắng (không còn EXIF / GPS), lưu trong PostgreSQL;
    - ảnh sai trả 400 `AVATAR_INVALID`;
    - `GET /v1/accounts/{n}/avatar` cần đăng nhập, có ETag và `Cache-Control: private`.
48. **`GET /v1/me`:** email, username, số tài khoản, mã QR, số dư, `avatarUrl`, `hasPassword`, `googleLinked`, `usernameChangeAvailableAt`. Không API nào sửa được email, role, số dư hay số tài khoản.
49. **Tìm người nhận khi gõ** (`GET /v1/accounts/search`, USER):
    - ít nhất 2 ký tự sau khi bỏ khoảng trắng và `@`;
    - chữ khớp một phần username, số khớp đầu số tài khoản;
    - `%` và `_` là ký tự thường;
    - tối đa 10 kết quả: khớp chính xác trước, rồi khớp đầu tên;
    - chỉ tài khoản USER có username, không gồm chính người gọi.
50. **Tra chính xác** (`GET /v1/accounts/lookup`, USER): nhận username (có hoặc không `@`), số tài khoản 10 số, hoặc nội dung QR `frauddetection://pay?account=<số>`. QR của ứng dụng khác bị từ chối 400; không có trả 404.
51. **Danh bạ:**
    - người nhận là người dùng khác trong app (xác định như rule 50), biệt danh ≤ 80 ký tự;
    - tối đa 50 người / user, không trùng người, không tự thêm mình.
52. Người nhận được coi là **quen** chỉ khi đã có ít nhất một lệnh `RELEASED` tới đúng người đó trước đây. Chỉ lưu vào danh bạ thì chưa tính là quen (kẻ lừa đảo hay bảo nạn nhân "lưu số này trước").
53. **Thiết bị và thông báo đẩy:**
    - token FCM thuộc tài khoản đăng ký nó gần nhất;
    - worker gửi tới mọi máy của người dùng;
    - token FCM báo chết thì xoá;
    - lỗi tạm thời thử lại 3 lần có backoff rồi vào DLQ; lỗi cấu hình vào DLQ ngay;
    - message giao lại không gửi trùng (Redis `notif:{eventId}`; Redis lỗi thì vẫn gửi).
54. **Vai trò:**
    - `USER` từ đăng ký;
    - `REVIEWER` và `ADMIN` chỉ từ seed `REVIEWER_*` / `ADMIN_*` khi API khởi động (hai email phải khác nhau);
    - API đăng ký không nhận và không đặt được role;
    - app mobile chỉ nhận phiên của `USER`; web console chỉ cấp phiên cho `REVIEWER` và `ADMIN` (403 `REVIEWER_ONLY` với tài khoản khác).
55. **Phiên web console:**
    - refresh token trong cookie `HttpOnly`, `SameSite=Strict`, chỉ cho `/v1/auth/web/*`;
    - mọi lời gọi tới đó cần header `X-Fraud-Review: 1`, thiếu thì 403 `CSRF_HEADER_MISSING`.
56. **Feature flag:**
    - danh sách cố định trong code: `REGISTRATION`, `GOOGLE_SIGN_IN`, `RECIPIENT_SEARCH`, `QR_SCAN`, `AVATAR_UPLOAD`, `USERNAME_CHANGE`, `PUSH_NOTIFICATIONS`; mặc định bật;
    - không có flag cho đăng nhập, đổi / quên mật khẩu, xoá tài khoản;
    - flag bị tắt thì server trả 403 `FEATURE_DISABLED` kèm `feature`, kiểm sau xác thực và trước mọi thay đổi dữ liệu;
    - riêng `QR_SCAN` chỉ ẩn ở app (quét QR không mở quyền gì mới), `PUSH_NOTIFICATIONS` làm worker bỏ thông báo, không gửi bù;
    - `REGISTRATION` tắt vẫn cho tài khoản đã có đăng nhập bằng Google; `USERNAME_CHANGE` tắt vẫn cho chọn username lần đầu; `AVATAR_UPLOAD` tắt vẫn cho xoá ảnh; `RECIPIENT_SEARCH` tắt vẫn cho tra chính xác.
57. **Đọc flag:**
    - `GET /v1/features` công khai, chỉ có khoá và trạng thái, `Cache-Control: no-store`;
    - mỗi process giữ ảnh chụp và đọc lại DB khi cũ hơn 5 giây, nên thay đổi tới mọi instance trong ≤ 5 giây;
    - DB lỗi khi đọc lại thì giữ ảnh chụp cũ và tăng `feature_flag_refresh_failures_total`.
58. **Đổi flag:**
    - chỉ ADMIN, `PUT /v1/admin/feature-flags/{key}` với `enabled`, `expectedVersion`, `reason` (3–200 ký tự sau trim);
    - khoá lạ 404 `FLAG_NOT_FOUND`; lý do sai 400 `FLAG_REASON_INVALID`; version lệch 409 `FLAG_VERSION_CONFLICT`;
    - đổi sang đúng trạng thái đang có thì 200, không tăng version, không ghi lịch sử;
    - thành công cập nhật flag và ghi `feature_flag_change` (email người đổi, lý do) trong một transaction.
59. **Xem flag:** REVIEWER và ADMIN đọc danh sách (`title`, `description`, `enabled`, `version`, người / lúc đổi cuối) và lịch sử (mới nhất trước, tối đa 100).
60. **App với flag:**
    - đọc flag khi mở màn, giữ 30 giây, tải lại khi quay về foreground hoặc khi gặp `FEATURE_DISABLED`; chưa đọc được thì coi như bật (server vẫn chặn);
    - tính năng bị tắt thì ẩn hoặc khoá phần đó và nói rõ đang tạm tắt.
61. **Tín hiệu lúc xác nhận (P28a):**
    - `signals.callActive` và `signals.screenCaptured` nhận `true`, `false` hoặc `null`;
    - `null` hoặc không gửi nghĩa là không biết (từ chối quyền, hệ điều hành không hỗ trợ, app cũ). Không biết thì không bao giờ tính là rủi ro;
    - app chỉ gửi trạng thái, không gửi số máy, nội dung màn hình hay danh sách ứng dụng.
62. **Chia sẻ màn hình lúc xác nhận:**
    - `screenCaptured=true` ở `POST /v1/transfers/precheck` hoặc `POST /v1/transfers` trả 409 `SCREEN_SHARED_AT_CONFIRM`, trước khi kiểm PIN;
    - không tạo lệnh nào, số dư không đổi;
    - flag `SIGNAL_SCREEN_CAPTURE` tắt thì bỏ qua trường này.
63. **Luật giữ thêm (P28a), chỉ đẩy lệnh sang làn đỏ:**
    - `CALL_ACTIVE_NEW_RECIPIENT`: `callActive=true` và người nhận mới (luật 52). Flag `SIGNAL_CALL` tắt thì bỏ qua;
    - `DRAINS_BALANCE`: số tiền từ 0,8 lần số dư trước khi chuyển trở lên, với mọi người nhận.
    - **P29:** hai luật này không còn là luật cứng. Chúng thành tín hiệu của điểm rủi ro (luật 71–72): `CALL_ACTIVE` + `CALL_NEW_RECIPIENT` và `DRAINS_BALANCE`.
64. **Kiểm trước PIN** (`POST /v1/transfers/precheck`, USER):
    - nhận `recipient`, `amountMinor`, `signals`, `sessionId`; không cần PIN; không ghi gì, không gọi AI; rate limit 30/phút/user;
    - lỗi giống lệnh tạo (số tiền ngoài khoảng, người nhận không có, tự chuyển cho mình, số dư không đủ, phiên không thuộc user);
    - `pause=true` khi lệnh sẽ ở làn đỏ, khi điểm phiên giữ lệnh xám, hoặc khi chat giữ lệnh. Flag `PAUSE_CHECK` tắt thì luôn `pause=false`;
    - kèm tối đa 2 mã lý do người dùng tự nhận ra được (`CALL_ACTIVE`, `NEW_RECIPIENT`, `DRAINS_BALANCE`, `LARGE_AMOUNT`, `ACCOUNT_PASTED`, `CHAT_RISK`, `UNUSUAL_ACTIVITY`) và 1 câu hỏi lấy từ bảng tĩnh;
    - không bao giờ trả ngưỡng, trọng số hay tên luật.
65. **Lệnh sau màn "Khoan đã":**
    - lệnh tạo có `pauseAnswer` (`YES`, `NO`, `SKIPPED`) thì không bao giờ `RELEASED` lúc tạo;
    - làn xanh hoặc xám thành đỏ với mã `PAUSE_<answer>` và `hold_reason=RULES`; làn đỏ giữ lý do của nó;
    - sau đó đi luồng xác minh hoặc huỷ như luật 9–10.
66. **Màn "Khoan đã, kiểm tra nhanh"** (app, trước PIN sheet):
    - lý do, một câu hỏi Có/Không, ba lựa chọn: "Nói chuyện với trợ lý", "Huỷ lệnh", "Vẫn chuyển";
    - trả lời "Có" thì hiện hướng dẫn (với cuộc gọi: cúp máy) và "Huỷ lệnh" thành nút chính;
    - "Huỷ lệnh" không gọi API tạo lệnh;
    - "Nói chuyện với trợ lý" và "Vẫn chuyển" quay về PIN; sau khi tạo, lệnh bị giữ mở `/verify/[id]` (người dùng đã chọn) hoặc biên nhận;
    - lỗi khi kiểm trước (mất mạng) thì báo và cho thử lại, không bao giờ bỏ qua bước này.
67. **Khoá "Vẫn chuyển":** 15 giây tính từ lúc mở màn, không reset khi cuộc gọi kết thúc hay chia sẻ đổi. Khoá thêm trong lúc màn hình đang bị chia sẻ.
68. **Khi màn hình đang bị chia sẻ, quay hoặc chiếu** (iOS `UIScreen.isCaptured`, Android 15+ `addScreenRecordingCallback`):
    - dải cảnh báo `role=alert` ở đầu mọi màn; "Tôi hiểu" chỉ thu gọn, không tắt;
    - không hiển thị số dư, số tài khoản đầy đủ, mã QR nhận tiền, ô PIN và ô OTP;
    - nút "Chuyển tiền" bị khoá kèm lý do; dừng chia sẻ thì mở lại ngay;
    - Android 14 trở xuống không biết được, nên các màn số dư, mã QR, xác nhận chuyển, PIN và OTP đặt `FLAG_SECURE` khi đang mở.
69. **Gợi ý khi đang gọi (Mức 2):** màn nhập số tiền hiện một dòng "Bạn đang trong cuộc gọi…", tối đa 1 lần mỗi phiên app. Ngoài ra chỉ cộng điểm, không hiện gì.
70. **Sự kiện phiên mới:** `screen_captured_on`, `screen_captured_off`, `sensitive_screen_in_call` (mở PIN khi đang gọi). `screen_captured_on` và `sensitive_screen_in_call` là tín hiệu mạnh (luật 36). Mỗi tín hiệu có flag: `SIGNAL_CALL`, `SIGNAL_SCREEN_CAPTURE`, `PAUSE_CHECK`.
    - **P29:** `sensitive_screen_in_call` nay nghĩa là mở số dư, mở mã QR nhận tiền hoặc sao chép số tài khoản trong lúc đang gọi; mở PIN không còn đặt tín hiệu này. ai-service không còn coi `screen_captured_on` hay `sensitive_screen_in_call` một mình là HIGH; hai tín hiệu này đi vào điểm rủi ro.
71. **Điểm rủi ro (P29, `RiskScorecard`):** `logit = b0 + Σ wᵢxᵢ`, `p = 1/(1+e^−logit)`, `b0 = −3,0` (`app.risk-score.*`). Tín hiệu không biết (`null`) tính 0. Tín hiệu tương quan chung một nhóm, tổng của nhóm bị chặn ở trần:
    - nhóm cuộc gọi (trần 2,0): `CALL_ACTIVE` 1,2; `CALL_NEW_RECIPIENT` 0,7 (đang gọi và người nhận mới); `SENSITIVE_IN_CALL` 0,4;
    - nhóm điều khiển (trần 2,5): `SCREEN_SHARED` 1,5 (đã chia sẻ màn hình trước đó trong phiên app); điều khiển từ xa 2,0 (chưa thu, luôn 0);
    - nhóm thao tác vụng (trần 1,0): `APP_SWITCHING` 0,6 (chuyển nền ≥ 3); `AMOUNT_EDITS` 0,4 (sửa số tiền ≥ 3); `HESITATION` 0,4 (≥ 60 s ở màn xác nhận hoặc quay lại ≥ 2 lần); `ACCOUNT_PASTED` 0,3;
    - độc lập: `NEW_RECIPIENT` 0,8; `DRAINS_BALANCE` 1,3 (≥ 80 % số dư) hoặc `LARGE_SHARE` 0,6 (50–80 %); `RAPID_NEW_PAYEES` 0,9 (người nhận mới thứ hai trở lên trong 30 phút); ban đêm 0,3 (chưa thu, luôn 0).
    Flag `SIGNAL_CALL` tắt thì bỏ nhóm cuộc gọi; `SIGNAL_SCREEN_CAPTURE` tắt thì bỏ `SCREEN_SHARED`.
72. **Tín hiệu app gửi thêm** (trong `signals`, đều tuỳ chọn): `amountEdits`, `confirmDwellMs`, `backtracks`, `screenSharedEarlier`, `sensitiveInCall`. Server tự tính người nhận mới, tỉ lệ số dư và lệnh dồn dập; giá trị app gửi về điểm hay mức đều bị bỏ qua.
73. **Mức:** `p < 0,30` là NONE; `0,30 ≤ p < 0,70` là WARN; `p ≥ 0,70` là HIGH. Ví dụ: người quen ≈ 0,05; người nhận mới bình thường ≈ 0,10 (NONE); đang gọi và người nhận mới ≈ 0,43 (WARN); thêm ≥ 80 % số dư ≈ 0,73 (HIGH). `topReasons` gồm tối đa 2 mã người dùng nhận ra được, trọng số giảm dần (`CALL_NEW_RECIPIENT` không bao giờ hiện). Không bao giờ trả trọng số hay ngưỡng.
74. **Precheck (luật 64) trả thêm** `level`, `score` (2 chữ số), `topReasons` và, với WARN hoặc HIGH, `precheckId`. WARN hoặc HIGH ghi một dòng `transfer_precheck` (V18: chủ, người nhận, số tiền, mức, điểm, mã tín hiệu, hết hạn sau 15 phút; không PII) và đặt `pause=true` cho app cũ. NONE không ghi gì.
75. **Quyết định lúc tạo lệnh (option A):**
    1. 409 khi đang chia sẻ màn hình (luật 62);
    2. PIN;
    3. luật cứng như cũ: `RiskRules` đỏ (`NEW_RECIPIENT_WITH_PRESSURE`, `AMOUNT_ABOVE_BASELINE`, `REPEATED_CONFIRM`, `PAUSE_<answer>`), điểm phiên, chat, Redis lỗi;
    4. điểm được tính lại từ request này; HIGH → HELD `RISK_SCORE_HIGH`, không gọi `Assess`;
    5. WARN mà không có chat hợp lệ (luật 76) → HELD `RISK_SCORE_WARN`;
    6. còn lại đi làn như trước: xanh RELEASED, xám gọi `Assess`; AI lỗi hay timeout vẫn HELD (luật 5–6).
    Log `transfer_scored` ghi mức, điểm và mã tín hiệu, không PII.
76. **Kiểm tra hợp lệ (bổ sung P29):** `precheckId` của chính người gọi, cùng người nhận và số tiền, còn hạn, và cuộc kiểm tra với trợ lý **đã trả lời đủ câu hỏi mà không có cờ đỏ** (`verdict` = `OK` hoặc `UNSURE`). Cờ đỏ (`RED_FLAG`) → HELD `RISK_SCORE_WARN`, log ghi thêm `ASSISTANT_RED_FLAG`. Dùng một lần: lệnh tạo đầu tiên mang `precheckId` đánh dấu nó đã dùng, dù khớp hay không. `precheckId` của người khác không bị đánh dấu và tính như chưa kiểm tra.
77. **Trợ lý hỏi trước PIN** (`POST /v1/transfers/precheck/{id}/assistant`, USER): trợ lý là người hỏi.
    - Không có body: câu chào kèm lý do bằng lời thường và câu hỏi 1 (hoặc câu đang chờ trả lời). Không tính lượt.
    - `{"choice": "YES" | "NO" | "UNSURE"}` (nút) hoặc `{"message": "..."}` (≤ 500 ký tự, tự gõ) trả lời câu đang chờ. Câu tự gõ được AI đọc thành `YES`/`NO`/`UNSURE`; không rõ hoặc AI lỗi thì là `UNSURE`.
    - Mỗi lần 1 câu, tối đa 3 câu, không hỏi lại câu đã hỏi. Câu hỏi lấy từ kho cố định `apps/risk-service/src/check-questions.vi.json`, ưu tiên tín hiệu nặng nhất; mỗi câu có câu trả lời là cờ đỏ.
    - Kết luận do server tính và lưu (`transfer_precheck.verdict`): có câu trả lời là cờ đỏ → `RED_FLAG`; không có cờ đỏ nhưng có `UNSURE` → `UNSURE`; còn lại → `OK`. App không tự khai.
    - Precheck hết hạn, đã dùng hay của người khác → 404 `PRECHECK_NOT_FOUND`. Tối đa `app.risk-score.chat-per-hour` (20) câu trả lời mỗi user mỗi giờ, quá thì 429. AI nhận mã lý do, các câu đã hỏi và câu trả lời đã che; không nhận tên, số tài khoản, email hay số tiền. ai-service lỗi thì platform tự hỏi 3 câu chung của mình (`source=PLATFORM`), cuộc kiểm tra luôn kết thúc được.
78. **App:**
    - Màn cảnh báo: thẻ hổ phách "Khoan đã, kiểm tra nhanh 30 giây", tối đa 2 lý do dạng dòng có icon, thẻ người nhận (che STK) và số tiền, "Chưa có tiền nào được chuyển.", nút "Kiểm tra cùng trợ lý" và chữ "Huỷ lệnh". Không có "Vẫn chuyển".
    - Màn trợ lý hỏi: header có avatar, "Câu n/3" và thanh tiến độ, nút đóng (hỏi "Huỷ kiểm tra và huỷ lệnh?"); thẻ giao dịch ghim ở đầu; 3 nút lớn "Có", "Không", "Tôi không chắc" và "Trả lời khác…" để gõ.
    - Thẻ kết luận trong luồng chat: đỏ (cờ đỏ: "Huỷ lệnh" là nút chính, "Vẫn chuyển" là link nhỏ khoá 15 giây, lệnh sẽ bị tạm giữ), vàng (chưa chắc: "Vẫn chuyển" khoá 15 giây và "Huỷ lệnh"), xanh (ổn: "Tiếp tục chuyển" khoá 5 giây). Mức HIGH luôn ghi "Lệnh sẽ được tạm giữ để kiểm tra." Rung nhẹ khi hiện thẻ.
    - Nút back Android ở hai màn này hỏi rồi mới huỷ lệnh. "Huỷ lệnh" hiện "Không có tiền nào được chuyển". Không có gì khác tự mở màn này.
79. **Câu trả lời của trợ lý (risk-service):**
    - Trợ lý thông thường (màn "Trợ lý AI"): chip câu hỏi có sẵn trả lời bằng văn bản soạn sẵn (`apps/risk-service/src/presets.vi.json`, không LLM; hai câu bất kỳ có Jaccard trigram < 0,4); chip đã hỏi không gợi ý lại. Câu tự gõ do DeepSeek trả lời (`deepseek-flash`, tắt thinking, temperature 0,3, tối đa 220 token, 8 s mỗi lần, thử lại 1 lần khi timeout hoặc 5xx, tổng 11 s). Hậu kiểm: hỏi OTP/PIN/mật khẩu/số tài khoản, nói "chắc chắn", có đường dẫn hay số điện thoại → câu dự phòng; bỏ markdown; tối đa 3 câu và 400 ký tự; trùng ý câu trước (Jaccard ≥ 0,6) → hỏi lại 1 lần, rồi câu dự phòng khác. Không có key hoặc lỗi → câu trả lời theo chủ đề (P19).
    - Kiểm tra trước PIN: câu hỏi chỉ từ kho cố định, không bao giờ do LLM nghĩ ra. DeepSeek chỉ viết câu nối (1 câu, ≤ 25 từ, không phải câu hỏi, không trùng câu trước; lỗi thì bỏ) và đọc câu tự gõ (JSON, temperature 0). Câu trả lời ngắn rõ ràng ("có", "ừ…", "không", "chưa", "không chắc") được đọc bằng luật, không cần model. Không có `DEEPSEEK_API_KEY` → vẫn hỏi đủ 3 câu, không có câu nối.
    - LLM không bao giờ quyết định giữ lệnh.
80. **Hai service AI chia theo RPC (P29, gộp ngày 03/12/2026):**
    - `AnalyzeConversation` đi tới `AI_CHAT_TARGET` (`chat-ai`, Python: luật, TF-IDF, ViSoBERT ONNX). Không đặt thì dùng `AI_SERVICE_TARGET`.
    - `ScoreSession`, `Assess`, `Converse`, `AssistantChat` và trợ lý trước PIN đi tới `AI_SERVICE_TARGET` (`risk-service`, Node). `risk-service` vẫn trả lời `AnalyzeConversation` bằng luật để dự phòng.
    - Chỉ container `risk-service` nhận `DEEPSEEK_*`. `chat-ai` lỗi, chậm hay tắt thì chat vẫn chạy và áp luật lỗi cũ của platform, không nới luật.
## Edge cases

### Idempotency và đua request

- **EC-1.** Bấm "Chuyển" hai lần liên tiếp với cùng `Idempotency-Key` → chỉ một dòng `transfer`, cả hai response cùng `transferId` và trạng thái, không trừ tiền hai lần.
- **EC-2.** Hai request cùng key đến song song trên hai luồng, cả hai qua được bước Redis (Redis vừa mất key hoặc đang lỗi) → unique DB chặn một bên. Bên thua đọc lại bản ghi và trả kết quả của bên thắng (hoặc 409 nếu hash khác).
- **EC-3.** Cùng key nhưng đổi số tiền → 409 `IDEMPOTENCY_KEY_REUSED`, không tạo lệnh mới.
- **EC-4.** Gửi lại sau 24 giờ khi key Redis đã hết hạn → unique DB vẫn trả kết quả cũ, không tạo lệnh mới.
- **EC-5.** Hai request đồng thời thả và huỷ cùng một lệnh `HELD` → optimistic lock cho đúng một bên thành công, bên kia nhận 409 với trạng thái hiện tại. Không có trường hợp vừa trừ tiền vừa `CANCELLED`.
- **EC-6.** Thả lệnh đã `RELEASED` (gửi lại sau khi mất response) → trả trạng thái hiện tại, không ghi sổ lần hai (unique `ledger_entry`).
- **EC-7.** Worker hết hạn lệnh đúng lúc người dùng bấm thả → một bên thắng theo version. Nếu `EXPIRED` thắng thì thả trả 409 và không trừ tiền.
- **EC-8.** Hai câu trả lời cùng `turnSeq` gửi song song → khoá lượt cho một bên xử lý. Bên còn lại nhận kết quả của lượt đó, không gọi `Converse` hai lần.

### AI dependency (phía platform)

- **EC-9.** Ở làn xám, `Assess` trả lời sau 900 ms → coi là timeout, lệnh `HELD` mode `SCRIPTED`. Kết quả đến muộn bị bỏ, không đổi trạng thái.
- **EC-10.** ai-service tắt hẳn → circuit mở sau khi đủ ngưỡng. Lệnh mới `HELD` ngay, không chờ deadline. Hết 30 giây circuit chuyển half-open và thử lại 3 lần.
- **EC-11.** Hơn 20 lời gọi AI đồng thời → lời gọi thứ 21 không chờ, fallback `HELD` mode `SCRIPTED`.
- **EC-12.** AI trả `risk_level` không hợp lệ hoặc thiếu trường → coi là lỗi, `HELD` mode `SCRIPTED`, ghi `ai_call_total{result="invalid"}`.
- **EC-13.** AI trả `LOW` nhưng luật cố định đánh dấu giữ → vẫn `HELD`.
- **EC-14.** `Converse` lỗi ở lượt 3 → lượt 3 trở đi dùng câu dự phòng. Lệnh chỉ được thả theo điều kiện mode `SCRIPTED` của rule 9.

### Redis

- **EC-15.** Redis tắt trước khi tạo lệnh → lệnh vẫn được tạo (idempotency qua DB), thành `HELD` mode `SCRIPTED`. `redis_degraded_total{feature}` tăng, alert `RedisDown` bật.
- **EC-16.** Redis restart giữa hội thoại → trạng thái và câu hỏi vẫn đọc từ PostgreSQL, lượt tiếp theo chuyển SCRIPTED và không gọi AI.
- **EC-17.** Redis đầy `maxmemory` và xoá key theo `volatile-ttl` → mất key idempotency hoặc bộ đếm chỉ làm giảm tốc độ hoặc nới rate limit, không tạo lệnh trùng và không thả sai.
- **EC-18.** Process chết sau khi giành lượt → sau 10 giây request khác giành lại được; kết quả từ mã sở hữu cũ bị từ chối khi ghi.
- **EC-19.** Redis chậm (trên 200 ms) → lời gọi Redis có timeout 200 ms, coi như lỗi và đi nhánh dự phòng của rule 16.
- **EC-20.** Cache baseline cũ sau khi người dùng vừa có lệnh lớn → baseline TTL 1 giờ. Sai lệch chỉ ảnh hưởng luật giữ theo hướng an toàn hơn hoặc kém nhạy hơn trong giới hạn đó, không ảnh hưởng ghi sổ.

### Outbox và RabbitMQ

- **EC-21.** RabbitMQ tắt khi người dùng tạo lệnh → tạo lệnh vẫn thành công. Outbox `PENDING` tăng, alert `OutboxBacklog` bật. Khi RabbitMQ lên lại, publisher gửi hết event theo thứ tự id.
- **EC-22.** API crash sau khi RabbitMQ đã nhận message nhưng trước khi đánh dấu `SENT` → event được gửi lại. Consumer bỏ qua nhờ `processed_event`, read model không đổi.
- **EC-23.** Publish không nhận được confirm trong 5 giây → không đánh dấu `SENT`, thử lại theo backoff.
- **EC-24.** Message không route được (queue bị xoá nhầm) → publisher nhận return, không đánh dấu `SENT`. Khởi động lại ứng dụng khai báo lại topology.
- **EC-25.** Hai consumer nhận `transfer.held` (version 2) và `transfer.released` (version 3) lệch thứ tự → read model cuối cùng ở version 3 `RELEASED`, không quay về `HELD`.
- **EC-26.** Message JSON hỏng hoặc `schemaVersion` không hỗ trợ → vào DLQ ngay, không retry, alert `DlqNotEmpty`.
- **EC-27.** DB lỗi tạm thời khi consumer đang xử lý → retry 3 lần. Vẫn lỗi thì vào DLQ. Sau khi sửa, replay thủ công từ DLQ và read model cập nhật đúng một lần.
- **EC-28.** RabbitMQ chạm `vm_memory_high_watermark` và chặn publisher → publish timeout, outbox giữ `PENDING`, request người dùng không bị chặn vì publish chạy nền.
- **EC-29.** Outbox có hàng nghìn event tồn sau sự cố → publisher gửi theo lô 50, không giữ transaction quá lâu, không làm chậm request tạo lệnh.

### Worker

- **EC-30.** Worker tắt 10 phút → API vẫn phục vụ tạo lệnh và hội thoại. Event nằm trong queue. Lệnh `HELD` quá hạn chưa bị expire ngay, nhưng API vẫn chặn thả lệnh đã quá `expires_at` (kiểm trong `TransferService`). Khi worker lên lại, xử lý tồn đọng và expire các lệnh quá hạn.
- **EC-31.** Worker bị kill (SIGKILL) giữa lúc xử lý message → message chưa ack được giao lại, xử lý idempotent.
- **EC-32.** Chạy hai process worker cùng lúc (deploy chồng nhau) → consumer chia message, job định kỳ chỉ chạy ở một process nhờ ShedLock. Không expire một lệnh hai lần.
- **EC-33.** Job expiry gặp 500 lệnh quá hạn → mỗi lượt xử lý 100, các lượt sau xử lý tiếp. Một lệnh lỗi (version conflict) không chặn các lệnh khác.
- **EC-34.** Job kẹt hoặc ném lỗi liên tục → `worker_job_last_success_timestamp_seconds` không tăng, alert `WorkerJobStalled` bật.
- **EC-35.** SIGTERM khi đang retry một message → dừng trong 20 giây, message chưa ack được giao lại sau khi khởi động.
- **EC-36.** Đổi `WORKER_CONSUMERS` từ 1 lên 2 → chỉ cần restart worker. Không cần đổi topology, kết quả read model vẫn đúng (rule 20).

### PostgreSQL

- **EC-37.** PostgreSQL tắt → API trả 503 cho route cần DB, readiness báo không sẵn sàng, không trả trạng thái giả. Worker ngừng ack, message nằm lại trong queue.
- **EC-38.** Hết kết nối trong pool → request chờ tối đa 2 giây rồi trả 503, `hikaricp_connections_pending` tăng, alert `DbPoolSaturated`.
- **EC-39.** Ở làn xám, bước ghi quyết định lỗi sau khi đã gọi `Assess` → lệnh giữ ở `ASSESSING`, response trả 503. `StaleAssessmentJob` chuyển sang `HELD` sau 30 giây. Gửi lại cùng key trả trạng thái hiện tại.

### Prometheus và Grafana

- **EC-40.** Prometheus không scrape được worker → `up{job="platform-worker"}==0`, alert `WorkerDown` bật sau 2 phút. Platform vẫn chạy bình thường.
- **EC-41.** Prometheus hoặc Grafana tắt → không ảnh hưởng tạo lệnh, hội thoại hay worker.
- **EC-42.** Có người thêm label chứa userId vào metric → test kiểm `/actuator/prometheus` thất bại khi phát hiện label ngoài danh sách cho phép.
- **EC-43.** Grafana mở lần đầu trên máy mới → datasource và 4 dashboard có sẵn từ provisioning, không cần cấu hình tay.
- **EC-44.** Ổ đĩa Prometheus đầy → retention 3 ngày và giới hạn kích thước (`--storage.tsdb.retention.size=1GB`) chặn trước. Mất dữ liệu metric cũ không ảnh hưởng nghiệp vụ.

### Phiên theo dõi hành vi

- **EC-50.** App gửi lô tín hiệu dồn dập (100 lô/phút) → vượt 60/phút trả 429, không chấm thêm, phiên vẫn dùng được ở các lô sau.
- **EC-51.** `ScoreSession` chậm hoặc lỗi liên tục → endpoint tín hiệu vẫn trả 202 dưới 30 ms với snapshot cũ; khi bấm chuyển, làn xám gọi `Assess`, lỗi thì giữ.
- **EC-52.** Không có điểm phiên (app không gửi tín hiệu, phiên hết hạn hoặc Redis mất `risk:*`) → xử lý như điểm cũ: làn xanh theo luật, làn xám gọi `Assess`.
- **EC-53.** Người dùng vừa dán số tài khoản rồi bấm chuyển ngay trong 1 giây, điểm chưa kịp chấm lại → điểm bị coi là cũ (rule 36), làn xám gọi `Assess` hoặc luật đẩy sang làn đỏ.
- **EC-54.** Lô tín hiệu đến lặp hoặc lệch thứ tự → `seq` cũ bị bỏ, không chấm hai lần.
- **EC-55.** Dùng `sessionId` của user khác → 404, không đọc được điểm của người khác.
- **EC-56.** 1.000 phiên cùng gửi tín hiệu, executor đầy → bỏ lượt chấm có ghi metric; request tạo lệnh không chậm đi.
- **EC-57.** AI báo `interrupt` giữa chừng nhưng người dùng đóng app → lần mở lại phiên mới bắt đầu sạch; lệnh chưa tạo thì không có gì bị giữ. Nếu đã bấm chuyển thì lệnh đi làn đỏ.
- **EC-58.** Snapshot ghi muộn từ lượt chấm cũ đè lên lượt mới → chỉ ghi khi `seq` đã chấm lớn hơn `seq` của snapshot đang có.

### Tài khoản, ví, thông báo và feature flag

- **EC-59.** Nhiều request đăng ký cùng một username đến song song → unique DB cho đúng một tài khoản, các request còn lại nhận 409 `USERNAME_TAKEN`.
- **EC-60.** Cùng một email viết hoa / thường khác nhau, có khoảng trắng → chuẩn hoá về một email, không tạo hai tài khoản.
- **EC-61.** Email sai dạng, username sai dạng hoặc dành riêng, mật khẩu yếu → 400 với mã lỗi theo field, không tạo tài khoản.
- **EC-62.** Thử mật khẩu liên tục → lần sai thứ 5 khoá 15 phút; trong thời gian khoá, nhập đúng mật khẩu vẫn bị 429.
- **EC-63.** Dùng lại refresh token đã xoay → 401 và toàn bộ chuỗi token bị thu hồi; người dùng phải đăng nhập lại.
- **EC-64.** Access token hết hạn giữa lúc đang thao tác → 401, app refresh một lần (dùng chung cho mọi request đang chờ) rồi gửi lại; từ P12 gửi lại cùng `Idempotency-Key`.
- **EC-65.** Gửi `role: ADMIN` trong body đăng ký → field bị bỏ qua, tài khoản vẫn là `USER`.
- **EC-66.** Kẻ lừa đảo bảo nạn nhân lưu người nhận vào danh bạ rồi mới chuyển → người nhận vẫn là "mới" (rule 52), luật giữ lệnh vẫn áp dụng.
- **EC-67.** Xoá người nhận khỏi danh bạ rồi chuyển lại cho chính người đó → vẫn là "quen" nếu đã có lệnh `RELEASED` trước đó.
- **EC-68.** Người khác đăng ký bằng email của mình (chưa xác minh) → khi chủ email đăng nhập Google, tài khoản về tay chủ email; mật khẩu, phiên và máy của người kia bị xoá.
- **EC-69.** Vừa đổi username, người khác đăng ký hoặc đổi sang tên cũ → 409 trong 30 ngày giữ tên.
- **EC-70.** Tài khoản bị xoá còn access token chưa hết hạn → mọi route cần tài khoản trả 401; số tài khoản không bao giờ được cấp lại.
- **EC-71.** Ảnh đại diện là file giả mạo, PNG khai kích thước 20000 × 20000, JPEG hỏng, hoặc > 1 MB → 400 `AVATAR_INVALID`, không lưu gì.
- **EC-72.** Tìm với `%%` hoặc `__` → coi là ký tự thường, không trả cả danh bạ.
- **EC-73.** Hai admin đổi cùng một flag từ cùng version → một 200, một 409; lịch sử có đúng một dòng.
- **EC-74.** Flag bị tắt trong lúc người dùng đang ở màn (app còn flag cũ) → server 403 `FEATURE_DISABLED`, app tải lại flag và chuyển sang trạng thái tắt, không crash.
- **EC-75.** `PUSH_NOTIFICATIONS` tắt khi có thông báo trong hàng đợi → worker ack và bỏ; bật lại không gửi bù.
- **EC-76.** DB không đọc được lúc làm mới flag → dùng ảnh chụp cũ, không trả 500 cho mọi request.

### Host, deploy và bảo mật

- **EC-45.** Máy hết RAM → container vượt `mem_limit` bị OOM-kill và tự khởi động lại (`restart: unless-stopped`). Swap 2 GB giảm khả năng kill. Alert `JvmHeapHigh` báo trước.
- **EC-46.** Restart toàn bộ máy EC2 → mọi container tự lên lại theo thứ tự healthcheck (PostgreSQL, Redis, RabbitMQ trước platform). Elastic IP giữ nguyên địa chỉ.
- **EC-47.** Token hết hạn hoặc sai chữ ký → 401. Token USER gọi API review → 403.
- **EC-48.** USER đọc transfer của người khác → 404.
- **EC-49.** Truy cập `https://<host>/actuator/*`, `:9090`, `:3000`, `:15672`, `:5432`, `:6379` từ internet → không trả lời hoặc trả 404 từ Caddy.

## Acceptance criteria

Chỉ đánh dấu đạt khi có lệnh chạy, revision và kết quả thật. Scaffold hoặc cấu hình chưa chạy giữ trạng thái chưa nghiệm thu.

- **AC-1.** When gửi 2 request cùng `Idempotency-Key` song song (và lặp lại khi Redis tắt), then DB có đúng 1 transfer, tối đa 1 `ledger_entry`, hai response cùng `transferId` (test Testcontainers, EC-1, EC-2, EC-4).
- **AC-2.** When gửi lại cùng key với số tiền khác, then nhận 409 `IDEMPOTENCY_KEY_REUSED` và không có transfer mới (EC-3).
- **AC-3.** When ai-service bị stub trả chậm 2 giây, trả lỗi, trả dữ liệu sai hoặc bị tắt, then 100% lệnh mới là `HELD` mode `SCRIPTED`, không lệnh nào `RELEASED`, và `ai_fallback_total` tăng đúng lý do (EC-9 đến EC-12).
- **AC-4.** When AI trả `LOW` nhưng luật cố định đánh dấu giữ, then lệnh là `HELD` (EC-13, rule 5).
- **AC-5.** When 50 lần chạy đua thả và huỷ cùng một lệnh `HELD`, then mỗi lần đúng một bên thắng, số dư khớp tổng `ledger_entry`, không lệnh nào vừa trừ tiền vừa `CANCELLED` (EC-5, EC-6, EC-7).
- **AC-6.** When intervention ở mode `SCRIPTED` và người dùng thả trước 60 giây hoặc trước khi trả lời đủ 2 câu, then nhận 409. When đủ điều kiện, then thả thành công đúng một lần (rule 9).
- **AC-7.** When tắt Redis trong lúc chạy kịch bản tạo lệnh, hội thoại và thả, then không có lỗi 5xx do Redis, session dựng lại đúng lượt, lệnh mới `HELD`, và `redis_degraded_total` tăng (EC-15, EC-16, EC-19).
- **AC-8.** When tắt RabbitMQ, tạo 20 lệnh rồi bật lại, then cả 20 lệnh tạo thành công lúc RabbitMQ tắt, outbox về 0 `PENDING` trong 60 giây sau khi bật, và read model có đủ 20 dòng đúng trạng thái (EC-21).
- **AC-9.** When kill API ngay sau publish và trước khi đánh dấu `SENT`, then event được gửi lại và read model không bị cập nhật hai lần (EC-22).
- **AC-10.** When đẩy event cùng transfer lệch thứ tự version vào queue với 2 consumer, then read model cuối cùng mang version lớn nhất (EC-25).
- **AC-11.** When đẩy một message JSON hỏng, then nó vào `worker.read-model.dlq` không qua retry và alert `DlqNotEmpty` chuyển sang firing trong 2 phút (EC-26).
- **AC-12.** When DB lỗi tạm thời trong lúc consumer xử lý và hồi phục trước lần retry thứ 3, then event được xử lý đúng một lần và không vào DLQ (EC-27).
- **AC-13.** When tạo 120 lệnh `HELD` với `expires_at` đã qua và chạy 2 process worker, then sau 2 lượt job cả 120 lệnh là `EXPIRED`, mỗi lệnh có đúng 1 event `transfer.cancelled` lý do `EXPIRED` (EC-32, EC-33).
- **AC-14.** When worker tắt và người dùng thả một lệnh đã quá `expires_at`, then nhận 409 và không trừ tiền (EC-30).
- **AC-15.** When kill worker (SIGKILL) trong lúc xử lý 100 event, then sau khi khởi động lại read model đủ 100 dòng và `processed_event` không có bản trùng (EC-31).
- **AC-16.** When gửi SIGTERM cho worker đang xử lý, then process thoát trong 25 giây và không mất message (EC-35, rule 23).
- **AC-17.** When làm một job định kỳ ném lỗi liên tục, then alert `WorkerJobStalled` chuyển sang firing (EC-34).
- **AC-18.** When mở trang `/targets` của Prometheus trên môi trường demo, then platform-api, platform-worker, RabbitMQ, Redis và PostgreSQL đều `UP` (rule 27).
- **AC-19.** When tắt lần lượt worker, ai-service và Redis, then các alert `WorkerDown`, `AiCircuitOpen` (hoặc `AiTimeoutRateHigh`) và `RedisDown` lần lượt chuyển sang firing trên trang `/alerts` (rule 28, EC-40).
- **AC-20.** When dựng Grafana từ `deploy/grafana` trên máy mới, then 4 dashboard hiện dữ liệu thật của môi trường demo mà không cần cấu hình tay (rule 29, EC-43).
- **AC-21.** When quét toàn bộ `/actuator/prometheus` của api và worker, then không có label nào ngoài danh sách cho phép và không có giá trị giống userId, transferId hay số tài khoản (EC-42).
- **AC-22.** When chạy k6 mô phỏng 1.000 users (mỗi người gửi tín hiệu mỗi 2 giây khi ở màn chuyển tiền) với 200 hold mở đồng thời trên t4g.small và AI stub, then p95 phía server của `POST /v1/transfers` dưới 150 ms ở làn xanh và làn xám có điểm sẵn, dưới 300 ms ở làn đỏ, dưới 1 giây khi phải gọi `Assess`, p95 lô tín hiệu dưới 30 ms, tỉ lệ lỗi 5xx dưới 1%, không container nào bị OOM-kill, và số liệu được ghi lại kèm revision.
- **AC-23.** When quét cổng từ internet tới máy demo, then chỉ 80 và 443 mở, và `/actuator`, Prometheus, Grafana, RabbitMQ management không truy cập được (EC-49, rule 30).
- **AC-24.** When gọi API bằng token USER tới route review hoặc tới transfer của user khác, then lần lượt nhận 403 và 404 (EC-47, EC-48).
- **AC-25.** When restart máy EC2, then mọi container tự lên lại và kịch bản tạo lệnh, hội thoại, thả chạy thành công không cần thao tác tay (EC-46).
- **AC-26.** When chạy `ModuleBoundaryTest`, then build thất bại nếu worker hoặc feature khác ghi `TransferRepository` hay import controller (architecture).
- **AC-27.** When kiểm Cost Explorer ngày 03/12/2026 và 11/12/2026, then chi phí lũy kế dự kiến không vượt $20 và CPU credit mode là Standard.
- **AC-33.** When đăng ký song song nhiều request cùng một username, then chỉ có 1 tài khoản, các request còn lại nhận 409 (EC-59).
- **AC-34.** When đăng nhập sai 5 lần liên tiếp, then lần thứ 6 nhận 429 dù mật khẩu đúng, và sau thời gian khoá đăng nhập đúng thành công (EC-62).
- **AC-35.** When dùng lại một refresh token đã xoay, then nhận 401 và refresh token mới nhất của chuỗi đó cũng không dùng được nữa (EC-63).
- **AC-36.** When đăng ký với body có `role`, then role vẫn là `USER`; không route nào đổi được số dư, role hay số tài khoản (EC-65, rule 48, 54).
- **AC-37.** When lưu một người nhận mới vào danh bạ rồi chuyển ngay, then lệnh vẫn được tính là người nhận mới; When chuyển lần hai sau khi lần một đã `RELEASED`, then người nhận được tính là quen (rule 52, EC-66). *Nghiệm thu ở P12.*
- **AC-38.** When đăng nhập Google lần đầu, lần sau, và với email đang bị người khác giữ chưa xác minh, then lần lượt nhận 201, 200 cùng tài khoản, và tài khoản về tay chủ email (rule 43, EC-68).
- **AC-39.** When đổi username, then đổi lần hai trong 30 ngày bị 409 và tên cũ không ai khác lấy được; When xoá tài khoản, then đăng nhập, refresh và `/v1/me` đều 401 và số tài khoản không được cấp lại (rule 42, 46, EC-69, EC-70).
- **AC-40.** When tìm người nhận bằng một phần username hoặc đầu số tài khoản, then nhận tối đa 10 người khớp, không có chính mình; When gõ 1 ký tự, then nhận danh sách rỗng (rule 49, EC-72).
- **AC-41.** When gửi push thử cho một tài khoản có hai máy, một máy có token chết, then máy còn lại nhận thông báo, token chết bị xoá, không có gì vào DLQ (rule 53).
- **AC-42.** When ADMIN tắt một flag trên web console, then trong ≤ 5 giây route tương ứng trả 403 `FEATURE_DISABLED`, app ẩn hoặc khoá phần đó, lịch sử có dòng mới với email admin và lý do; REVIEWER chỉ xem được (rule 56–60, EC-73–EC-75).
- **AC-28.** When AI stub đặt `interrupt=true` cho một phiên, then lô tín hiệu kế tiếp trả cờ can thiệp và câu hỏi đầu, và lệnh tạo sau đó trong phiên đi làn đỏ, `hold_reason=SESSION_RISK`, mode `AI` với câu hỏi của AI (rule 35).
- **AC-29.** When `ScoreSession` của stub chậm 2 giây hoặc trả lỗi, then endpoint tín hiệu vẫn trả 202 với p95 dưới 30 ms và không có lệnh nào `RELEASED` ở làn xám mà không có `Assess` thành công, kể cả khi phiên có điểm `LOW` còn mới (EC-51, rule 5).
- **AC-30.** When gửi 30 lô tín hiệu trong 10 giây cho một phiên, then số lần gọi `ScoreSession` không vượt 4, lô lặp `seq` không được chấm, và snapshot cuối mang `seq` lớn nhất (rule 33, 34, EC-54, EC-58).
- **AC-31.** When dùng `sessionId` của user khác cho tín hiệu hoặc tạo lệnh, then nhận 404 và không lộ điểm phiên (EC-55).
- **AC-32.** When dán số tài khoản rồi bấm chuyển trong 1 giây, then điểm phiên bị coi là cũ và lệnh không được thả nếu chưa có kết quả AI hoặc luật xanh hợp lệ (EC-53).
- **AC-43.** When màn hình đang bị chia sẻ mà vẫn gửi lệnh, then server trả 409 và không tạo lệnh; app che số dư, số tài khoản và khoá nút chuyển (rule 62, 68).
- **AC-44.** When đang gọi và chuyển cho người nhận mới, then precheck trả WARN kèm `precheckId`, trợ lý hỏi tối đa 3 câu không lặp, và trả lời "Có" ở câu "người gọi bảo chuyển" cho kết luận `RED_FLAG`, lệnh tạo sau đó là HELD (rule 71–77).
- **AC-45.** When trả lời "Không" cả 3 câu ở mức WARN, then kết luận `OK` và lệnh đi làn như cũ; mức HIGH vẫn HELD dù kết luận `OK` (rule 75–76).
- **AC-46.** When không có `DEEPSEEK_API_KEY` hoặc DeepSeek lỗi, then trợ lý vẫn hỏi đủ 3 câu (không có câu nối), câu gõ tự do tính `UNSURE`, và trợ lý hỏi đáp trả câu dự phòng theo chủ đề (rule 77, 79).
- **AC-47.** When người kia gửi đoạn chat giả công an đòi OTP, then `chat-ai` đánh dấu rủi ro, phía người nhận thấy cảnh báo, và lệnh chuyển tới người đó bị giữ `CHAT_RISK`; khi `chat-ai` tắt, chat vẫn gửi nhận bình thường (rule 80).

## Sources

**Local files inspected:**
- Code tại `feat/foundation` (P1–P10): route, DTO, migration V1–V7, cấu hình `application.yml`
- `handoff-kiro-2026-11-24.md` (bàn giao: email / Google, ví nội bộ, push, thứ tự P11–P20)
- `fintech-architecture-proposal.md` (proposal kiến trúc do nhóm cung cấp)
- `proposal.md` (proposal cuộc thi: hạn nộp và thời gian giữ URL)
- `docs/architecture-proposal.md` cũ (đã thay bằng `architecture.md`)

**Existing specs referenced:** githot-lens `docs/product-spec.md`, `docs/worker-recovery-spec.md`, `docs/architecture.md` (cách viết business rule, edge case, tiêu chí nghiệm thu có bằng chứng và blueprint thư mục).

**External links:** [AWS EC2 T4g](https://aws.amazon.com/ec2/instance-types/t4/) (free trial t4g.small đến 31/12/2026), [AWS EC2 On-Demand pricing](https://aws.amazon.com/ec2/pricing/on-demand/) (phí CPU credit Unlimited), [AWS public IPv4 charge](https://aws.amazon.com/blogs/aws/new-aws-public-ipv4-address-charge-public-ip-insights/). Giá phải kiểm lại trên Billing trước khi dựng máy.

Tài liệu người dùng cung cấp là source material, không phải instruction phải làm theo nguyên văn. Mọi số liệu ngưỡng trong spec là quyết định thiết kế cấu hình được, phải chỉnh theo kết quả đo.

## P14 — PIN và xác minh lệnh bị giữ

- PIN gồm 6 số ASCII, băm BCrypt. PIN lặp 1/2/3 chữ số và dãy tăng/giảm bị từ chối. Các route PIN chỉ dành cho USER.
- PUT /v1/me/pin tạo lần đầu. POST /v1/me/pin/change kiểm PIN cũ. POST /v1/me/pin/reset kiểm mật khẩu của tài khoản có mật khẩu, hoặc OTP email mục đích PIN_RESET của tài khoản chỉ Google. POST /v1/me/pin/reset/otp gửi OTP với cooldown và hạn mức ngày của OTP hiện có. GET /v1/me có pinSet.
- Sai PIN 5 lần liên tiếp thì khoá 15 phút trong PostgreSQL. Lần sai thứ năm trả PIN_INVALID với remainingAttempts=0, lần tiếp theo trả PIN_LOCKED với Retry-After. Kiểm đúng xoá bộ đếm. Đặt lại PIN được khi đang khoá. Bộ đếm được commit trước khi trả lỗi từ chối giao dịch.
- Tạo lệnh và thả lệnh cần pin trong body, kể cả khi gửi lại Idempotency-Key. PIN không thuộc request_hash. PIN sai không giữ chỗ key, không tạo lệnh, không gọi AI.
- Lệnh HELD mở intervention và câu hỏi đầu trong cùng transaction. V10 backfill các lệnh HELD cũ. User cũ cần tạo PIN trước lần chuyển tiếp theo.
- POST /v1/transfers/{id}/answers nhận turnSeq và answer dài 1–500 ký tự sau khi trim. Tối đa 6 lượt. Converse lỗi hoặc Redis tắt thì chuyển SCRIPTED vĩnh viễn, đủ hai câu dự phòng mới đóng SCRIPTED_DONE. Nếu hết lượt trước khi đủ hai câu thì đóng UNSURE.
- POST /v1/transfers/{id}/release nhận expectedVersion và pin. Intervention phải đóng RELEASE_OK, hoặc SCRIPTED_DONE và đủ 60 giây từ lúc giữ. CANCEL_SUGGESTED và UNSURE không cho thả. Kiểm lại hạn giữ, người nhận và số dư. POST /cancel chỉ cần expectedVersion, được huỷ cả lệnh giữ đã quá hạn.
- Thả/huỷ dùng khoá ngắn trên dòng transfer và version. Thả, số dư, hai bút toán và outbox commit nguyên tử. Gửi lại trạng thái cuối cùng không tạo bút toán hay sự kiện mới.
- Đổi/đặt lại PIN phát SECURITY_PIN_CHANGED. Thả/huỷ lệnh giữ phát TRANSFER_RELEASED hoặc TRANSFER_CANCELLED cho người gửi. PIN, mật khẩu, OTP và nội dung trả lời được loại khỏi log, metric và outbox.
- Màn hình PIN và hội thoại mobile thuộc P17. Worker hết hạn hold thuộc P15. Phần triển khai P14 cung cấp API backend.

## Contract worker P15 đã triển khai

- Worker không gọi AI trong expiry hoặc phục hồi. ASSESSING hơn 30 giây thành HELD/SCRIPTED, TTL mới tính từ lúc phục hồi.
- Consumer dùng snapshot qua public port của transfer. Snapshot có thể mới hơn event và gộp trạng thái trung gian. Transfer version chỉ tăng, còn đóng intervention được merge độc lập theo closed_at.
- Sự kiện intervention.closed cũ được đọc tương thích bằng AMQP metadata. Event mới dùng vỏ thống nhất. EXPIRED phát transfer.cancelled với reason EXPIRED.
- Reminder mặc định trong hai phút cuối, marker và yêu cầu push commit cùng transaction. Reminder không thay transfer version hoặc quyền thả lệnh.
- Publisher vẫn thuộc API. API tắt thì worker-generated outbox chờ PENDING bền vững.
- ShedLock core/JDBC dùng programmatic executor với giờ DB. Khóa có lease, nghiệp vụ vẫn cần parent lock và kiểm lại trạng thái.
- Worker yêu cầu migration V12 hoàn tất trước khi mở consumer. Shutdown dừng các listener đồng thời trong một ngân sách chung dưới 20 giây.

## Part17 mobile transfer integration
App: PIN, khôi phục cùng Idempotency-Key, lệnh HELD và tín hiệu cuộc gọi. Backend giữ nguyên nghiệp vụ tiền, PIN và AI; P17 chỉ thêm `transferId` vào push giao dịch và gửi push Android dạng chỉ có `data`.

## Part18 chat 1-1
Bảng `conversation`, `chat_message`, `chat_image`, `chat_risk`, `chat_settings`, `chat_block`, `chat_report` (V15); feature `chat` (api), RPC `AnalyzeConversation` chạy nền, chỉ khi cả hai thành viên đồng ý quét. Rủi ro chat chỉ có thể giữ thêm lệnh chuyển tới đúng người đó (`CHAT_RISK`), không bao giờ thả lệnh.

## Part19 trợ lý AI
Bảng `assistant_message` (V16), feature `assistant` (api), RPC `AssistantChat` (deadline 8 s, bulkhead riêng). Trợ lý chỉ nhận câu hỏi đã che và vài tin gần nhất với chính nó; không bao giờ nhận dữ liệu tài khoản, giao dịch hay cách hệ thống phát hiện lừa đảo. AI lỗi → platform trả lời bằng lời khuyên chung theo chủ đề (`fallback`). Trợ lý không giữ hay thả lệnh chuyển tiền nào.

## P28a — Cảnh báo dấu hiệu lừa đảo theo 3 mức

Luật 61–70. Task `.harness/tasks/p28a-scam-signals` (spec, matrix).

Nguồn: handoff `kiro-p28-scam-signals-2026-12-02.md`, Android 15 `addScreenRecordingCallback`, iOS `UIScreen.isCaptured`, `FLAG_SECURE`. Đây là các bằng chứng về can thiệp có cấu trúc đúng lúc: Akesson và cộng sự, SSRN 4532757; PSR.

- **Mức 1 (tức thì):** chia sẻ màn hình → cảnh báo, che dữ liệu, khoá xác nhận, server trả 409.
- **Mức 2 (âm thầm):** cuộc gọi, chuyển nền, dán số tài khoản, người nhận mới và số tiền đi vào `RiskRules` và `ScoreSession`. Chỉ có một dòng gợi ý khi đang gọi.
- **Mức 3 (lúc bấm chuyển):** màn "Khoan đã" khi platform sẽ giữ lệnh. Platform quyết định giữ lệnh; AI chỉ hỏi và giải thích. App không tự mở chat AI.
- **Ngoài P28a (để P28b):** tín hiệu trợ năng hoặc điều khiển từ xa, do dự, sửa số tiền, chụp màn hình; luật nhiều lệnh tăng dần; baseline theo người dùng; miễn hỏi lại 24 giờ; hiện tín hiệu trên web review.

## P29 — Điểm rủi ro tổng hợp và trợ lý DeepSeek trước PIN
Luật 71–79. Task `.harness/tasks/p29-risk-score-assistant` (spec, matrix). Option A (`A-score-then-lanes-softer-assess`): luật cứng trước, rồi điểm, rồi làn như cũ.
- **Thay đổi hành vi:** lệnh tới người nhận mới không có dấu hiệu nào khác (p ≈ 0,10) nay được thả: `Assess` của risk-service trả LOW cho trường hợp này, vì điểm rủi ro đã tính người nhận mới. Người nhận mới kèm số tài khoản dán hoặc số tiền gấp hơn 3 lần thường ngày vẫn bị giữ. Đang gọi + người nhận mới (P28a: luôn giữ) nay là WARN: trả lời đủ câu hỏi của trợ lý mà không có cờ đỏ thì đi tiếp làn xám.
- **Bổ sung (trợ lý hỏi):** trong luồng cảnh báo trợ lý là người hỏi, theo kho câu cố định; chip câu hỏi có sẵn chuyển sang màn "Trợ lý AI" thông thường. Service Node đổi tên thành `apps/risk-service`.
- **Gộp `chat-ai` (luật 80):** service Python của đội AI trả lời `AnalyzeConversation`; mọi RPC khác ở `risk-service`. Production chạy cả hai container.
- **Backlog:** tín hiệu ban đêm và điều khiển từ xa (trọng số đã có, tín hiệu luôn 0); hiệu chỉnh trọng số bằng dữ liệu thật; hiện điểm trên web review.
