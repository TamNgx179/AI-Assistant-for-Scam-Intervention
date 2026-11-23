# Đặc tả yêu cầu — Platform của AI Assistant for Scam Intervention

Đây là yêu cầu nghiệm thu cho phần **platform** (platform-api, platform-worker và hạ tầng Redis, RabbitMQ, PostgreSQL, Prometheus, Grafana). Không phải tuyên bố đã triển khai. Thiết kế chi tiết nằm trong [architecture.md](architecture.md). Mô hình, prompt và chất lượng câu hỏi của AI service do đội AI sở hữu và **không** được đặc tả ở đây. Spec này chỉ quy định cách platform gọi AI và xử lý khi AI lỗi.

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

## Scope

### In scope

- Đăng ký và đăng nhập bằng **số điện thoại + mật khẩu** (JWT access token + refresh token xoay vòng), đăng xuất. Tài khoản REVIEWER được tạo sẵn bằng seed.
- Hồ sơ tối thiểu (tên hiển thị, số điện thoại, số dư giả lập cấp khi đăng ký) và danh bạ người nhận đã lưu.
- Phiên theo dõi hành vi: mở phiên, nhận lô tín hiệu liên tục, chấm điểm nền qua `ScoreSession`, can thiệp sớm, phân làn xanh/xám/đỏ khi bấm chuyển.
- Tạo lệnh chuyển có idempotency, luật rủi ro cố định, gọi `Assess` có deadline, quyết định `RELEASED` hoặc `HELD`.
- Hội thoại xác minh qua `Converse`, câu hỏi dự phòng khi AI lỗi, thả hoặc huỷ lệnh bị giữ, ghi sổ một lần.
- Redis: idempotency fast path, session hội thoại, khoá lượt trả lời, rate limit, cache baseline, và hành vi khi Redis mất.
- Transactional outbox, publisher confirm, topology RabbitMQ có DLQ.
- platform-worker: consumer read model (1–2 consumer), hết hạn hold, xử lý `ASSESSING` bị kẹt, dọn dữ liệu, ShedLock, shutdown an toàn.
- API dashboard review chỉ đọc.
- Prometheus (scrape, metric riêng, alert rule), Grafana (datasource và dashboard provision từ repo).
- Deploy Docker Compose trên một EC2 t4g.small, giới hạn bộ nhớ, HTTPS qua Caddy, load test k6.

### Out of scope

- Mô hình AI, prompt, chất lượng phân loại rủi ro và nội dung câu hỏi (đội AI sở hữu).
- Người duyệt thả hoặc huỷ lệnh từ dashboard. Nếu thêm sau này phải đi qua `TransferStateMachine`.
- Chuyển tiền thật, kết nối ngân hàng, push notification.
- Đăng nhập bằng Google, Apple hay bất kỳ nhà cung cấp bên ngoài nào; OTP SMS; quên mật khẩu; đổi số điện thoại; avatar; xoá tài khoản.
- Alertmanager gửi thông báo ra ngoài, ALB, RDS, Amazon MQ, ElastiCache, read replica, multi-AZ.
- Chi tiết UI mobile và web (chỉ cần gọi đúng hợp đồng API).

## Constraints

- Hạn nộp 03/12/2026 23:59:59 giờ Việt Nam. Môi trường online chạy liên tục đến hết 11/12/2026.
- Tổng chi AWS ≤ $20 (credit). Một EC2 t4g.small, Docker Compose, CPU credit mode Standard, AWS Budgets cảnh báo ở $10 và $15.
- Java 21, Spring Boot, một codebase và một JAR chạy hai profile `api` và `worker`. Không tách thêm microservice.
- PostgreSQL là nguồn chuẩn duy nhất. Redis không bật persistence và không được là nơi duy nhất giữ dữ liệu nào.
- Tiền lưu và tính bằng số nguyên đồng (`bigint` / `long`). Không dùng `float` hay `double` cho tiền.
- Bộ nhớ container theo bảng trong `architecture.md`. Tổng không vượt khoảng 1,7 GB để còn chỗ cho OS.
- Mọi test thay đổi tiền hoặc trạng thái chạy trên PostgreSQL, Redis và RabbitMQ thật (Testcontainers). Không mock service trong các test này.
- Actuator, Prometheus, Grafana, RabbitMQ management, PostgreSQL và Redis không mở ra internet.
- Không log token, mật khẩu, số tài khoản đầy đủ hay nội dung câu trả lời. Metric không có label chứa userId, transferId hay số tài khoản.

## Business rules

1. Mọi `POST /v1/transfers` phải có header `Idempotency-Key` dạng UUID. Thiếu hoặc sai dạng trả 400.
2. Cùng user và cùng key: body giống hệt (so `request_hash`) trả lại đúng kết quả lần đầu với 200. Body khác trả 409 `IDEMPOTENCY_KEY_REUSED`. Unique `(user_id, idempotency_key)` trong PostgreSQL là chuẩn, key Redis `idem:*` (TTL 24 giờ) chỉ là đường kiểm tra nhanh.
3. `isNewPayee` và `amountVsBaseline` do server tính; giá trị client gửi cho các trường này bị bỏ qua. Lô tín hiệu phiên chỉ nhận loại sự kiện trong danh sách cho phép của `architecture.md` và không chứa nội dung gõ phím, tin nhắn hay danh bạ; sự kiện lạ bị bỏ qua. Signal từ client bị chặn khoảng giá trị: `msFromOpenToConfirm` 0–3.600.000, `backgroundCount` 0–100, `confirmAttempts` 0–20.
4. Luật cố định đánh dấu **cần giữ** khi có ít nhất một điều kiện: người nhận mới và (dán số tài khoản hoặc xác nhận dưới 5 giây hoặc app xuống nền từ 2 lần); số tiền lớn hơn 3 lần baseline; xác nhận từ 3 lần trở lên. Ngưỡng nằm trong cấu hình, không hard-code.
5. Khi bấm chuyển, lệnh được phân làn. **Xanh** (luật không bắt gì, người nhận quen, số tiền trong baseline, và điểm phiên nếu có là `LOW` còn mới ≤ 5 giây) thì `RELEASED` ngay, không gọi AI. **Đỏ** (luật bắt dấu hiệu rõ, hoặc điểm phiên `HIGH`/`interrupt=true`) thì `HELD` ngay. **Xám** (còn lại) dùng điểm phiên nếu còn mới; thiếu hoặc cũ thì gọi `Assess`, chỉ `RELEASED` khi `Assess` trả `LOW` và `interrupt=false` trong deadline.
6. Ở làn xám, AI timeout (quá 800 ms với `Assess`), lỗi, circuit mở, bulkhead đầy hoặc user hết rate limit AI đều dẫn tới `HELD` với câu hỏi dự phòng (mode `SCRIPTED`). Không có lỗi nào dẫn tới `RELEASED`.
7. Trạng thái transfer hợp lệ: `ASSESSING → RELEASED | HELD`; `HELD → RELEASED | CANCELLED | EXPIRED`. `RELEASED`, `CANCELLED`, `EXPIRED` là trạng thái cuối. Mọi chuyển trạng thái đi qua `TransferStateMachine`, kiểm `version` (optimistic lock) và ghi một outbox event trong cùng transaction.
8. Ghi sổ (trừ số dư và tạo `ledger_entry`) chỉ xảy ra khi chuyển sang `RELEASED`, trong cùng transaction, với unique `ledger_entry(transfer_id)`. Số dư không đủ tại thời điểm thả trả 422 và lệnh giữ nguyên trạng thái.
9. Lệnh `HELD` chỉ được thả khi intervention đã đóng và một trong hai điều kiện đúng: AI khuyến nghị `RELEASE_OK`; hoặc intervention ở mode `SCRIPTED`, đã trả lời đủ 2 câu dự phòng và đã qua 60 giây kể từ lúc giữ. Khuyến nghị `CANCEL_SUGGESTED` hoặc `UNSURE` không cho thả, người dùng chỉ được huỷ hoặc chờ hết hạn.
10. Người dùng được huỷ lệnh `HELD` bất cứ lúc nào. Huỷ không đổi số dư.
11. Hội thoại tối đa 6 lượt hỏi. Đến lượt thứ 6 mà AI chưa đóng thì platform đóng với khuyến nghị `UNSURE`.
12. Mỗi lần chỉ xử lý một câu trả lời cho một transfer (khoá `lock:converse:{transferId}` trên Redis, dự phòng `SELECT … FOR UPDATE`). `turnSeq` trùng lượt vừa xử lý trả lại kết quả cũ. `turnSeq` lệch khác trả 409.
13. `Converse` có deadline 4.000 ms. Lỗi hoặc timeout trong hội thoại chuyển intervention sang mode `SCRIPTED` cho các lượt còn lại, không quay lại AI trong cùng intervention.
14. Lệnh `HELD` quá 15 phút kể từ lúc giữ (`expires_at`) bị worker chuyển sang `EXPIRED`. Lệnh kẹt `ASSESSING` quá 30 giây bị worker chuyển sang `HELD` mode `SCRIPTED`. Worker thực hiện qua `TransferService`, không update SQL trực tiếp.
15. Rate limit cửa sổ cố định trên Redis: tạo lệnh 10/phút/user, trả lời 30/phút/user, mở phiên 20/phút/user, lô tín hiệu 60/phút/phiên, đăng ký 5/phút/IP, đăng nhập 5/phút/số điện thoại và 20/phút/IP, refresh 30/phút/user. Vượt trả 429 kèm `Retry-After`.
16. Khi Redis không dùng được: idempotency dựa vào unique DB; session hội thoại dựng lại từ `dialogue_turn`; khoá lượt dùng `SELECT … FOR UPDATE`; baseline tính từ 30 lệnh gần nhất; rate limit tạo lệnh và đăng nhập được bỏ qua và tăng `redis_degraded_total`; **không gọi AI** (vì không kiểm được quota AI và không có điểm phiên); lô tín hiệu vẫn trả 202 nhưng `risk` là `UNKNOWN`; lệnh ở làn xanh vẫn được thả theo luật, các làn khác thành `HELD` mode `SCRIPTED`. Không dùng bộ đếm trong RAM để thay.
17. Outbox event được ghi trong cùng transaction với thay đổi nghiệp vụ. Publisher chỉ đánh dấu `SENT` sau khi RabbitMQ confirm. Lỗi publish thì lùi lần thử theo backoff 1 s nhân đôi, tối đa 60 s, và không bao giờ xoá event chưa gửi.
18. Message RabbitMQ là persistent, `message_id` bằng id outbox. Exchange, queue và DLX được khai báo sẵn trong `definitions.json` và khai báo lại (idempotent) khi ứng dụng khởi động.
19. Consumer dùng manual ack, prefetch 5, số consumer cấu hình 1–2 (`WORKER_CONSUMERS`). Chỉ ack sau khi transaction DB commit.
20. Consumer idempotent: event đã có trong `processed_event(event_id, consumer)` thì ack và bỏ qua. Read model chỉ cập nhật khi `transferVersion` của event lớn hơn version đang lưu.
21. Lỗi xử lý tạm thời được retry tối đa 3 lần trong consumer (1 s, 2 s, 4 s), sau đó reject không requeue để vào DLQ. Lỗi vĩnh viễn (JSON sai, schemaVersion không hỗ trợ, thiếu trường bắt buộc) vào DLQ ngay. Không tự tiêu thụ lại DLQ.
22. Job định kỳ của worker có ShedLock nên chỉ chạy một nơi dù có nhiều process worker. Mỗi job xử lý theo lô có giới hạn (expiry 100 dòng, cleanup 1.000 dòng) và ghi `worker_job_last_success_timestamp_seconds`.
23. Khi nhận SIGTERM, worker ngừng nhận message mới, hoàn tất message đang xử lý trong tối đa 20 giây. Message chưa ack được RabbitMQ giao lại. API cũng tắt có thời hạn 20 giây.
24. Outbox `SENT` và `processed_event` quá 7 ngày bị xoá. Transfer, intervention, dialogue_turn và ledger_entry không bị xoá trong thời gian demo.
25. API review chỉ cho role `REVIEWER`. Danh sách và thống kê đọc từ `review_transfer_view` và luôn trả kèm `asOf` (thời điểm event mới nhất đã chiếu). Chi tiết một lệnh đọc transcript từ bảng gốc.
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
36. Điểm phiên cũ hơn 5 giây hoặc chấm trên `seq` thấp hơn sự kiện cuối có ý nghĩa (ví dụ vừa `field_paste`) thì coi là cũ ở làn xám.
37. Số điện thoại được chuẩn hoá về dạng E.164 (`0912 345 678`, `+84912345678`, `84912345678` đều thành `+84912345678`) và là duy nhất. Chỉ nhận số di động Việt Nam hợp lệ (10 chữ số sau khi đổi về đầu `0`).
38. Đăng ký nhận số điện thoại, mật khẩu, tên hiển thị (1–80 ký tự). Mật khẩu 8–72 ký tự, có cả chữ và số, lưu bằng BCrypt. Đăng ký thành công trả token ngay (không OTP trong bản demo), role luôn là `USER`, số dư khởi tạo 50.000.000 đ (cấu hình được). Số đã tồn tại trả 409.
39. Đăng nhập sai số hoặc sai mật khẩu đều trả cùng một lỗi 401 `INVALID_CREDENTIALS`. Sai 5 lần liên tiếp thì khoá đăng nhập số đó 15 phút (trả 429 kèm `Retry-After`); đăng nhập đúng đặt lại bộ đếm.
40. Access token là JWT hạn 15 phút, chứa `sub` (userId) và `role`. Refresh token là chuỗi ngẫu nhiên 256 bit, chỉ lưu bản băm SHA-256 trong PostgreSQL, hạn 30 ngày, **xoay vòng** mỗi lần refresh. Dùng lại một refresh token đã bị xoay thì thu hồi cả chuỗi token đó (phát hiện bị đánh cắp). Đăng xuất thu hồi refresh token hiện tại.
41. Tài khoản `REVIEWER` chỉ được tạo bằng seed/migration. API đăng ký không nhận và không đặt được role.
42. `GET /v1/me` trả tên, số điện thoại đã che một phần, role và số dư. `PATCH /v1/me` chỉ sửa được tên hiển thị; không sửa số điện thoại, role hay số dư qua API.
43. Danh bạ người nhận: thêm, xem, xoá. Số tài khoản 6–20 chữ số, mã ngân hàng thuộc danh sách cho phép, tên ≤ 80 ký tự, tối đa 50 người nhận/user, không trùng `(bankCode, accountNumber)` trong cùng user.
44. Người nhận được coi là **quen** chỉ khi đã có ít nhất một lệnh `RELEASED` tới đúng tài khoản đó trước đây. Chỉ lưu vào danh bạ thì chưa tính là quen (kẻ lừa đảo hay bảo nạn nhân "lưu số này trước").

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
- **EC-16.** Redis restart giữa hội thoại và mất `iv:{transferId}` → lượt tiếp theo dựng lại session từ `dialogue_turn`, đúng số lượt và câu hỏi cuối.
- **EC-17.** Redis đầy `maxmemory` và xoá key theo `volatile-ttl` → mất key idempotency hoặc bộ đếm chỉ làm giảm tốc độ hoặc nới rate limit, không tạo lệnh trùng và không thả sai.
- **EC-18.** Khoá `lock:converse` còn nhưng process giữ khoá đã chết → khoá tự hết sau 10 giây, lượt sau xử lý bình thường.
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

### Đăng ký, đăng nhập, hồ sơ và người nhận

- **EC-59.** Hai request đăng ký cùng số điện thoại đến song song → unique DB cho đúng một tài khoản, request còn lại nhận 409.
- **EC-60.** Cùng một số nhập theo nhiều dạng (`0912…`, `+84912…`, có dấu cách) → chuẩn hoá về một số, không tạo hai tài khoản.
- **EC-61.** Số không phải di động Việt Nam hoặc mật khẩu yếu → 400 với mã lỗi rõ ràng, không tạo tài khoản.
- **EC-62.** Thử mật khẩu liên tục → lần sai thứ 5 khoá 15 phút; trong thời gian khoá, nhập đúng mật khẩu vẫn bị 429.
- **EC-63.** Dùng lại refresh token đã xoay → 401 và toàn bộ chuỗi token bị thu hồi; người dùng phải đăng nhập lại.
- **EC-64.** Access token hết hạn giữa lúc đang chuyển tiền → 401, app refresh một lần rồi gửi lại cùng `Idempotency-Key`, không tạo lệnh trùng.
- **EC-65.** Gửi `role: REVIEWER` trong body đăng ký → field bị bỏ qua, tài khoản vẫn là `USER`.
- **EC-66.** Kẻ lừa đảo bảo nạn nhân lưu người nhận vào danh bạ rồi mới chuyển → người nhận vẫn là "mới" (rule 44), luật giữ lệnh vẫn áp dụng.
- **EC-67.** Xoá người nhận khỏi danh bạ rồi chuyển lại cho chính tài khoản đó → vẫn là "quen" nếu đã có lệnh `RELEASED` trước đó, vì lịch sử nằm ở bảng transfer.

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
- **AC-33.** When đăng ký song song 10 request cùng một số điện thoại viết theo nhiều dạng, then chỉ có 1 tài khoản, 9 request còn lại nhận 409 (EC-59, EC-60).
- **AC-34.** When đăng nhập sai 5 lần liên tiếp, then lần thứ 6 nhận 429 dù mật khẩu đúng, và sau 15 phút đăng nhập đúng thành công (EC-62).
- **AC-35.** When dùng lại một refresh token đã xoay, then nhận 401 và refresh token mới nhất của chuỗi đó cũng không dùng được nữa (EC-63).
- **AC-36.** When đăng ký với body có `role: REVIEWER` hoặc `PATCH /v1/me` gửi `balance`, then role vẫn là `USER` và số dư không đổi (EC-65, rule 41, 42).
- **AC-37.** When lưu một người nhận mới vào danh bạ rồi chuyển ngay, then lệnh vẫn được tính là người nhận mới; When chuyển lần hai sau khi lần một đã `RELEASED`, then người nhận được tính là quen (rule 44, EC-66).
- **AC-28.** When AI stub đặt `interrupt=true` cho một phiên, then lô tín hiệu kế tiếp trả cờ can thiệp và câu hỏi đầu, và lệnh tạo sau đó trong phiên đi làn đỏ (rule 35).
- **AC-29.** When `ScoreSession` của stub chậm 2 giây hoặc trả lỗi, then endpoint tín hiệu vẫn trả 202 với p95 dưới 30 ms và không có lệnh nào `RELEASED` ở làn xám mà không có `Assess` thành công (EC-51).
- **AC-30.** When gửi 30 lô tín hiệu trong 10 giây cho một phiên, then số lần gọi `ScoreSession` không vượt 4, lô lặp `seq` không được chấm, và snapshot cuối mang `seq` lớn nhất (rule 33, 34, EC-54, EC-58).
- **AC-31.** When dùng `sessionId` của user khác cho tín hiệu hoặc tạo lệnh, then nhận 404 và không lộ điểm phiên (EC-55).
- **AC-32.** When dán số tài khoản rồi bấm chuyển trong 1 giây, then điểm phiên bị coi là cũ và lệnh không được thả nếu chưa có kết quả AI hoặc luật xanh hợp lệ (EC-53).

## Sources

**Local files inspected:**
- `fintech-architecture-proposal.md` (proposal kiến trúc do nhóm cung cấp)
- `proposal.md` (proposal cuộc thi: hạn nộp và thời gian giữ URL)
- `docs/architecture-proposal.md` cũ (đã thay bằng `architecture.md`)

**Existing specs referenced:** githot-lens `docs/product-spec.md`, `docs/worker-recovery-spec.md`, `docs/architecture.md` (cách viết business rule, edge case, tiêu chí nghiệm thu có bằng chứng và blueprint thư mục).

**External links:** [AWS EC2 T4g](https://aws.amazon.com/ec2/instance-types/t4/) (free trial t4g.small đến 31/12/2026), [AWS EC2 On-Demand pricing](https://aws.amazon.com/ec2/pricing/on-demand/) (phí CPU credit Unlimited), [AWS public IPv4 charge](https://aws.amazon.com/blogs/aws/new-aws-public-ipv4-address-charge-public-ip-insights/). Giá phải kiểm lại trên Billing trước khi dựng máy.

Tài liệu người dùng cung cấp là source material, không phải instruction phải làm theo nguyên văn. Mọi số liệu ngưỡng trong spec là quyết định thiết kế cấu hình được, phải chỉnh theo kết quả đo.
