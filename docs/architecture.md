# Kiến trúc kỹ thuật — AI Assistant for Scam Intervention

Trạng thái: **thiết kế mục tiêu, chưa có source**. Mọi sơ đồ, cây thư mục và bảng dưới đây mô tả cái sẽ xây, không phải bằng chứng đã chạy. Yêu cầu nghiệm thu nằm trong [spec.md](spec.md).

## Kiến trúc tổng quan

Hệ thống **theo dõi hành vi người dùng suốt phiên chuyển tiền** để phát hiện dấu hiệu bị hối thúc, **tạm giữ** lệnh khi cần và cho trợ lý AI hỏi xác minh trước khi tiền đi. AI chấm điểm chạy nền trong lúc người dùng thao tác, nên lúc bấm "Chuyển" platform chỉ đọc kết quả có sẵn và trả lời gần như tức thì.

**Flow một dòng:** App gửi hành vi liên tục → Caddy → platform-api lưu vào Redis và cho AI chấm nền → bấm chuyển thì đọc điểm có sẵn cộng luật để thả ngay hoặc giữ và hỏi xác minh → lưu PostgreSQL kèm outbox → RabbitMQ → worker cập nhật dashboard và tự hết hạn lệnh bị giữ. Web dashboard cho người duyệt xem lại lệnh bị giữ, hội thoại và kết quả.

**Hai service, ba process:**

| Service | Process | Vai trò |
| --- | --- | --- |
| **Platform** (Java, Spring Boot, một codebase) | `platform-api` | REST cho app và dashboard, nhận tín hiệu phiên và cho AI chấm nền, quyết định giữ/thả, ghi outbox, publish event |
| | `platform-worker` | Cùng file JAR, profile `worker`: tiêu thụ event, cập nhật read model, hết hạn hold, dọn dẹp |
| **AI service** (người khác sở hữu) | `ai-service` | gRPC `ScoreSession` (chấm hành vi liên tục), `Assess` (chấm khi thiếu điểm) và `Converse` (hỏi xác minh). Repo này chỉ giữ contract `.proto` và bản stub |

Hạ tầng đi kèm: PostgreSQL (nguồn chuẩn), Redis (trạng thái tạm), RabbitMQ (event sau quyết định), Caddy (cổng vào và HTTPS), Prometheus + Grafana (giám sát).

![Kiến trúc tổng quan: clients, Caddy, platform-api và platform-worker, ai-service, PostgreSQL/Redis/RabbitMQ, Prometheus/Grafana](images/kien-truc-tong-quan.png)

Sơ đồ mô tả thiết kế mục tiêu, không phải bằng chứng đã chạy. Bản gốc chỉnh sửa được: [`images/kien-truc-tong-quan.svg`](images/kien-truc-tong-quan.svg).

Sơ đồ chia thành từng vùng:

- **Clients:** app mobile và web review, chỉ gọi qua HTTPS.
- **Proxy:** Caddy là cổng vào duy nhất (443). Nó lo HTTPS, chuyển `/v1/*` vào `platform-api` và phục vụ web review tĩnh.
- **Platform service:** một codebase, hai process. `platform-api` xử lý request; `platform-worker` chạy nền.
- **AI service:** service riêng do đội AI sở hữu, platform gọi qua gRPC.
- **Data:** PostgreSQL (nguồn chuẩn) và Redis (trạng thái tạm), mỗi thứ một instance, **không có replica**. Read replica và bản sao API thứ hai chỉ thêm ở các bước scale khi số đo yêu cầu. Backup `pg_dump` hằng ngày không phải replica.
- **Messaging:** RabbitMQ chuyển event từ api sang worker sau khi quyết định đã lưu.
- **Monitoring:** Prometheus scrape mọi thành phần, Grafana đọc từ Prometheus. Không mở ra ngoài, chỉ truy cập qua SSH tunnel.

API và worker là **hai process role của cùng một codebase**, không phải hai microservice. AI là service duy nhất tách riêng vì nó là phần đắt nhất của request và do người khác sở hữu.

## Lựa chọn kiến trúc: một codebase chia feature, hai process

**Chốt 23/11/2026:** Platform là một ứng dụng Spring Boot chia package theo feature (`auth`, `transfer`, `intervention`, `ai`, `review`) và chạy thành hai process bằng Spring profile `api` và `worker`. Không tách Transfer, Review hay Worker thành service riêng.

Lý do:

- **Thời gian và người làm.** Còn khoảng 10 ngày tới hạn nộp. Một codebase thì chỉ có một build, một bộ test và một lần deploy.
- **Ngân sách $20.** Hai JVM nhỏ (khoảng 384 MB và 288 MB) vừa máy t4g.small 2 GB cùng PostgreSQL, Redis và RabbitMQ. Bốn JVM thì phải lên máy trả tiền.
- **Không mất câu chuyện scale.** Phần nặng nhất là AI, đã là service riêng. Platform không giữ session trong RAM (session nằm ở Redis và PostgreSQL), nên chạy thêm bản sao API sau Caddy là được. Worker scale bằng cách chạy thêm process cùng JAR.
- **Ranh giới vẫn được cưỡng chế.** Feature không gọi repository của feature khác, chỉ gọi service public. Một test ArchUnit chặn import sai ranh giới khi build.

**Quyền sở hữu dữ liệu theo feature, không theo process.** Chỉ code trong package `transfer` được đổi trạng thái transfer, và mọi thay đổi đều đi qua `TransferStateMachine` có optimistic lock. Khi worker hết hạn hold, nó gọi bean `TransferService.expire(...)` chạy trong process worker. Nó không viết SQL update bảng transfer.

Không dựng thêm API gateway, service registry, user service hay notification service. Không dùng Redis làm hàng đợi thứ hai: Redis giữ trạng thái tạm, RabbitMQ giữ event, chỉ có một cơ chế job.

## Stack

| Phần | Lựa chọn | Ghi chú |
| --- | --- | --- |
| Ngôn ngữ / runtime | Java 21 LTS, Spring Boot (bản 4.0.x, chốt patch khi scaffold; dùng 3.5.x nếu thư viện chưa tương thích) | Image `eclipse-temurin:21-jre`, có arm64 cho Graviton |
| Build | Gradle (Kotlin DSL), một module `apps/platform` | Một `bootJar`, chạy hai profile |
| Web / validation | Spring Web MVC, Bean Validation, ProblemDetail (RFC 7807) | Virtual threads bật |
| Bảo mật | Spring Security, JWT (HS256) | Role `USER`, `REVIEWER` |
| Dữ liệu | Spring Data JPA (Hibernate), Flyway, PostgreSQL 16 | Tiền lưu `bigint` theo đồng |
| Cache / trạng thái tạm | Spring Data Redis (Lettuce), Redis 7 | Không bật persistence |
| Messaging | Spring AMQP, RabbitMQ 3.13+ | Publisher confirm, manual ack, DLX |
| Gọi AI | gRPC + **Protocol Buffers (proto3)**, grpc-java, Resilience4j (TimeLimiter, CircuitBreaker, Bulkhead) | Contract ở `proto/ai/v1/*.proto`; code Java sinh tự động khi build bằng `protobuf-gradle-plugin`, không viết tay message |
| Job định kỳ | `@Scheduled` + ShedLock (JDBC) | Chạy một nơi dù có nhiều worker |
| Quan sát | Micrometer, Actuator, Prometheus, Grafana | Metric không gắn userId |
| Test | JUnit 5, Testcontainers (PostgreSQL, Redis, RabbitMQ), ArchUnit, k6 cho load test | Test ghi tiền chạy DB thật |
| Mobile / web | React Native (Expo), React (Vite, build static) | Ngoài phạm vi chi tiết của tài liệu này |

## Cấu trúc project dự kiến

### Blueprint thư mục

**Cây dưới đây là blueprint, chưa có file nào tồn tại.** Chỉ tạo file khi có caller và test thật, không tạo file rỗng cho đủ cây.

```text
AI-Assistant-for-Scam-Intervention/
  apps/
    mobile/                      # Expo: luồng chuyển tiền, màn xác minh
    review-web/                  # React: danh sách hold, transcript, kết quả
    platform/
      build.gradle.kts
      src/main/java/com/scamintervention/platform/
        PlatformApplication.java
        config/
          AppProperties.java     # @ConfigurationProperties: policy, timeout, TTL
          ClockConfig.java       # Clock inject được để test thời gian
        common/
          security/
            SecurityConfig.java
            JwtAuthenticationFilter.java   # "guard": xác thực token
            JwtService.java
            CurrentUser.java               # resolver lấy principal
          web/
            ProblemDetailsAdvice.java      # "exception filter": lỗi -> RFC 7807
            CorrelationIdFilter.java       # X-Request-Id -> MDC, trace
          ratelimit/
            RateLimit.java                 # annotation trên endpoint
            RateLimitInterceptor.java      # "interceptor": gọi RedisRateLimiter
            RedisRateLimiter.java          # Lua INCR + EXPIRE atomic
          money/Money.java                 # value object, long VND, không double
          outbox/
            OutboxEventEntity.java
            OutboxRepository.java
            OutboxWriter.java              # ghi trong transaction nghiệp vụ
            OutboxPublisher.java           # @Profile("api"), poll + publish
          messaging/
            RabbitTopology.java            # exchange, queue, DLX
            EventEnvelope.java
          metrics/PlatformMetrics.java
        features/
          auth/
            AuthController.java
            AuthService.java
            RefreshTokenService.java       # xoay vòng, phát hiện dùng lại
            PhoneNumbers.java              # chuẩn hoá E.164
            dto/RegisterRequest.java
            dto/LoginRequest.java
            dto/RefreshRequest.java
            dto/TokenResponse.java
            dto/MeResponse.java
            dto/UpdateMeRequest.java
            schema/RefreshTokenEntity.java
            schema/RefreshTokenRepository.java
            dto/LoginResponse.java
            schema/UserEntity.java
            schema/UserRepository.java
          payee/
            PayeeController.java           # danh bạ người nhận
            PayeeService.java
            dto/CreatePayeeRequest.java
            dto/PayeeResponse.java
            schema/PayeeEntity.java
            schema/PayeeRepository.java
          session/
            SessionController.java         # POST /v1/sessions, /signals
            SessionSignalService.java      # lưu lô tín hiệu vào Redis, kiểm seq
            SessionScoringService.java     # debounce, gọi ScoreSession chạy nền
            ScoringExecutorConfig.java     # executor có giới hạn, đầy thì bỏ lượt
            RiskSnapshot.java              # level, reasons, scoredAt, seq
            dto/StartSessionResponse.java
            dto/SignalBatchRequest.java
            dto/SignalBatchResponse.java   # trả kèm mức rủi ro hiện tại
          transfer/
            TransferController.java
            TransferService.java
            TransferStateMachine.java
            RiskRulesService.java          # luật cố định trước khi gọi AI
            IdempotencyService.java        # Redis fast path + unique DB
            BaselineService.java           # baseline số tiền, cache Redis
            dto/CreateTransferRequest.java
            dto/BehaviourSignalsDto.java
            dto/DecisionRequest.java       # release / cancel kèm expectedVersion
            dto/TransferResponse.java
            schema/TransferEntity.java
            schema/TransferRepository.java
            schema/LedgerEntryEntity.java  # unique(transfer_id): ghi sổ một lần
            events/TransferEventFactory.java
          intervention/
            InterventionController.java    # POST answers
            InterventionService.java
            InterventionSessionStore.java  # Redis, dựng lại từ PostgreSQL
            ScriptedQuestions.java         # câu hỏi dự phòng khi AI lỗi
            dto/AnswerRequest.java
            dto/InterventionTurnResponse.java
            schema/InterventionEntity.java
            schema/DialogueTurnEntity.java
          ai/
            AiRiskPort.java                # interface: assess(), converse()
            GrpcAiRiskAdapter.java         # adapter gRPC + Resilience4j
            AiResilienceConfig.java
            AiResult.java                  # kết quả hoặc lý do fallback
          review/
            ReviewController.java          # @PreAuthorize("hasRole('REVIEWER')")
            ReviewQueryService.java
            dto/ReviewTransferRow.java
            dto/ReviewTransferDetail.java
            dto/ReviewStats.java
            schema/ReviewTransferView.java # bảng read model
            schema/ReviewViewRepository.java
        worker/                            # chỉ nạp khi profile "worker"
          WorkerConfig.java                # listener factory, concurrency, ShedLock
          projector/ReadModelProjector.java   # @RabbitListener
          projector/ProcessedEventRepository.java
          jobs/HoldExpiryJob.java
          jobs/StaleAssessmentJob.java
          jobs/RetentionCleanupJob.java
          jobs/HoldGaugeJob.java
      src/main/resources/
        application.yml
        application-api.yml
        application-worker.yml
        db/migration/V1__init.sql ...
      src/test/java/com/scamintervention/platform/
        features/**/...Test.java           # unit, cạnh class sở hữu
        it/                                # Testcontainers: DB, Redis, RabbitMQ thật
        arch/ModuleBoundaryTest.java       # ArchUnit
      src/test/k6/transfer-load.js
  proto/
    ai/v1/risk.proto                       # contract Assess / Converse
  stubs/
    ai-stub/                               # stub gRPC tối giản cho dev và demo
  deploy/
    compose.yaml                           # local dev
    compose.prod.yaml                      # EC2, có mem_limit
    Caddyfile
    prometheus/prometheus.yml
    prometheus/alerts.yml
    grafana/provisioning/datasources/prometheus.yml
    grafana/provisioning/dashboards/*.json
    rabbitmq/definitions.json              # exchange/queue/DLX khai báo sẵn
    env.prod.example                       # chỉ tên biến, không giá trị
  docs/
    architecture.md
    spec.md
```

### Map từ cấu trúc NestJS (githot-lens) sang Spring Boot

| NestJS | Spring Boot trong project này |
| --- | --- |
| `*.module.ts` | Package feature + `@Configuration` khi cần bean riêng |
| `*.controller.ts` | `@RestController` |
| `*.service.ts` | `@Service`, giữ transaction (`@Transactional`) |
| `dto/*.dto.ts` | `record` Java + Bean Validation (`@NotNull`, `@Positive`, `@Size`) |
| `schemas/*.schema.ts` | `schema/*Entity.java` (JPA) + `*Repository.java` + migration Flyway |
| Guard | `JwtAuthenticationFilter` + `@PreAuthorize` theo role |
| Pipe (ValidationPipe) | `@Valid` trên tham số controller |
| Exception filter | `@RestControllerAdvice` trả ProblemDetail |
| Interceptor | `HandlerInterceptor` / `OncePerRequestFilter` |
| Processor (BullMQ) | `@RabbitListener` trong package `worker` |

## Trách nhiệm từng lớp

| Phần | Trách nhiệm | Không làm |
| --- | --- | --- |
| `*Controller` | Route, nhận DTO đã `@Valid`, lấy `CurrentUser`, gọi service, map response | Không query DB, không gọi Redis/AI trực tiếp, không chứa luật nghiệp vụ |
| `*Service` | Điều phối nghiệp vụ, transaction, gọi port AI, ghi outbox | Không biết HTTP status, không đọc header |
| `TransferStateMachine` | Bảng chuyển trạng thái hợp lệ, kiểm version | Không gọi I/O |
| `dto/` | Hợp đồng HTTP vào/ra, giới hạn độ dài và khoảng giá trị | Không phải entity, không chứa field nội bộ như `version` của DB trừ khi API cần |
| `schema/*Entity` | Ánh xạ bảng, `@Version` cho optimistic lock | Không trả thẳng ra API |
| `schema/*Repository` | Truy vấn của chính feature | Feature khác không được inject |
| `ai/AiRiskPort` | Interface ổn định cho AI | Không lộ kiểu gRPC ra ngoài package `ai` |
| `common/security` | Xác thực, phân quyền | Không nhận `userId` từ body |
| `worker/*` | Consumer và job định kỳ | Không mở endpoint nghiệp vụ, không tự đổi trạng thái transfer bằng SQL |

Luồng một request: **Caddy → `CorrelationIdFilter` → `JwtAuthenticationFilter` → `@PreAuthorize` → `RateLimitInterceptor` → `@Valid` DTO → Controller → Service → Repository / Redis / AI adapter → `ProblemDetailsAdvice` nếu lỗi**.

Test ArchUnit `ModuleBoundaryTest` cưỡng chế:
- `features.X..schema` chỉ được truy cập từ `features.X`.
- `worker..` không import `..Controller`.
- Chỉ `features.transfer` được ghi `TransferRepository`.
- `features.ai` không bị import kiểu gRPC ra ngoài.

## Hợp đồng giao tiếp

### REST (client → platform-api)

Tất cả route có tiền tố `/v1`, JSON, lỗi theo `application/problem+json` có trường `code` ổn định.

| Route | Quyền | Hợp đồng tối thiểu |
| --- | --- | --- |
| `POST /v1/auth/register` | public | `phone`, `password`, `displayName` → `accessToken` (15 phút), `refreshToken` (30 ngày). Role luôn `USER`, số dư giả lập cấp sẵn |
| `POST /v1/auth/login` | public | `phone`, `password` → token như trên. Sai số hay sai mật khẩu đều trả cùng một lỗi 401 |
| `POST /v1/auth/refresh` | public | `refreshToken` → cặp token mới (xoay vòng) |
| `POST /v1/auth/logout` | USER/REVIEWER | Thu hồi refresh token hiện tại |
| `GET /v1/me` | USER/REVIEWER | Tên, số điện thoại che một phần, role, số dư giả lập |
| `PATCH /v1/me` | USER/REVIEWER | Chỉ sửa tên hiển thị |
| `GET /v1/payees` | USER | Danh bạ người nhận của chính mình |
| `POST /v1/payees` | USER | `bankCode`, `accountNumber`, `name` |
| `DELETE /v1/payees/{id}` | USER | Xoá khỏi danh bạ (lịch sử chuyển vẫn giữ) |
| `POST /v1/sessions` | USER | Mở phiên khi vào màn chuyển tiền → `sessionId`, `expiresAt` (15 phút) |
| `POST /v1/sessions/{id}/signals` | USER (chủ phiên) | Lô tín hiệu có `seq` tăng dần, tối đa 50 sự kiện/lô. Trả **202** ngay kèm `risk` hiện tại (`level`, `interrupt`, câu hỏi đầu nếu cần can thiệp sớm). Không chờ AI |
| `POST /v1/transfers` | USER | Header `Idempotency-Key` (UUID, bắt buộc). Body: `sessionId`, `payeeAccount`, `payeeName`, `amountMinor`, `note`, `signals` (tín hiệu lúc bấm). Trả 201 kèm `status` (`RELEASED` hoặc `HELD`) và câu hỏi đầu nếu bị giữ. Gửi lại cùng key và body trả 200 với kết quả cũ |
| `GET /v1/transfers/{id}` | USER (chủ sở hữu) | Trạng thái, `version`, intervention hiện tại |
| `GET /v1/transfers` | USER | Danh sách của chính mình, phân trang cursor |
| `POST /v1/transfers/{id}/answers` | USER | `turnSeq`, `answer` (≤ 500 ký tự) → câu hỏi tiếp hoặc `closed` kèm khuyến nghị |
| `POST /v1/transfers/{id}/release` | USER | `expectedVersion`. Chỉ hợp lệ khi luật cho phép (xem spec) |
| `POST /v1/transfers/{id}/cancel` | USER | `expectedVersion`. Luôn cho huỷ khi đang `HELD` |
| `GET /v1/review/transfers` | REVIEWER | Lọc `status`, `risk`, khoảng thời gian; đọc read model |
| `GET /v1/review/transfers/{id}` | REVIEWER | Read model + transcript đọc từ bảng gốc |
| `GET /v1/review/stats` | REVIEWER | Đếm theo trạng thái, kèm `asOf` (độ trễ projection) |

Mã lỗi: 400 sai DTO; 401 thiếu/hết hạn token; 403 sai role; 404 không tồn tại **hoặc không thuộc người gọi**; 409 sai version, sai trạng thái hoặc key idempotency dùng lại với body khác; 422 vi phạm nghiệp vụ (số dư không đủ); 429 vượt rate limit, kèm `Retry-After`; 503 PostgreSQL không sẵn sàng.

Sự kiện trong lô tín hiệu phiên thuộc danh sách cho phép: `screen_view`, `field_paste`, `amount_edit`, `payee_change`, `app_background`, `app_foreground`, `call_active` (chỉ khi người dùng cấp quyền), `confirm_tap`, `idle`. Mỗi sự kiện có `type`, `atMs` và vài trường số nhỏ. **Không gửi nội dung gõ phím, tin nhắn hay danh bạ.** `signals` lúc bấm chuyển gồm: `msFromOpenToConfirm`, `accountPasted`, `backgroundCount`, `confirmAttempts`, có chặn khoảng giá trị. `isNewPayee` và `amountVsBaseline` **do server tự tính**, không nhận từ client.

### gRPC (platform-api → ai-service)

Contract nằm ở `proto/ai/v1/risk.proto`, do đội AI sở hữu nội dung mô hình. Platform chỉ phụ thuộc vào message:

- `ScoreSession(ScoreSessionRequest{session_id, user_context{is_new_payee?, amount_vs_baseline?}, events[], last_seq}) → ScoreSessionResponse{risk_level, pressure_signals[], interrupt: bool, first_question?}`. Nên là mô hình nhẹ, trả lời dưới 300 ms.
- `Assess(AssessRequest{transfer_id, amount_minor, is_new_payee, amount_vs_baseline, signals, note}) → AssessResponse{risk_level: LOW|MEDIUM|HIGH, interrupt: bool, first_question, reason_codes[]}`
- `Converse(ConverseRequest{transfer_id, turn_seq, history[], answer}) → ConverseResponse{next_question | close{recommendation: RELEASE_OK|CANCEL_SUGGESTED|UNSURE}, reason_codes[]}`

Deadline: `ScoreSession` 300 ms (chạy nền), `Assess` 800 ms (chỉ dùng khi thiếu điểm phiên), `Converse` 4.000 ms (cấu hình được). Kênh plaintext trong mạng Docker nội bộ, không lộ ra ngoài. Đổi contract phải tăng version package (`ai.v2`), không sửa nghĩa field cũ.

### Event (platform-api → RabbitMQ → platform-worker)

| Thành phần | Giá trị |
| --- | --- |
| Exchange | `transfer.events` (topic, durable) |
| Routing key | `transfer.held`, `transfer.released`, `transfer.cancelled`, `intervention.closed` |
| Queue | `worker.read-model` (classic, durable), bind `transfer.*` và `intervention.*` |
| Dead letter | DLX `transfer.events.dlx` → queue `worker.read-model.dlq` |
| Message | persistent, `message_id` = id outbox, header `type`, `schemaVersion`, `correlationId` |

Envelope JSON: `eventId`, `type`, `schemaVersion`, `transferId`, `transferVersion`, `occurredAt`, `payload`. Payload không chứa số tài khoản đầy đủ hay nội dung hội thoại, chỉ chứa dữ liệu read model cần.

## Luồng 0 — Theo dõi hành vi trong phiên (chạy nền)

AI chạy liên tục trong lúc người dùng thao tác, nhưng **không bao giờ nằm trên đường request của người dùng**.

1. Vào màn chuyển tiền, app gọi `POST /v1/sessions` lấy `sessionId`.
2. App gom sự kiện hành vi, gửi lô mỗi khoảng 2 giây hoặc ngay khi có sự kiện mạnh (`field_paste`, `app_background`, `call_active`).
3. `SessionSignalService` kiểm chủ phiên, `seq` và giới hạn, append vào Redis `sess:{id}:events` (giữ 200 sự kiện cuối), rồi trả 202 kèm `risk:{id}` hiện tại. Thời gian xử lý mục tiêu dưới 30 ms.
4. `SessionScoringService` debounce: chỉ chấm lại khi có sự kiện mới đáng kể, tối đa 1 lần mỗi 3 giây và 20 lần mỗi phiên (khoá `score-lock:{id}`). Việc chấm được đẩy vào executor có giới hạn (32 việc đồng thời, hàng chờ 100). Đầy thì bỏ lượt này, lượt sau chấm bù.
5. Executor gọi `ScoreSession` với deadline 300 ms, ghi `RiskSnapshot` vào `risk:{id}` (level, lý do, `scoredAt`, `seq` đã chấm). Lỗi thì giữ snapshot cũ và ghi metric, không ném lỗi cho app.
6. Nếu snapshot báo `interrupt=true`, lô tín hiệu tiếp theo trả kèm cờ can thiệp và câu hỏi đầu. App hiện bước xác minh ngay, trước cả khi người dùng bấm "Chuyển".

Nếu `platform-api` restart, chỉ mất các lượt chấm đang chạy dở. Snapshot vẫn nằm ở Redis, lượt tín hiệu sau sẽ chấm lại.

## Luồng 1 — Bấm "Chuyển" và quyết định giữ/thả (đồng bộ, nhanh)

Lúc này điểm phiên thường đã có sẵn, nên request chỉ còn đọc Redis, chạy luật và ghi DB. RabbitMQ không nằm trên đường này.

1. App gửi `POST /v1/transfers` kèm `Idempotency-Key` và `sessionId`.
2. Gọi Redis **một lần bằng pipeline**: `SET NX idem:{userId}:{key}`, tăng bộ đếm rate limit, đọc `baseline:{userId}` và `risk:{sessionId}`. Key idempotency đã có thì trả kết quả cũ. Redis lỗi thì bỏ qua bước này (xem mục Redis).
3. `RiskRulesService` chạy luật cố định với tín hiệu lúc bấm (người nhận mới, dán số tài khoản, xác nhận quá nhanh, xuống nền, vượt baseline, bấm lặp).
4. Phân làn:

| Làn | Điều kiện | Xử lý | Mục tiêu p95 phía server |
| --- | --- | --- | --- |
| **Xanh** | Luật không bắt gì, người nhận quen, số tiền trong baseline, và điểm phiên (nếu có, còn mới) là `LOW` | Thả ngay, không gọi AI | < 150 ms |
| **Đỏ** | Luật bắt dấu hiệu rõ, hoặc điểm phiên `HIGH`/`interrupt` | Giữ ngay, câu hỏi đầu lấy từ snapshot hoặc câu dự phòng | < 300 ms |
| **Xám** | Còn lại | Điểm phiên còn mới (≤ 5 giây) thì dùng luôn. Thiếu hoặc cũ thì gọi `Assess` deadline 800 ms; lỗi hoặc quá hạn thì giữ | < 150 ms khi có điểm, < 1 s khi phải gọi AI |

5. **Một transaction duy nhất:** insert `transfer` (unique `(user_id, idempotency_key)`, `request_hash`), áp quyết định qua `TransferStateMachine` (`RELEASED` thì ghi `ledger_entry` và trừ số dư; `HELD` thì tạo `intervention`, lượt hỏi đầu, `expires_at`), ghi `outbox_event`. Vi phạm unique thì đọc bản ghi cũ: cùng hash trả kết quả cũ, khác hash trả 409.
6. Lưu session hội thoại vào Redis nếu bị giữ, trả response. Publish RabbitMQ chạy nền sau đó.

Chỉ làn xám khi phải gọi `Assess` mới cần ghi trước trạng thái `ASSESSING` rồi cập nhật sau. Nếu process chết giữa chừng, transfer kẹt ở `ASSESSING` và `StaleAssessmentJob` của worker chuyển nó sang `HELD` (fail closed) sau 30 giây.

**Giữ request nhanh:** kênh gRPC, pool DB và keep-alive Caddy luôn mở sẵn. Khi khởi động, API tự chạy vài request warm-up trước khi báo readiness để JIT không làm chậm request đầu. Đường quyết định dùng truy vấn có index, không lazy-load. Metric `transfer_decision_seconds{lane}` đo theo từng làn.

## Luồng 2 — Hội thoại xác minh và đóng hold

1. App gửi `POST /v1/transfers/{id}/answers` với `turnSeq`.
2. Lấy khoá `lock:converse:{transferId}` (`SET NX PX 10000`) để mỗi lần chỉ xử lý một câu trả lời. Redis lỗi thì dùng `SELECT … FOR UPDATE` trên dòng intervention.
3. `turnSeq` khác lượt mong đợi: trùng lượt vừa xử lý thì trả lại kết quả cũ, lệch khác thì trả 409.
4. Ghi lượt trả lời vào `dialogue_turn`, gọi `Converse`. Lỗi thì lấy câu tiếp trong `ScriptedQuestions` và đánh dấu mode `SCRIPTED`.
5. Khi AI trả `close` hoặc đạt giới hạn lượt, intervention đóng, ghi outbox `intervention.closed`.
6. Người dùng bấm thả hoặc huỷ. `TransferService` kiểm luật thả, version, trạng thái và `expires_at` (lệnh đã quá hạn không được thả dù worker chưa kịp expire), rồi chuyển `HELD → RELEASED` (ghi sổ một lần) hoặc `HELD → CANCELLED`, ghi outbox.

AI chỉ đưa khuyến nghị. Quyết định thả hay giữ do luật trong platform đưa ra, kể cả khi AI trả `RELEASE_OK`.

## Luồng 3 — Outbox, RabbitMQ và worker

```mermaid
sequenceDiagram
  participant API as platform-api
  participant PG as PostgreSQL
  participant MQ as RabbitMQ
  participant W as platform-worker
  API->>PG: transfer + outbox_event (một transaction)
  loop mỗi 500 ms
    API->>PG: SELECT outbox PENDING ... FOR UPDATE SKIP LOCKED LIMIT 50
    API->>MQ: publish persistent, chờ confirm
    MQ-->>API: ack
    API->>PG: đánh dấu SENT
  end
  MQ->>W: deliver (prefetch 5)
  W->>PG: kiểm processed_event, upsert read model nếu version mới hơn, insert processed_event
  W-->>MQ: ack sau commit
```

- **Publisher** chạy trong `platform-api` (profile `api`). Lỗi publish hoặc không có confirm trong 5 giây thì tăng `attempts` và lùi `next_attempt_at` theo backoff (cap 60 giây), không bao giờ bỏ event.
- **Consumer** dùng manual ack, chỉ ack sau khi transaction DB commit. Lỗi tạm thời được retry tối đa 3 lần trong consumer (1 s, 2 s, 4 s), sau đó reject không requeue để vào DLQ.
- **Idempotent và đúng thứ tự:** `processed_event(event_id, consumer)` chặn xử lý lặp. Read model chỉ cập nhật khi `transferVersion` của event lớn hơn version đang lưu, nên hai consumer xử lý lệch thứ tự vẫn ra kết quả đúng.
- **DLQ** không tự tiêu thụ lại để tránh vòng lặp. Có alert khi DLQ khác 0, replay thủ công qua RabbitMQ management (chỉ truy cập qua SSH tunnel).

## Luồng 4 — Job định kỳ của worker

| Job | Chu kỳ | Việc làm | Khoá |
| --- | --- | --- | --- |
| `HoldExpiryJob` | 30 s | `HELD` quá `expires_at` (mặc định 15 phút) → gọi `TransferService.expire()` → `EXPIRED`, ghi outbox `transfer.cancelled` với `reason=EXPIRED`. Tối đa 100 dòng/lượt, một dòng lỗi version không chặn dòng khác | ShedLock `hold-expiry` |
| `StaleAssessmentJob` | 15 s | `ASSESSING` quá 30 s → `HELD` mode `SCRIPTED` | ShedLock `stale-assessment` |
| `RetentionCleanupJob` | 1 giờ | Xoá outbox `SENT` và `processed_event` quá 7 ngày, theo lô 1.000 | ShedLock `retention-cleanup` |
| `HoldGaugeJob` | 15 s | Cập nhật gauge số hold đang mở | Không cần khoá (chỉ đọc) |

Mỗi job ghi `worker_job_last_success_timestamp_seconds{job}` để Prometheus phát hiện job ngừng chạy.

## Dữ liệu và nguồn chuẩn

| Bảng / key | Nơi lưu | Ghi chú |
| --- | --- | --- |
| `app_user` | PostgreSQL | `phone_e164` unique, `password_hash` (BCrypt), `display_name`, `role`, `balance_minor`, `failed_login_count`, `locked_until` |
| `refresh_token` | PostgreSQL | `token_hash` unique (SHA-256), `family_id`, `expires_at`, `revoked_at`, `replaced_by` |
| `payee` | PostgreSQL | danh bạ: unique(owner_id, bank_code, account_number). "Người nhận quen" tính từ lệnh `RELEASED` trong bảng `transfer`, không từ danh bạ |
| `transfer` | PostgreSQL | **nguồn chuẩn trạng thái**. `amount_minor bigint check > 0`, `status`, `risk_level`, `hold_reason`, `signals jsonb`, `expires_at`, `version`, unique(user_id, idempotency_key), index (status, expires_at), (user_id, created_at) |
| `ledger_entry` | PostgreSQL | unique(transfer_id): mỗi lệnh ghi sổ đúng một lần |
| `intervention`, `dialogue_turn` | PostgreSQL | unique(intervention_id, seq), giữ để audit |
| `outbox_event` | PostgreSQL | `status`, `attempts`, `next_attempt_at`, index (status, next_attempt_at) |
| `review_transfer_view` | PostgreSQL | read model, có `transfer_version` và `last_event_at` |
| `processed_event` | PostgreSQL | PK(event_id, consumer) |
| `shedlock` | PostgreSQL | khoá job định kỳ |
| `idem:{userId}:{key}` | Redis | TTL 24 giờ, chỉ là đường kiểm tra nhanh |
| `sess:{sessionId}` | Redis | hash chủ phiên, `lastSeq`, `expiresAt`, TTL 15 phút |
| `sess:{sessionId}:events` | Redis | list 200 sự kiện cuối, TTL 15 phút |
| `risk:{sessionId}` | Redis | `RiskSnapshot` mới nhất, TTL 15 phút. Mất thì làn xám gọi `Assess` |
| `score-lock:{sessionId}` | Redis | `SET NX PX 3000`, debounce chấm điểm |
| `iv:{transferId}` | Redis | hash session hội thoại, TTL 20 phút, dựng lại được từ PostgreSQL |
| `lock:converse:{transferId}` | Redis | `SET NX PX 10000` |
| `rl:{scope}:{userId}:{window}` | Redis | bộ đếm rate limit cửa sổ cố định |
| `baseline:{userId}` | Redis | TTL 1 giờ, thiếu thì tính lại từ 30 lệnh gần nhất |

**Redis không phải nguồn chuẩn.** Mất toàn bộ Redis thì hệ thống chậm hơn và giữ lệnh nhiều hơn, nhưng không mất lệnh, không tạo trùng và không thả tiền sai. Redis chạy không persistence, `maxmemory 64mb`, `maxmemory-policy volatile-ttl`, mọi key đều có TTL. Client Redis đặt timeout 200 ms, quá thì coi như Redis lỗi và đi nhánh dự phòng.

**Ngân sách kết nối PostgreSQL** (`max_connections = 40`): API Hikari 8 + worker Hikari 4 + postgres_exporter 2 + dự phòng admin 3 = 17. Thêm bản sao phải cộng lại tổng này trước.

## Bảo vệ đường quyết định

| Cơ chế | Cấu hình đề xuất |
| --- | --- |
| Deadline | `ScoreSession` 300 ms (nền), `Assess` 800 ms, `Converse` 4 s |
| Chấm nền có giới hạn | Executor 32 việc, hàng chờ 100, đầy thì bỏ lượt; tối đa 1 lần/3 s và 20 lần/phiên |
| Circuit breaker | Cửa sổ 20 lần gọi, mở khi lỗi ≥ 50% hoặc chậm ≥ 80%, mở 30 s, half-open 3 lần |
| Bulkhead | Tối đa 20 lời gọi AI đồng thời, không chờ; đầy thì fallback |
| Rate limit | Tạo lệnh 10/phút/user, trả lời 30/phút/user, lô tín hiệu 60/phút/phiên, mở phiên 20/phút/user, đăng ký 5/phút/IP, đăng nhập 5/phút/số điện thoại và 20/phút/IP, refresh 30/phút/user |
| Idempotency | Redis + unique DB, so sánh `request_hash` |
| Optimistic lock | `@Version` trên `transfer` và `intervention` |
| Fail closed | Mọi lỗi phía AI hoặc Redis rate limit đều dẫn tới `HELD`, không bao giờ `RELEASED` |

## Giám sát

| Nguồn metric | Endpoint (chỉ trong mạng nội bộ) |
| --- | --- |
| platform-api | `:8081/actuator/prometheus` (management port, Caddy không proxy) |
| platform-worker | `:8081/actuator/prometheus` |
| RabbitMQ | plugin `rabbitmq_prometheus` `:15692` |
| Redis | `redis_exporter` |
| PostgreSQL | `postgres_exporter` |

Metric riêng của platform: `transfer_decision_seconds{lane}`, `transfer_decisions_total{lane,outcome}`, `session_signal_batches_total{result}`, `session_scoring_total{result}`, `session_scoring_dropped_total`, `session_score_age_seconds` (tuổi điểm lúc bấm chuyển), `transfer_holds_open`, `transfer_holds_expired_total`, `ai_call_duration_seconds{op}`, `ai_call_total{op,result}`, `ai_fallback_total{reason}`, `outbox_pending_events`, `outbox_oldest_pending_age_seconds`, `outbox_publish_total{result}`, `worker_events_total{type,result}`, `worker_event_duration_seconds`, `read_model_lag_seconds`, `redis_degraded_total{feature}`, `idempotency_replays_total`, `worker_job_last_success_timestamp_seconds{job}`. Label không bao giờ chứa userId, transferId hay số tài khoản.

Prometheus giữ dữ liệu 3 ngày và tối đa 1 GB, alert rule nằm trong `deploy/prometheus/alerts.yml` (danh sách đầy đủ trong spec). Grafana provision sẵn datasource và 4 dashboard từ JSON trong repo: **Platform**, **AI dependency**, **Async pipeline**, **Infra**. Alertmanager không chạy trong bản demo $20, alert xem trên trang `/alerts` của Prometheus.

## Bảo mật

- HTTPS qua Caddy (chứng chỉ tự động, cần domain hoặc hostname trỏ về Elastic IP).
- Caddy chỉ mở `/v1/*` (sang API) và web static. Actuator, Prometheus, Grafana, RabbitMQ management, PostgreSQL và Redis không mở ra internet. Truy cập vận hành qua SSH tunnel.
- Đăng nhập bằng số điện thoại + mật khẩu, không dùng nhà cung cấp đăng nhập bên ngoài. Access token JWT 15 phút; refresh token 30 ngày, lưu dạng băm, xoay vòng mỗi lần dùng và thu hồi cả chuỗi khi bị dùng lại. Sai mật khẩu 5 lần liên tiếp khoá 15 phút.
- JWT ký bằng secret lấy từ biến môi trường. Secret, mật khẩu DB và RabbitMQ không nằm trong git. `env.prod.example` chỉ có tên biến.
- Server không tin quyết định rủi ro từ client, tự tính người nhận mới và baseline.
- Log không chứa token, mật khẩu, số tài khoản đầy đủ hay nội dung câu trả lời. Log có `correlationId`, `transferId`, mã lỗi an toàn.
- 404 cho tài nguyên không thuộc người gọi, để không lộ sự tồn tại.

## Triển khai và chi phí ($20 AWS)

**Môi trường:** một EC2 t4g.small (2 vCPU, 2 GB, arm64) ở ap-southeast-1, Docker Compose, CPU credit mode **Standard**, Elastic IP, gp3 20 GB, swap 2 GB, AWS Budgets cảnh báo ở $10 và $15.

| Container | `mem_limit` |
| --- | --- |
| platform-api (`-Xmx256m -XX:+UseSerialGC`) | 384 MB |
| platform-worker (`-Xmx192m -XX:+UseSerialGC`) | 288 MB |
| postgres (`shared_buffers=128MB`) | 256 MB |
| rabbitmq (`vm_memory_high_watermark.absolute=180MB`) | 256 MB |
| redis | 96 MB |
| caddy | 48 MB |
| ai-service (stub hoặc bản thật của đội AI) | 160 MB, xác nhận lại với đội AI |
| prometheus (retention 3 ngày) | 160 MB |
| redis_exporter + postgres_exporter | 64 MB |
| **Tổng** | khoảng 1,7 GB + OS |

Grafana: trên t4g.small chạy ở máy dev, nối Prometheus qua SSH tunnel. Nếu cần nâng lên t4g.medium (4 GB) thì bật Grafana trên server sau Caddy ở `/grafana` có đăng nhập.

**Lịch:** dev bằng `deploy/compose.yaml` ở máy local; khoảng 28/11 dựng EC2; giữ chạy liên tục đến hết 11/12. Build JAR ở máy dev (JAR không phụ thuộc kiến trúc CPU), copy lên server, không build Gradle trên t4g.small. Không dùng ALB, RDS, Amazon MQ, ElastiCache hay read replica trong bản này.

## Các bước scale

| Bước | Khi nào | Thay đổi |
| --- | --- | --- |
| 0. Demo | Bây giờ, máy $20 | 1 api, 1 worker (1–2 consumer), 1 ai-service, PostgreSQL, Redis, RabbitMQ trên một máy |
| 1. Khoảng 1.000 users | Tải đo bằng k6 cho thấy API là nút thắt | 2 bản sao `platform-api` sau Caddy/ALB; không cần sticky session vì session ở Redis/PostgreSQL |
| 2. AI chậm | `ai_call_duration_seconds` p95 hoặc tỉ lệ timeout tăng | Thêm bản sao ai-service, chỉnh bulkhead; contract giữ nguyên |
| 3. Hàng đợi chậm | `outbox_oldest_pending_age_seconds` hoặc `read_model_lag_seconds` tăng | Tăng consumer hoặc thêm process worker; ShedLock và idempotency đã sẵn |
| 4. DB đọc nặng | Truy vấn review làm chậm ghi | PostgreSQL read replica cho review, ghi vẫn ở primary |
| 5. Một feature cần nhịp release riêng | Có số đo hoặc lý do vận hành cụ thể | Tách feature đó thành service; ranh giới package và ArchUnit đã chuẩn bị sẵn |

## Design pattern

| Pattern | Ở đâu | Mục đích |
| --- | --- | --- |
| Modular monolith | Package theo feature + ArchUnit | Ranh giới rõ mà vẫn một lần deploy |
| Transactional Outbox | `OutboxWriter` + `OutboxPublisher` | Không mất event giữa commit và publish |
| Idempotent Consumer | `processed_event` + kiểm `transferVersion` | Chịu được giao lặp và lệch thứ tự |
| CQRS (read model) | `review_transfer_view` | Dashboard không đọc bảng nóng |
| State Machine | `TransferStateMachine` | Chỉ cho chuyển trạng thái hợp lệ |
| Adapter / Port | `AiRiskPort` + `GrpcAiRiskAdapter` | Đổi cách gọi AI không ảnh hưởng nghiệp vụ |
| Circuit Breaker, Bulkhead, Timeout | Resilience4j quanh AI | Lỗi AI không kéo sập platform |
| Retry with backoff | Outbox publisher, consumer | Retry hữu hạn |
| Distributed lock | ShedLock, Redis `lock:converse` | Một job/lượt chạy một nơi |

Không dùng Saga vì AI chỉ đánh giá và hỏi, không thực hiện giao dịch tài chính. Saga chỉ cần khi platform điều phối nhiều hệ thống thanh toán độc lập có bước bù trừ.

## Ranh giới với đội AI

Đội AI tự quyết cách xây ai-service (ngôn ngữ, mô hình, prompt, giao thức). Contract trong tài liệu này là **bản nháp phía platform** để viết stub; đội AI chốt contract thật và platform viết adapter theo đó. Chi tiết yêu cầu, phần được tự quyết và danh sách câu hỏi cần trả lời: [ai-service-handoff.md](ai-service-handoff.md). Spec của repo này không đặc tả chất lượng mô hình.
