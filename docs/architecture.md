# Kiến trúc kỹ thuật — Secure Shark (AI Assistant for Scam Intervention)

Cập nhật: **03/12/2026**, đã có code và chạy trên production tới **P29**. Yêu cầu nghiệm thu nằm trong [spec.md](spec.md).

- **P1–P16:** hạ tầng, platform hai process, tài khoản, ví, danh bạ, thông báo đẩy, feature flag, outbox, chuyển tiền, phiên hành vi, PIN, hội thoại xác minh, worker, web review.
- **P17–P23:** app chuyển tiền, chat 1-1, trợ lý AI, deploy EC2, CI/CD, load test, phát hành APK.
- **P28a–P29:** cảnh báo 3 mức, chia sẻ màn hình, điểm rủi ro tổng hợp, trợ lý hỏi trước PIN (DeepSeek), service `chat-ai` của đội AI.

Tên hiển thị của sản phẩm là **Secure Shark**. Các định danh đã đăng ký giữ nguyên, vì đổi sẽ làm hỏng Firebase, Google Sign-In và mã QR đã phát:

- package / bundle `com.frauddetection.app`;
- scheme QR `frauddetection://pay?account=`;
- package Java `com.scamintervention.platform`.

## Kiến trúc tổng quan

Secure Shark là **ví điện tử nội bộ**: người dùng chuyển tiền cho người dùng khác trong app (số tài khoản 10 số, username hoặc mã QR), không nối ngân hàng thật. Hệ thống **theo dõi hành vi người dùng suốt phiên chuyển tiền** để phát hiện dấu hiệu bị hối thúc, **tạm giữ** lệnh khi cần và cho trợ lý AI hỏi xác minh trước khi tiền đi. AI chấm điểm chạy nền trong lúc người dùng thao tác, nên lúc bấm "Chuyển" platform chỉ đọc kết quả có sẵn và trả lời gần như tức thì.

**Flow một dòng (đích):**
1. App gửi hành vi liên tục → Caddy → platform-api lưu vào Redis và cho AI chấm nền.
2. Bấm chuyển: đọc điểm có sẵn cộng luật để thả ngay, hoặc giữ và hỏi xác minh.
3. Lưu PostgreSQL kèm outbox → RabbitMQ → worker cập nhật read model, tự hết hạn lệnh bị giữ và gửi thông báo đẩy.
4. Web console cho người kiểm duyệt xem lệnh bị giữ, hội thoại và kết quả; cho quản trị viên bật / tắt tính năng.

**Ba service, bốn process:**

| Service | Process | Vai trò |
| --- | --- | --- |
| **Platform** (Java, Spring Boot, một codebase) | `platform-api` | REST cho app và web: tài khoản, ví, chuyển tiền, điểm rủi ro, chat, trợ lý, outbox. **Quyết định giữ / thả lệnh** |
| | `platform-worker` | Cùng JAR, profile `worker`: đọc RabbitMQ, thông báo FCM, hết hạn lệnh giữ, dọn dữ liệu |
| **risk-service** (Node, `apps/risk-service`, container `ai`) | `ai` | gRPC `ScoreSession`, `Assess`, `Converse`, `AssistantChat`, trợ lý trước PIN. Gọi **DeepSeek API** để viết câu nối, đọc câu trả lời tự do và trả lời trợ lý |
| **chat-ai** (Python, `apps/ai-service`, đội AI) | `chat-ai` | gRPC `AnalyzeConversation`: phát hiện lừa đảo trong chat 2 người (luật, TF-IDF, ViSoBERT ONNX) |

Hạ tầng:
- PostgreSQL 16 (nguồn chuẩn);
- Redis 7.4 (trạng thái tạm);
- RabbitMQ 4.2 (event và thông báo);
- Caddy (cổng vào và HTTPS, P20);
- Prometheus + Grafana (giám sát).

Dịch vụ ngoài platform gọi qua HTTPS:
- **Brevo:** mail OTP;
- **Firebase Cloud Messaging:** thông báo đẩy;
- **Google:** khoá công khai để kiểm ID token;
- **DeepSeek API:** chỉ `risk-service` gọi, cho trợ lý và câu nối.

![Kiến trúc tổng quan: app và web qua Caddy, platform-api và platform-worker, risk-service gọi DeepSeek API, chat-ai, PostgreSQL/Redis/RabbitMQ, dịch vụ ngoài, giám sát](images/kien-truc-tong-quan.png)

![Luồng chuyển tiền: tín hiệu, điểm rủi ro, trợ lý hỏi 3 câu với DeepSeek, kết luận đỏ/vàng/xanh, rủi ro từ chat](images/luong-chuyen-tien.png)

![Triển khai và CI/CD: PR chạy CI, merge vào main chạy CD, runner tự host trên EC2, các container và APK](images/trien-khai-ci-cd.png)

Sơ đồ có bản SVG sửa được cùng tên trong `images/`.

Các vùng trong sơ đồ:

- **Clients:**
  - app mobile Secure Shark (Expo, Android và iOS);
  - web console cho REVIEWER / ADMIN;
  - cả hai chỉ gọi qua HTTPS.
- **Proxy:** Caddy là cổng vào duy nhất (443). Nó lo HTTPS, chuyển `/v1/*` vào `platform-api` và phục vụ web console tĩnh.
- **Platform service:** một codebase, hai process. `platform-api` xử lý request; `platform-worker` chạy nền.
- **AI service:** `risk-service` (Node, gọi DeepSeek API) và `chat-ai` (Python, đội AI), platform gọi qua gRPC.
- **Data:**
  - PostgreSQL và Redis, mỗi thứ một instance, **không có replica**;
  - read replica và bản sao API thứ hai chỉ thêm ở các bước scale khi số đo yêu cầu;
  - backup `pg_dump` hằng ngày không phải replica.
- **Messaging:** RabbitMQ chuyển event từ api sang worker sau khi dữ liệu đã lưu.
- **Monitoring:** Prometheus scrape mọi thành phần, Grafana đọc từ Prometheus. Không mở ra ngoài, chỉ truy cập qua SSH tunnel.

API và worker là **hai process role của cùng một codebase**, không phải hai microservice. AI là service duy nhất tách riêng vì nó là phần đắt nhất của request và do người khác sở hữu.

## Lựa chọn kiến trúc: một codebase chia feature, hai process

**Chốt 23/11/2026:** Platform là một ứng dụng Spring Boot chia package theo feature và chạy thành hai process bằng Spring profile `api` và `worker`. Không tách Transfer, Review hay Worker thành service riêng.

Feature hiện có: `auth` (tài khoản, hồ sơ, ví), `payee`, `notification`, `featureflag`, `ai`. `session` (P13) và `transfer` (P12). Sẽ thêm `intervention`, `review`.

Lý do:

- **Thời gian và người làm.** Một codebase thì chỉ có một build, một bộ test và một lần deploy.
- **Ngân sách $20.** Hai JVM nhỏ (khoảng 384 MB và 288 MB) vừa máy t4g.small 2 GB cùng PostgreSQL, Redis và RabbitMQ. Bốn JVM thì phải lên máy trả tiền.
- **Không mất câu chuyện scale.**
  - Phần nặng nhất là AI, đã là service riêng.
  - Platform không giữ session trong RAM (session nằm ở Redis và PostgreSQL), nên chạy thêm bản sao API sau Caddy là được.
  - Worker scale bằng cách chạy thêm process cùng JAR.
- **Ranh giới vẫn được cưỡng chế.** Feature không gọi repository của feature khác, chỉ gọi service public (ví dụ `AccountDirectory`, `FeatureFlags`). Test ArchUnit `ModuleBoundaryTest` chặn import sai ranh giới khi build.

**Quyền sở hữu dữ liệu theo feature, không theo process.** Chỉ code trong package `transfer` được đổi trạng thái transfer, và mọi thay đổi đều đi qua `TransferStateMachine` có optimistic lock. Khi worker hết hạn hold, nó gọi bean `TransferService.expire(...)` chạy trong process worker. Nó không viết SQL update bảng transfer.

Không dựng thêm API gateway, service registry, user service hay notification service. Không dùng Redis làm hàng đợi thứ hai: Redis giữ trạng thái tạm, RabbitMQ giữ event.

## Stack

| Phần | Lựa chọn | Ghi chú |
| --- | --- | --- |
| Ngôn ngữ / runtime | Java 21 LTS, Spring Boot 4.1.3 | Image `eclipse-temurin:21-jre`, có arm64 cho Graviton |
| Build | Gradle (Kotlin DSL), một module `apps/platform` | Một `bootJar`, chạy hai profile |
| Web / validation | Spring Web MVC, Bean Validation, ProblemDetail (RFC 9457) có trường `code` | Virtual threads bật |
| Bảo mật | Spring Security, JWT HS256 (Nimbus), BCrypt | Role `USER`, `REVIEWER`, `ADMIN` |
| Đăng nhập ngoài | Google Sign-In: kiểm ID token bằng JWKS của Google, nonce một lần | Client id không phải bí mật |
| Mail | Brevo HTTPS API (`MAIL_PROVIDER=brevo`) hoặc ghi log (`log`, dev) | Chỉ dùng cho mã OTP quên mật khẩu |
| Dữ liệu | Spring Data JPA (Hibernate), Flyway V1–V7, PostgreSQL 16 + PostGIS | Tiền lưu `bigint` theo đồng |
| Cache / trạng thái tạm | Spring Data Redis (Lettuce), Redis 7.4 | Rate limit, khoá đăng nhập, chống gửi push trùng |
| Messaging | Spring AMQP, RabbitMQ 4.2 | Topology khai báo trong code, manual ack, DLX |
| Thông báo đẩy | Firebase Admin SDK (FCM HTTP v1), gửi từ worker | `PUSH_PROVIDER=log` khi chạy local |
| Gọi AI | gRPC + Protocol Buffers (proto3), grpc-java, Resilience4j (TimeLimiter, CircuitBreaker, Bulkhead) | Contract ở `proto/ai/v1/risk.proto`; code Java sinh khi build bằng `protobuf-gradle-plugin` |
| risk-service | Node.js 22, `@grpc/grpc-js`, DeepSeek API (`DEEPSEEK_MODEL`, tắt thinking) | Không key vẫn chạy bằng câu soạn sẵn |
| chat-ai (đội AI) | Python 3.12, grpcio, scikit-learn, ONNX Runtime, ViSoBERT INT8 (Git LFS) | Chỉ `AnalyzeConversation` |
| Job định kỳ (P15) | `@Scheduled` + ShedLock (JDBC) | Chạy một nơi dù có nhiều worker |
| Quan sát | Micrometer, Actuator, Prometheus, Grafana | Metric không gắn userId |
| Test | JUnit 5, Testcontainers (PostgreSQL, Redis, RabbitMQ thật), ArchUnit; k6 cho load test (P21) | Test ghi dữ liệu chạy DB thật |
| Mobile | Expo SDK 58, React Native 0.88, expo-router, TanStack Query, zod + react-hook-form, `@react-native-firebase/messaging`, Google Sign-In native | Android build ở máy dev; iOS build trên Mac |
| Web console | Vite, React 19, react-router 8, TanStack Query, lucide-react | Build tĩnh, cùng origin với API |

## Cấu trúc project

### Cây thư mục

Cây dưới đây là code **đã có** tới P10. Phần đánh dấu *(P11+)* là blueprint, chưa có file. Chỉ tạo file khi có caller và test thật.

```text
AI-Assistant-for-Scam-Intervention/
  apps/
    mobile/                      # Expo: Secure Shark (ví, người nhận, hồ sơ, push)
      src/app/                   # expo-router: (auth)/, (app)/(tabs)/, find, my-qr, profile-edit…
      src/features/              # auth, wallet, recipient, payees, profile, flags, session, history
      src/api/ src/session/ src/push/ src/ui/
    review-web/                  # React: đăng nhập cookie, Lệnh chuyển (khung), Feature flags
    platform/
      build.gradle.kts
      src/main/java/com/scamintervention/platform/
        PlatformApplication.java  ProcessRole.java  StartupChecks.java
        config/AppProperties.java            # @ConfigurationProperties: TTL, rate limit, deadline AI
        common/
          security/  SecurityConfig, JwtService, CurrentUser(+Resolver), Role, ProblemSecurityHandlers
          web/       ProblemDetailsAdvice, ApiException, CorrelationIdFilter, FieldErrorCodes
          ratelimit/ RedisRateLimiter        # cửa sổ cố định, Lua INCR + EXPIRE
          messaging/ RabbitTopology          # exchange, queue, DLX
          mail/      MailSender, BrevoMailSender, LogMailSender
          outbox/    OutboxWriter, OutboxPublisher, OutboxEventEntity, OutboxRepository (P11)
          money/ (P12)  metrics/ (P22)
        features/
          auth/          # đăng ký, đăng nhập, Google, OTP, refresh, web cookie, hồ sơ, ví
            AuthController, WebAuthController, ProfileController
            AuthService, GoogleSignInService, PasswordResetService, RefreshTokenService, LoginLockout
            ProfileService, AvatarService, AvatarImages, AccountDeletionService, Reservations
            AccountDirectory (API cho feature khác), AccountNumbers, Usernames, EmailAddresses
            ReviewerSeeder (REVIEWER + ADMIN), dto/, schema/
          payee/         # danh bạ người nhận
          notification/  # DeviceController, NotificationPublisher (api), NotificationListener (worker), FcmPushSender
          featureflag/   # Feature (enum), FeatureFlags (ảnh chụp 5 s), FeatureFlagService, FeatureFlagController
          ai/            # AiRiskPort, GrpcAiRiskAdapter, AiClientConfig (Resilience4j)
          transfer/      # TransferController, TransferService, TransferStateMachine, RiskRules, TransferCaches,
                         # TransferEvents, TransferViews, dto/, schema/ (transfer, ledger_entry) (P12)
          session/ intervention/ review/   (P13–P16)
        worker/ projector/ jobs/                      (P15)
      src/main/resources/
        application.yml
        db/migration/V1__baseline.sql … V7__feature_flags.sql
      src/test/java/com/scamintervention/platform/
        features/**/…Test.java           # unit
        it/…IT.java                      # Testcontainers: DB, Redis, RabbitMQ thật
        arch/ModuleBoundaryTest.java     # ArchUnit
  proto/ai/v1/risk.proto                 # contract ScoreSession / Assess / Converse
  stubs/ai-stub/                         # stub gRPC Node cho dev và demo
apps/risk-service/                     # P29: service chạy trên server cho ScoreSession, Assess, Converse, AssistantChat (luật cố định, kho câu hỏi, DeepSeek)
  deploy/
    compose.yaml                         # local: PostgreSQL, Redis, RabbitMQ, Prometheus, Grafana
    prometheus/ grafana/ rabbitmq/ scripts/
    compose.prod.yaml  Caddyfile  env.prod.example   (P20)
  docs/
    architecture.md  spec.md  ai-service-handoff.md  mobile-setup.md
```

### Map từ cấu trúc NestJS (githot-lens) sang Spring Boot

| NestJS | Spring Boot trong project này |
| --- | --- |
| `*.module.ts` | Package feature + `@Configuration` khi cần bean riêng |
| `*.controller.ts` | `@RestController` có `@Profile("api")` |
| `*.service.ts` | `@Service`, giữ transaction (`@Transactional` / `TransactionTemplate`) |
| `dto/*.dto.ts` | `record` Java + Bean Validation (`@NotNull`, `@Size`, `@Pattern`) |
| `schemas/*.schema.ts` | `schema/*Entity.java` (JPA) + `*Repository.java` + migration Flyway |
| Guard | Spring Security resource server (JWT) + `@PreAuthorize` theo role |
| Pipe (ValidationPipe) | `@Valid` trên tham số controller |
| Exception filter | `@RestControllerAdvice` trả ProblemDetail |
| Interceptor | `OncePerRequestFilter` (correlation id) và gọi `RedisRateLimiter` trong service |
| Processor (BullMQ) | `@RabbitListener` có `@Profile("worker")` |

## Trách nhiệm từng lớp

| Phần | Trách nhiệm | Không làm |
| --- | --- | --- |
| `*Controller` | Route, nhận DTO đã `@Valid`, lấy `CurrentUser`, gọi service, map response | Không query DB, không gọi Redis / AI trực tiếp, không chứa luật nghiệp vụ |
| `*Service` | Điều phối nghiệp vụ, transaction, rate limit, kiểm feature flag, gọi port AI | Không đọc header |
| `TransferStateMachine` (P12) | Bảng chuyển trạng thái hợp lệ, kiểm version | Không gọi I/O |
| `dto/` | Hợp đồng HTTP vào / ra, giới hạn độ dài và khoảng giá trị | Không phải entity |
| `schema/*Entity` | Ánh xạ bảng, `@Version` cho optimistic lock | Không trả thẳng ra API |
| `schema/*Repository` | Truy vấn của chính feature | Feature khác không được inject |
| `auth/AccountDirectory` | Cho feature khác tìm tài khoản (số TK, username, avatar, email cho lịch sử flag) | Không lộ entity hay số dư |
| `featureflag/FeatureFlags` | Trạng thái flag cho api và worker, `require(feature)` → 403 | Không ghi DB |
| `ai/AiRiskPort` | Interface ổn định cho AI | Không lộ kiểu gRPC ra ngoài package `ai` |
| `common/security` | Xác thực, phân quyền | Không nhận `userId` từ body |
| worker (`@Profile("worker")`) | Consumer và job định kỳ | Không mở endpoint, không tự đổi trạng thái transfer bằng SQL |

Luồng một request:
1. Caddy;
2. `CorrelationIdFilter`;
3. JWT resource server;
4. `@PreAuthorize`;
5. `@Valid` DTO;
6. Controller;
7. Service (feature flag → rate limit → nghiệp vụ);
8. Repository / Redis / AI adapter;
9. `ProblemDetailsAdvice` nếu lỗi.

Test ArchUnit `ModuleBoundaryTest` cưỡng chế:
- `features.X..schema` chỉ được truy cập từ `features.X`.
- Worker không dùng controller; mọi controller có `@Profile("api")`.
- Chỉ `features.transfer` được ghi `TransferRepository`.
- Kiểu gRPC / protobuf không ra khỏi `features.ai`.

## Vai trò và đăng nhập

| Role | Tạo bằng | Dùng ở đâu | Quyền |
| --- | --- | --- | --- |
| `USER` | Đăng ký trong app (email + mật khẩu, hoặc Google lần đầu) | App mobile | Hồ sơ, ví, danh bạ, thiết bị của chính mình; sau này chuyển tiền |
| `REVIEWER` | Seed `REVIEWER_EMAIL` / `REVIEWER_PASSWORD` khi API khởi động | Web console | Xem lệnh chuyển (P16) và feature flag, chỉ đọc |
| `ADMIN` | Seed `ADMIN_EMAIL` / `ADMIN_PASSWORD` khi API khởi động | Web console | Như REVIEWER, thêm bật / tắt feature flag |

API đăng ký không nhận và không đặt được role. App mobile từ chối phiên của tài khoản không phải `USER`; web console chỉ cấp phiên cho REVIEWER và ADMIN.

**App mobile:**
- access token JWT 15 phút, chỉ giữ trong bộ nhớ;
- refresh token 30 ngày trong Keychain / Keystore (`expo-secure-store`), xoay vòng mỗi lần dùng;
- dùng lại token đã xoay thì thu hồi cả chuỗi.

**Web console:**
- refresh token nằm trong cookie `HttpOnly`, `SameSite=Strict`, chỉ gửi tới `/v1/auth/web/*`;
- mọi lời gọi `/v1/auth/web/*` phải có header `X-Fraud-Review: 1` (chặn CSRF);
- access token chỉ giữ trong bộ nhớ của tab.

**Bảo vệ đăng nhập:**
- sai mật khẩu 5 lần liên tiếp thì khoá email đó 15 phút (Redis `login:lock:*`);
- đăng nhập trả cùng một lỗi, trong thời gian tương đương, cho email không có, sai mật khẩu và tài khoản chỉ có Google.

## Hợp đồng giao tiếp

### REST (client → platform-api)

Tất cả route có tiền tố `/v1`, JSON, lỗi theo `application/problem+json` có trường `code` ổn định. Route và body đầy đủ xem trong các `*Controller` của `apps/platform`.

**Đã có (P4c–P10):**

| Route | Quyền | Hợp đồng tối thiểu |
| --- | --- | --- |
| `POST /v1/auth/register` | public | `username`, `email`, `password` → cặp token, role luôn `USER`, số dư giả lập cấp sẵn. Flag `REGISTRATION` |
| `POST /v1/auth/login` | public | `email`, `password` → cặp token. Sai thông tin trả 401 `INVALID_CREDENTIALS` |
| `POST /v1/auth/google/start`, `POST /v1/auth/google` | public | Nonce một lần → ID token Google → cặp token (201 nếu tạo tài khoản mới). Flag `GOOGLE_SIGN_IN`, tài khoản mới thêm `REGISTRATION` |
| `POST /v1/auth/password/otp`, `/otp/verify`, `/reset` | public | Quên mật khẩu bằng mã OTP 6 số gửi email (10 phút, 5 lần thử) |
| `POST /v1/auth/refresh`, `/logout` | public / đã đăng nhập | Xoay vòng refresh token; đăng xuất thu hồi chuỗi |
| `POST /v1/auth/web/login`, `/refresh`, `/logout` | public + header `X-Fraud-Review` | Phiên web console bằng cookie, chỉ REVIEWER / ADMIN |
| `GET /v1/auth/username-available` | public | `{ available, reason: TAKEN \| INVALID \| RESERVED }` |
| `GET /v1/features` | public | `{ features: { KEY: true \| false } }`, `Cache-Control: no-store` |
| `GET /v1/me` | đã đăng nhập | Email, username, số tài khoản, số dư, `avatarUrl`, `usernameChangeAvailableAt`, `hasPassword`, `googleLinked` |
| `PUT /v1/me/username` | đã đăng nhập | Đặt lần đầu, hoặc đổi tối đa 1 lần / 30 ngày (flag `USERNAME_CHANGE`) |
| `PUT /v1/me/avatar`, `DELETE /v1/me/avatar` | đã đăng nhập | Ảnh JPEG / PNG ≤ 1 MB, server cắt vuông 256 px (flag `AVATAR_UPLOAD`) |
| `POST /v1/me/password` | đã đăng nhập | Đổi mật khẩu, thu hồi mọi phiên, trả cặp token mới |
| `POST /v1/me/deletion` | USER | Xoá hẳn tài khoản (xác nhận bằng mật khẩu, hoặc gõ username với tài khoản chỉ có Google) |
| `GET /v1/accounts/search?q=` | USER | Tìm khi gõ: một phần username hoặc đầu số tài khoản, ≥ 2 ký tự, tối đa 10 (flag `RECIPIENT_SEARCH`) |
| `GET /v1/accounts/lookup?q=` | USER | Tra chính xác: username, 10 số hoặc nội dung QR |
| `GET /v1/accounts/{accountNumber}/avatar` | đã đăng nhập | JPEG, ETag, `Cache-Control: private` |
| `GET`, `POST /v1/payees`, `DELETE /v1/payees/{id}` | USER | Danh bạ: tối đa 50 người, biệt danh ≤ 80 ký tự |
| `POST`, `DELETE /v1/devices`, `POST /v1/devices/test` | USER / REVIEWER | Token FCM của máy; gửi push thử |
| `GET /v1/admin/feature-flags`, `/changes` | REVIEWER / ADMIN | Danh sách flag và lịch sử thay đổi |
| `PUT /v1/admin/feature-flags/{key}` | ADMIN | `enabled`, `expectedVersion`, `reason` (3–200 ký tự) |
| `POST /v1/transfers` | USER | Header `Idempotency-Key` (UUID, bắt buộc). Body: `recipient` (username / số TK / QR như lookup), `amountMinor` (1.000–50.000.000), `note` (≤ 140), `signals`, `sessionId` (dùng từ P13). 201 kèm `status` (`RELEASED` / `HELD`), `lane`, `hold` (lý do, chế độ, câu hỏi đầu, hạn) và số dư mới; gửi lại cùng key và body trả 200 với lệnh cũ, khác body 409. Số dư không đủ 422, 10 lệnh / phút (P12) |
| `GET /v1/transfers/{id}`, `GET /v1/transfers?cursor=&limit=` | USER | Người gửi thấy đủ; người nhận chỉ thấy lệnh `RELEASED` (không có làn, lý do giữ); người khác 404. Lịch sử gồm lệnh gửi và lệnh nhận, mới nhất trước, phân trang cursor (P12) |

**Thiết kế đích (P12–P16):**

| Route | Quyền | Hợp đồng tối thiểu |
| --- | --- | --- |
| `POST /v1/sessions` | USER | Mở phiên khi vào màn chuyển tiền → `sessionId`, `expiresAt` (15 phút) |
| `POST /v1/sessions/{id}/signals` | USER (chủ phiên) | Lô tín hiệu có `seq` tăng dần, tối đa 50 sự kiện / lô. Trả **202** ngay, body `{accepted, risk}`. `risk` luôn là object `{level, interrupt, firstQuestion?, scoredAt?, seq?}` với `level` ∈ `UNKNOWN`/`LOW`/`MEDIUM`/`HIGH` (`UNKNOWN` khi chưa chấm hoặc Redis mất; khi đó `accepted=false`). `seq` lặp hoặc cũ → 202 `accepted=false`. Phiên của người khác hoặc đã hết hạn → 404 `SESSION_NOT_FOUND`. Không chờ AI |
| `POST /v1/transfers/{id}/answers` | USER | `turnSeq`, `answer` (≤ 500 ký tự) → câu hỏi tiếp hoặc `closed` kèm khuyến nghị |
| `POST /v1/transfers/{id}/release`, `/cancel` | USER | `expectedVersion`. Thả chỉ khi luật cho phép (xem spec); huỷ luôn được khi `HELD` |
| `GET /v1/review/transfers`, `/{id}`, `/review/stats` | REVIEWER / ADMIN | Read model, transcript, thống kê kèm `asOf` |

Mã lỗi:
- **400** sai DTO;
- **401** thiếu / hết hạn token;
- **403** sai role, hoặc `FEATURE_DISABLED` (kèm `feature`);
- **404** không tồn tại **hoặc không thuộc người gọi**;
- **409** sai version, sai trạng thái, trùng dữ liệu, hoặc key idempotency dùng lại với body khác;
- **422** vi phạm nghiệp vụ (số dư không đủ, P12);
- **429** vượt rate limit, kèm `Retry-After`;
- **503** phụ thuộc không sẵn sàng.

**Sự kiện trong lô tín hiệu phiên (P13)** thuộc danh sách cho phép: `screen_view`, `field_paste`, `amount_edit`, `payee_change`, `app_background`, `app_foreground`, `call_active` (chỉ khi người dùng cấp quyền), `confirm_tap`, `idle`.
- Mỗi sự kiện có `type`, `atMs` và vài trường số nhỏ. **Không gửi nội dung gõ phím, tin nhắn hay danh bạ.**
- `signals` lúc bấm chuyển gồm `msFromOpenToConfirm`, `accountPasted`, `backgroundCount`, `confirmAttempts`, có chặn khoảng giá trị.
- `isNewPayee` và `amountVsBaseline` **do server tự tính**, không nhận từ client.

### gRPC (platform-api → ai-service)

Contract nằm ở [`proto/ai/v1/risk.proto`](../proto/ai/v1/risk.proto): package `ai.v1`, service `RiskService`. Đây vẫn là **bản nháp phía platform** cho tới khi đội AI chốt. Adapter `GrpcAiRiskAdapter` và stub đã có; luồng chuyển tiền gọi tới từ P12.

- `ScoreSession(ScoreSessionRequest{session_id, user_context{is_new_payee?, amount_vs_baseline?}, events[]{type, at_ms, values}, last_seq})` → `ScoreSessionResponse{risk_level, pressure_signals[], interrupt, first_question?}`.
- `Assess(AssessRequest{transfer_id, amount_minor, is_new_payee, amount_vs_baseline?, signals{time_to_confirm_ms, account_pasted, background_count, confirm_tap_count}, note})` → `AssessResponse{risk_level, interrupt, first_question?, reason_codes[]}`.
- `Converse(ConverseRequest{transfer_id, turn_seq, history[]{turn_seq, question, answer}, answer})` → `ConverseResponse{oneof next_question | close{recommendation}, reason_codes[]}`.
- `RiskLevel` = `LOW` / `MEDIUM` / `HIGH`; `Recommendation` = `RELEASE_OK` / `CANCEL_SUGGESTED` / `UNSURE`. Giá trị `*_UNSPECIFIED`, `interrupt=true` thiếu `first_question`, hoặc `ConverseResponse` không có outcome đều bị coi là trả lời hỏng.

Deadline (cấu hình `app.ai.deadlines`):
- `ScoreSession` 300 ms (chạy nền);
- `Assess` 800 ms (chỉ dùng khi thiếu điểm phiên);
- `Converse` 4.000 ms.

Kênh plaintext trong mạng Docker nội bộ, địa chỉ lấy từ `AI_SERVICE_TARGET`. Đổi contract phải tăng version package (`ai.v2`), không sửa nghĩa field cũ.

### Event (platform-api → RabbitMQ → platform-worker)

Topology khai báo trong `RabbitTopology` (idempotent khi khởi động):

| Thành phần | Giá trị | Trạng thái |
| --- | --- | --- |
| Exchange | `transfer.events` (topic, durable) | Có |
| Thông báo đẩy | routing `notification.*` → queue `worker.notifications`; DLX `notifications.dlx` → `worker.notifications.dlq` | Có (P6) |
| Read model | routing `transfer.held`, `transfer.released`, `transfer.cancelled`, `intervention.closed` → queue `worker.read-model`; DLX `transfer.events.dlx` → `worker.read-model.dlq` | Queue có, producer P11–P12 |
| Message | persistent, `message_id` = id sự kiện, header `type`, `schemaVersion`, `correlationId` | |

**Từ P11**, mọi message đi qua outbox (Luồng 3): `NotificationPublisher` ghi một dòng `outbox_event` trong transaction của thay đổi, publisher trong api gửi đi và chỉ đánh dấu `SENT` khi broker ack. Broker lỗi thì thông báo đến muộn chứ không mất; request của người dùng chỉ ghi DB.

Envelope read model (P11): `eventId`, `type`, `schemaVersion`, `transferId`, `transferVersion`, `occurredAt`, `payload`. Payload không chứa số tài khoản đầy đủ hay nội dung hội thoại.

## Luồng P — Thông báo đẩy (đã có, P6)

1. App xin quyền thông báo, lấy token FCM và gọi `POST /v1/devices`. Một token thuộc tài khoản đăng ký nó gần nhất.
2. API ghi `NotificationMessage{eventId, userId, type}` vào outbox trong transaction của thay đổi; publisher gửi nó lên `transfer.events` với routing `notification.<type>`, `message_id` = `eventId`.
3. Worker (`NotificationListener`):
   - nhận message, kiểm flag `PUSH_NOTIFICATIONS` (tắt thì ack và bỏ, không gửi bù);
   - giữ khoá chống trùng Redis `notif:{eventId}`;
   - gửi tới mọi máy của người dùng qua FCM.
4. Token FCM báo chết (`UNREGISTERED`) thì bị xoá. Lỗi tạm thời được thử lại 3 lần có backoff, sau đó vào DLQ. Lỗi cấu hình vào DLQ ngay, không xoá token.

Loại thông báo hiện có:
- `SECURITY_PASSWORD_CHANGED`;
- `SECURITY_GOOGLE_LINKED`;
- `TEST`;
- `TRANSFER_RECEIVED` (người nhận, khi lệnh `RELEASED`) và `TRANSFER_HELD` (người gửi, khi lệnh bị giữ), từ P12. Text không chứa số tiền, số tài khoản hay số dư.

## Luồng F — Feature flag (đã có, P10)

Mục đích: quản trị viên tạm tắt một tính năng mobile mà không cần build lại app hay khởi động lại server.

1. Danh sách flag cố định trong enum `Feature`. Mỗi flag lưu một dòng trong `feature_flag`; mặc định là bật.

   | Flag | Bị tắt thì |
   | --- | --- |
   | `REGISTRATION` | Chặn đăng ký và tạo tài khoản Google mới |
   | `GOOGLE_SIGN_IN` | Chặn `google/start` và `google` |
   | `RECIPIENT_SEARCH` | Chặn tìm khi gõ; tra chính xác vẫn được |
   | `QR_SCAN` | Chỉ app ẩn camera |
   | `AVATAR_UPLOAD` | Chặn tải ảnh; xoá ảnh vẫn được |
   | `USERNAME_CHANGE` | Chặn đổi username; đặt lần đầu vẫn được |
   | `PUSH_NOTIFICATIONS` | Worker bỏ thông báo |

2. **Không có flag** cho đăng nhập, đổi / quên mật khẩu, xoá tài khoản: tắt chúng sẽ khoá người dùng khỏi tài khoản hoặc chặn quyền xoá dữ liệu.
3. **Đọc:** `FeatureFlags` trong mỗi process (api và worker) giữ ảnh chụp toàn bộ flag, đọc lại PostgreSQL khi cũ hơn 5 giây.
   - Đổi flag thì instance đó bỏ ảnh chụp ngay; mọi instance khác thấy thay đổi trong ≤ 5 giây mà không cần thêm service.
   - DB lỗi khi đọc lại thì giữ ảnh chụp cũ và tăng `feature_flag_refresh_failures_total`.
4. **Chặn ở server:** service gọi `features.require(...)` sau xác thực và kiểm dữ liệu, trước rate limit và mọi thay đổi dữ liệu → 403 `FEATURE_DISABLED` kèm `feature`.
5. **Đổi:** chỉ ADMIN, qua `PUT /v1/admin/feature-flags/{key}` với `expectedVersion` và lý do.
   - Cập nhật dòng flag (`@Version`) và ghi `feature_flag_change` (email người đổi, lý do) trong **một transaction**.
   - Hai admin đổi cùng version thì một người nhận 409 `FLAG_VERSION_CONFLICT`.
6. **App:** `useFeatures()` đọc `GET /v1/features` (công khai, vì màn đăng ký cần), giữ 30 giây, tải lại khi app quay về foreground hoặc khi gặp 403 `FEATURE_DISABLED`. Chưa đọc được thì coi như bật, vì server vẫn chặn.
7. **Web console:** trang `/flags` có switch, hộp xác nhận bắt buộc lý do, lịch sử. REVIEWER xem chỉ đọc.

Flag cho luồng chuyển tiền (P12+) nếu thêm thì flag nào ảnh hưởng quyết định giữ / thả phải **fail closed**.

## Luồng 0 — Theo dõi hành vi trong phiên (P13)

AI chạy liên tục trong lúc người dùng thao tác, nhưng **không bao giờ nằm trên đường request của người dùng**.

1. Vào màn chuyển tiền, app gọi `POST /v1/sessions` lấy `sessionId`.
2. App gom sự kiện hành vi, gửi lô mỗi khoảng 2 giây hoặc ngay khi có sự kiện mạnh (`field_paste`, `app_background`, `call_active`).
3. `SessionService` kiểm chủ phiên, `seq` và giới hạn bằng một script Lua (hai lô cùng `seq` song song chỉ lưu một), append vào Redis `sess:{id}:events` (giữ 200 sự kiện cuối), rồi trả 202 kèm `risk:{id}` hiện tại. Thời gian xử lý mục tiêu dưới 30 ms.
4. `SessionScoringService` debounce:
   - chỉ chấm lại khi có sự kiện mới đáng kể, tối đa 1 lần mỗi 3 giây và 20 lần mỗi phiên (khoá `score-lock:{id}`);
   - việc chấm chạy trong executor có giới hạn (32 luồng, hàng chờ 100, `AbortPolicy`); đầy thì bỏ lượt này, trả lại lượt đã giữ, lô sau chấm bù. Snapshot ghi theo `seq` (không bao giờ giảm).
5. Executor gọi `ScoreSession` với deadline 300 ms, ghi `RiskSnapshot` vào `risk:{id}` (level, lý do, `scoredAt`, `seq` đã chấm). Lỗi thì giữ snapshot cũ và ghi metric, không ném lỗi cho app.
6. Nếu snapshot báo `interrupt=true`, lô tín hiệu tiếp theo trả kèm cờ can thiệp và câu hỏi đầu. App hiện bước xác minh ngay, trước cả khi người dùng bấm "Chuyển".

Nếu `platform-api` restart, chỉ mất các lượt chấm đang chạy dở. Snapshot vẫn nằm ở Redis, lượt tín hiệu sau sẽ chấm lại.

## Luồng 1 — Bấm "Chuyển" và quyết định giữ / thả (đã có từ P12, trừ điểm phiên P13)

**Đã có (P12):**
- Kiểm theo thứ tự: dữ liệu → idempotency (lệnh cũ trả lại, không tính rate limit) → rate limit → người nhận → số dư.
- `TransferCaches` giữ hai đường tắt Redis: claim `idem:{userId}:{key}` (SET NX 24 giờ) và `baseline:{userId}` (trung vị 30 lệnh `RELEASED` gần nhất, 1 giờ, xoá sau mỗi lần thả). Redis lỗi thì đi thẳng PostgreSQL và **không gọi AI**.
- `RiskRules` (không I/O) chọn làn, nhận thêm điểm phiên từ `SessionScores` nếu request có `sessionId`. Điểm phiên chỉ được giữ thêm: `HIGH`/`interrupt` (dù cũ) → đỏ `SESSION_RISK`; `MEDIUM` còn mới ở làn xám → giữ `SESSION_RISK` không gọi `Assess`; làn xanh cần điểm `LOW` còn mới (hoặc phiên chưa có điểm). Làn xám có điểm `LOW` vẫn gọi `Assess` vì `ScoreSession` có thể chấm trước khi user chọn người nhận hay số tiền. `sessionId` của user khác → 404; phiên hết hạn, không tồn tại hoặc Redis mất → coi như không có điểm.
- Làn xanh / đỏ quyết định trong một transaction. Làn xám ghi `ASSESSING`, gọi `Assess` ngoài transaction, rồi áp quyết định trong transaction thứ hai.
- Thả: `Wallets.move` (trong `auth`) cập nhật hai tài khoản theo thứ tự id, trừ có điều kiện `balance_minor >= amount`; ghi hai `ledger_entry`; event `transfer.released` và push `TRANSFER_RECEIVED` vào outbox. Hết tiền giữa chừng thì không có lệnh nào và trả 422.
- Giữ: lưu `hold_reason`, `hold_mode` (`AI` / `SCRIPTED`), câu hỏi đầu, `expires_at` (15 phút) trên lệnh; event `transfer.held` và push `TRANSFER_HELD`. Bảng `intervention` và hội thoại ở P14.
- `app_user.balance_minor` không ghi được qua JPA sau khi tạo (`updatable = false`), nên lưu entity tài khoản không bao giờ ghi đè số dư cũ.

**Thiết kế đầy đủ:**

Lúc này điểm phiên thường đã có sẵn, nên request chỉ còn đọc Redis, chạy luật và ghi DB. RabbitMQ không nằm trên đường này.

1. App gửi `POST /v1/transfers` kèm `Idempotency-Key`, `sessionId` và `recipient`. Server tra người nhận như lookup; chuyển cho chính mình bị từ chối.
2. Gọi Redis **một lần bằng pipeline**:
   - `SET NX idem:{userId}:{key}`;
   - tăng bộ đếm rate limit;
   - đọc `baseline:{userId}` và `risk:{sessionId}`.

   Key idempotency đã có thì trả kết quả cũ. Redis lỗi thì bỏ qua bước này (xem mục Redis).
3. `RiskRulesService` chạy luật cố định với tín hiệu lúc bấm: người nhận mới, dán số tài khoản, xác nhận quá nhanh, xuống nền, vượt baseline, bấm lặp. **Người nhận quen** chỉ khi đã có lệnh `RELEASED` tới đúng người đó; lưu vào danh bạ không tính.
4. Phân làn:

| Làn | Điều kiện | Xử lý | Mục tiêu p95 phía server |
| --- | --- | --- | --- |
| **Xanh** | Luật không bắt gì, người nhận quen, số tiền trong baseline, và điểm phiên (nếu có, còn mới) là `LOW` | Thả ngay, không gọi AI | < 150 ms |
| **Đỏ** | Luật bắt dấu hiệu rõ, hoặc điểm phiên `HIGH` / `interrupt` | Giữ ngay, câu hỏi đầu lấy từ snapshot hoặc câu dự phòng | < 300 ms |
| **Xám** | Còn lại | Gọi `Assess` deadline 800 ms; lỗi hoặc quá hạn thì giữ. Điểm phiên `MEDIUM` còn mới (≤ 5 giây) giữ lệnh ngay không gọi AI; điểm `LOW` không thả lệnh | < 150 ms khi giữ bằng điểm phiên, < 1 s khi phải gọi AI |

5. **Một transaction duy nhất:**
   - insert `transfer` (unique `(user_id, idempotency_key)`, `request_hash`);
   - áp quyết định qua `TransferStateMachine`:
     - `RELEASED` thì ghi hai `ledger_entry` (trừ người gửi, cộng người nhận) và cập nhật số dư hai bên;
     - `HELD` thì tạo `intervention`, lượt hỏi đầu, `expires_at`;
   - ghi `outbox_event`.

   Vi phạm unique thì đọc bản ghi cũ: cùng hash trả kết quả cũ, khác hash trả 409.
6. Lưu session hội thoại vào Redis nếu bị giữ, trả response. Publish RabbitMQ chạy nền sau đó (thông báo "nhận tiền" cho người nhận, "lệnh bị giữ" cho người gửi).

Chỉ làn xám khi phải gọi `Assess` mới cần ghi trước trạng thái `ASSESSING` rồi cập nhật sau. Nếu process chết giữa chừng, transfer kẹt ở `ASSESSING` và `StaleAssessmentJob` của worker chuyển nó sang `HELD` (fail closed) sau 30 giây.

**Giữ request nhanh:**
- kênh gRPC, pool DB và keep-alive Caddy luôn mở sẵn;
- khi khởi động, API gọi một lần `ScoreSession` mẫu (một sự kiện `screen_view`, deadline 3 giây, qua adapter riêng có breaker riêng) trước khi báo readiness, để lời gọi AI thật đầu tiên không tốn deadline 300 ms vào việc nạp class và bắt tay HTTP/2. Lỗi hoặc AI tắt thì chỉ ghi log `ai_warm_up`, API vẫn khởi động. Warm-up cho các đường còn lại (DB, Redis) làm ở P21;
- đường quyết định dùng truy vấn có index, không lazy-load;
- metric `transfer_decision_seconds{lane}` đo theo từng làn.

## Luồng 2 — Hội thoại xác minh và đóng hold (thiết kế đích, P14)

1. App gửi `POST /v1/transfers/{id}/answers` với `turnSeq`.
2. Giành lượt bằng UPDATE có điều kiện trong PostgreSQL, lưu claim_id và claimed_at. Lượt bỏ dở quá 10 giây được giành lại. Mỗi mutation khoá ngắn dòng transfer để tuần tự với thả/huỷ. Kết thúc transaction trước khi gọi AI.
3. `turnSeq` khác lượt mong đợi: trùng lượt vừa xử lý thì trả lại kết quả cũ, lệch khác thì trả 409.
4. Gọi Converse ngoài transaction bằng câu trả lời đã lưu. Transaction sau kiểm claim_id rồi ghi câu hỏi tiếp hoặc đóng hội thoại. Kết quả của lượt được lưu JSONB để retry trả đúng kết quả cũ. AI lỗi hoặc Redis tắt thì dùng ScriptedQuestions và chuyển SCRIPTED vĩnh viễn.
5. Khi AI trả `close` hoặc đạt giới hạn lượt, intervention đóng, ghi outbox `intervention.closed`.
6. Người dùng bấm thả hoặc huỷ. `HeldTransferService` kiểm PIN, luật thả, version, trạng thái và `expires_at` (lệnh đã quá hạn không được thả dù worker chưa kịp expire). Sau đó chuyển:
   - `HELD → RELEASED` (ghi sổ một lần), hoặc
   - `HELD → CANCELLED`;

   rồi ghi outbox.

AI chỉ đưa khuyến nghị. Quyết định thả hay giữ do luật trong platform đưa ra, kể cả khi AI trả `RELEASE_OK`.

## Luồng 3 — Outbox, RabbitMQ và worker (outbox + publisher đã có từ P11; consumer read model P15)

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

- **Ghi (đã có):** `OutboxWriter.append(eventId, type, routingKey, payload, schemaVersion)` chỉ chạy trong transaction đang có (`MANDATORY`), lưu kèm `correlationId` của request. Rollback thì không có dòng nào.
- **Publisher (đã có):** `OutboxPublisher` chạy trong `platform-api`, `@Scheduled` 500 ms sau lượt trước.
  - Mỗi lượt khoá tối đa 50 dòng đến hạn theo `id` (`FOR UPDATE SKIP LOCKED`), nên nhiều api không gửi trùng; còn tồn thì chạy lượt tiếp ngay.
  - Gửi persistent với `message_id` = `event_id`, header `type`, `schemaVersion`, `correlationId`; publisher confirm theo từng message (`correlated`) và `mandatory`.
  - Chỉ ack và không bị return mới thành `SENT`. Nack, return, quá 5 giây hay mất kết nối thì tăng `attempts` và lùi `next_attempt_at` 1 s, 2 s, 4 s … tối đa 60 s. Không bao giờ bỏ event.
  - Broker đang chặn publisher (memory alarm) thì bỏ qua lượt, không giữ khoá dòng.
  - Gửi ít nhất một lần: api chết sau ack mà trước commit thì gửi lại cùng `event_id`; bên nhận chống trùng theo id.
  - Metric `outbox_pending_events`, `outbox_oldest_pending_age_seconds`, `outbox_publish_total{result}`.
- **Consumer** dùng manual ack, chỉ ack sau khi transaction DB commit. Lỗi tạm thời được retry tối đa 3 lần (1 s, 2 s, 4 s), sau đó reject không requeue để vào DLQ.
- **Idempotent và đúng thứ tự:**
  - `processed_event(event_id, consumer)` chặn xử lý lặp;
  - read model chỉ cập nhật khi `transferVersion` của event lớn hơn version đang lưu, nên xử lý lệch thứ tự vẫn ra kết quả đúng.
- **DLQ** không tự tiêu thụ lại để tránh vòng lặp. Có alert khi DLQ khác 0; replay thủ công qua RabbitMQ management (chỉ truy cập qua SSH tunnel).

## Luồng 4 — Job định kỳ của worker (P15)

| Job | Chu kỳ | Việc làm | Khoá |
| --- | --- | --- | --- |
| `HoldExpiryJob` | 30 s | `HELD` quá `expires_at` (mặc định 15 phút) → gọi public port `TransferMaintenance.expire()` → `EXPIRED`, ghi outbox. Push "sắp hết hạn" trước khi hết. Tối đa 100 dòng / lượt, một dòng lỗi version không chặn dòng khác | ShedLock `hold-expiry` |
| `StaleAssessmentJob` | 15 s | `ASSESSING` quá 30 s → `HELD` mode `SCRIPTED` | ShedLock `stale-assessment` |
| `RetentionCleanupJob` | 1 giờ | Xoá outbox `SENT` và `processed_event` quá 7 ngày, theo lô 1.000 | ShedLock `retention-cleanup` |
| `HoldGaugeJob` | 15 s | Cập nhật gauge số hold đang mở | Không cần khoá (chỉ đọc) |

Mỗi job ghi `worker_job_last_success_timestamp_seconds{job}` để Prometheus phát hiện job ngừng chạy.

## Dữ liệu và nguồn chuẩn

**Đã có (Flyway V1–V7):**

| Bảng / key | Nơi lưu | Ghi chú |
| --- | --- | --- |
| `app_user` | PostgreSQL | `email` unique, `email_verified_at`, `password_hash` (BCrypt, null với tài khoản chỉ Google), `google_sub` unique, `username` unique (null tới khi chọn), `username_changed_at`, `account_number` (10 số) unique, `role` (`USER` / `REVIEWER` / `ADMIN`), `balance_minor`, `avatar_updated_at` |
| `refresh_token` | PostgreSQL | `token_hash` unique (SHA-256), `family_id`, `expires_at`, `revoked_at`, `replaced_by` |
| `email_otp` | PostgreSQL | Mã OTP quên mật khẩu dạng băm, số lần thử, hạn 10 phút |
| `oauth_challenge` | PostgreSQL | Nonce Google dạng băm, dùng một lần |
| `payee` | PostgreSQL | Danh bạ: unique(owner_id, recipient_id), biệt danh. FK cascade khi xoá tài khoản |
| `device_token` | PostgreSQL | Token FCM unique, nền tảng, `last_seen_at` |
| `username_hold` | PostgreSQL | Username cũ giữ 30 ngày sau khi đổi hoặc xoá tài khoản |
| `retired_account_number` | PostgreSQL | Số tài khoản của tài khoản đã xoá, không bao giờ cấp lại |
| `user_avatar` | PostgreSQL | Ảnh JPEG 256 px (`bytea` ≤ 256 KB), FK cascade |
| `feature_flag` | PostgreSQL | `flag_key` PK, `enabled`, `version`, `updated_at`, `updated_by` |
| `feature_flag_change` | PostgreSQL | Lịch sử đổi flag: `enabled`, `reason`, `actor_email`, `changed_at` |
| `outbox_event` | PostgreSQL | `id` tăng dần, `event_id` unique (= `message_id`), `type`, `routing_key`, `payload jsonb`, `schema_version`, `correlation_id`, `status` (`PENDING` / `SENT`), `attempts`, `next_attempt_at`, `last_error`, `sent_at`; index một phần (next_attempt_at, id) cho dòng `PENDING` |
| `rl:{bucket}:…` | Redis | Bộ đếm rate limit cửa sổ cố định |
| `login:lock:{hash(email)}` | Redis | Đếm sai mật khẩu và khoá 15 phút |
| `notif:{eventId}` | Redis | Chống gửi push trùng khi message bị giao lại |

| `transfer` (P12) | PostgreSQL | **Nguồn chuẩn trạng thái**: `user_id`, `recipient_id` (`ON DELETE SET NULL`), `recipient_account_number` (chép lúc tạo), `amount_minor > 0`, `note`, `status`, `lane`, `risk_level`, `hold_reason`, `hold_mode`, `first_question`, `signals jsonb`, `idempotency_key`, `request_hash`, `expires_at`, `version`, `released_at`. Unique(user_id, idempotency_key); index (user_id, created_at), (recipient_id, created_at) cho lệnh `RELEASED`, (status, expires_at), (user_id, recipient_id) cho lệnh `RELEASED` |
| `ledger_entry` (P12) | PostgreSQL | Unique(transfer_id, direction): một `DEBIT` và một `CREDIT` cho mỗi lệnh `RELEASED`, kèm `balance_after >= 0` |
| `idem:{userId}:{key}` (P12) | Redis | TTL 24 giờ, chỉ là đường kiểm tra nhanh |
| `baseline:{userId}` (P12) | Redis | TTL 1 giờ, xoá sau mỗi lần thả; thiếu thì tính lại từ 30 lệnh `RELEASED` gần nhất |

**Thiết kế đích (P13–P15):**

| Bảng / key | Nơi lưu | Ghi chú |
| --- | --- | --- |
| `intervention`, `dialogue_turn` | PostgreSQL | Unique(intervention_id, seq), giữ để audit |
| `review_transfer_view` | PostgreSQL | Read model, có `transfer_version` và `last_event_at` |
| `processed_event`, `shedlock` | PostgreSQL | PK(event_id, consumer); khoá job định kỳ |
| `sess:{sessionId}`, `sess:{sessionId}:events` | Redis | Chủ phiên, `lastSeq`, 200 sự kiện cuối, TTL 15 phút |
| `risk:{sessionId}`, `score-lock:{sessionId}` | Redis | `RiskSnapshot` mới nhất; debounce chấm điểm |
| `intervention`, `dialogue_turn` | PostgreSQL | Trạng thái hội thoại, lịch sử, claim_id và kết quả từng lượt; dùng chung khi Redis tắt |

**Redis không phải nguồn chuẩn.** Mất toàn bộ Redis thì hệ thống chậm hơn và giữ lệnh nhiều hơn, nhưng không mất lệnh, không tạo trùng và không thả tiền sai.
- Redis chạy không persistence, `maxmemory 64mb`, `maxmemory-policy volatile-ttl`; mọi key đều có TTL.
- Client Redis có timeout ngắn; quá thì coi như Redis lỗi và đi nhánh dự phòng.
- Hiện tại mọi rate limit bỏ qua khi Redis lỗi (fail open, log `redis_degraded`), để Redis chết không khoá người dùng ra ngoài. Đường chuyển tiền (P12) sẽ fail closed thay vào đó.

**Ngân sách kết nối PostgreSQL** (`max_connections = 40`): API Hikari 8 + worker Hikari 4 + postgres_exporter 2 + dự phòng admin 3 = 17. Thêm bản sao phải cộng lại tổng này trước.

## Bảo vệ đường quyết định

| Cơ chế | Cấu hình |
| --- | --- |
| Deadline AI | `ScoreSession` 300 ms (nền), `Assess` 800 ms, `Converse` 4 s |
| Chấm nền có giới hạn (P13) | Executor 32 việc, hàng chờ 100, đầy thì bỏ lượt; tối đa 1 lần / 3 s và 20 lần / phiên |
| Circuit breaker | Cửa sổ 20 lần gọi, mở khi lỗi ≥ 50% hoặc chậm ≥ 80%, mở 30 s, half-open 3 lần |
| Bulkhead | Tối đa 20 lời gọi AI đồng thời, không chờ; đầy thì fallback |
| Rate limit (đã có) | Mỗi phút: đăng ký 5 / IP; đăng nhập 5 / email và 20 / IP; refresh 30 / user; Google 20 / IP; OTP 5 / IP và 3 / email / 10 phút; reset 5 / IP; lookup 30 / user; search 90 / user; kiểm username 30 / IP; thêm danh bạ 20 / user; đổi flag 30 / admin. Đổi mật khẩu và xoá tài khoản 5 / user / 15 phút |
| Rate limit (P12–P14) | Tạo lệnh 10 / phút / user, trả lời 30 / phút / user, lô tín hiệu 60 / phút / phiên, mở phiên 20 / phút / user |
| Idempotency (P12) | Redis + unique DB, so sánh `request_hash` |
| Optimistic lock | `@Version` trên `feature_flag`; sau này `transfer` và `intervention` |
| Fail closed | Mọi lỗi phía AI hoặc Redis trên đường chuyển tiền đều dẫn tới `HELD`, không bao giờ `RELEASED` |

## Giám sát

| Nguồn metric | Endpoint (chỉ trong mạng nội bộ) |
| --- | --- |
| platform-api | `:8081/actuator/prometheus` (management port, Caddy không proxy) |
| platform-worker | `:8081/actuator/prometheus` |
| RabbitMQ | plugin `rabbitmq_prometheus` `:15692` |
| Redis | `redis_exporter` |
| PostgreSQL | `postgres_exporter` |

**Metric đã có:**
- metric mặc định của Spring Boot (HTTP, JVM, Hikari);
- `feature_flag_refresh_failures_total`;
- `outbox_pending_events`, `outbox_oldest_pending_age_seconds`, `outbox_publish_total{result}`.

**Metric (P13 đã phát: `session_signal_seconds`, `session_signal_batches_total{result}`, `session_scoring_total{result}`, `session_scoring_dropped_total`, `session_score_age_seconds`, `executor_*{name=session-scoring}`; còn lại dự kiến P22):** `transfer_decision_seconds{lane}`, `transfer_decisions_total{lane,outcome}`, `session_signal_batches_total{result}`, `session_scoring_total{result}`, `session_scoring_dropped_total`, `session_score_age_seconds`, `transfer_holds_open`, `transfer_holds_expired_total`, `ai_call_duration_seconds{op}`, `ai_call_total{op,result}`, `ai_fallback_total{reason}`, `outbox_pending_events`, `outbox_oldest_pending_age_seconds`, `outbox_publish_total{result}`, `worker_events_total{type,result}`, `worker_event_duration_seconds`, `read_model_lag_seconds`, `redis_degraded_total{feature}`, `idempotency_replays_total`, `worker_job_last_success_timestamp_seconds{job}`.

Label không bao giờ chứa userId, transferId hay số tài khoản.

Prometheus giữ dữ liệu 3 ngày và tối đa 1 GB; alert rule nằm trong `deploy/prometheus/alerts.yml` (P22, danh sách trong spec). Grafana provision sẵn datasource và dashboard từ JSON trong repo: **Platform**, **AI dependency**, **Async pipeline**, **Infra**. Alertmanager không chạy trong bản demo $20; alert xem trên trang `/alerts` của Prometheus.

## Bảo mật

- **Mạng:**
  - HTTPS qua Caddy (chứng chỉ tự động; chưa có tên miền thì dùng hostname `sslip.io` trỏ về Elastic IP);
  - Caddy chỉ mở `/v1/*` (sang API) và web static;
  - Actuator, Prometheus, Grafana, RabbitMQ management, PostgreSQL và Redis không mở ra internet; truy cập vận hành qua SSH tunnel.
- **Đăng nhập:** email + mật khẩu hoặc Google (xem mục Vai trò và đăng nhập).
  - Mật khẩu ít nhất 8 ký tự và tối đa 72 byte, có chữ và số, lưu BCrypt.
  - Quên mật khẩu bằng OTP email; đặt lại thành công thu hồi mọi phiên.
  - Google ghi đè một tài khoản email chưa xác minh (ai đó đăng ký bằng email của người khác): mật khẩu cũ bị bỏ, phiên và máy của người đó bị xoá.
- **Bí mật:**
  - JWT ký bằng secret lấy từ biến môi trường;
  - secret, mật khẩu DB / RabbitMQ, khoá Brevo, file service account Firebase không nằm trong git;
  - `.env.example` chỉ có tên biến;
  - `StartupChecks` dừng khởi động và báo tên biến khi thiếu.
- **Dữ liệu:**
  - Server không tin quyết định rủi ro từ client, tự tính người nhận mới và baseline.
  - Ảnh đại diện được giải mã, kiểm kích thước trước khi đọc, vẽ lại thành JPEG mới, nên không còn EXIF / GPS.
  - Username cũ và số tài khoản của tài khoản đã xoá không cấp lại ngay cho người khác (chống mạo danh).
- **Log:**
  - không chứa token, mật khẩu, mã OTP, số tài khoản đầy đủ, lý do đổi flag hay nội dung câu trả lời;
  - có `correlationId` và mã lỗi an toàn.
- **Không lộ sự tồn tại:** 404 cho tài nguyên không thuộc người gọi.
- **Feature flag:** chỉ ADMIN đổi được; mọi lần đổi có người, thời điểm và lý do trong `feature_flag_change`.

## Triển khai và chi phí (P20, nâng máy ở P29)

Đã hiện thực ở P20: `deploy/compose.prod.yaml`, `deploy/Caddyfile`, script trong `deploy/scripts/`. PostgreSQL production dùng `postgres:16-alpine` (image PostGIS chỉ có amd64, schema không dùng PostGIS).

**Môi trường:**
- một EC2 **t4g.medium (2 vCPU, 4 GB, arm64)** ở ap-southeast-1, Docker Compose; nâng từ t4g.small ngày 03/12/2026 để chạy thêm `chat-ai` (khoảng 310 MB khi bật ViSoBERT);
- CPU credit mode **Standard**, Elastic IP, gp3 20 GB, swap 2 GB;
- AWS Budgets cảnh báo ở $10 và $15.

| Container | `mem_limit` |
| --- | --- |
| platform-api (`-Xmx256m -XX:+UseSerialGC`, metaspace ≤ 192 MB) | 448 MB (đo được ~335 MB) |
| platform-worker (`-Xmx160m -XX:+UseSerialGC`, metaspace ≤ 160 MB) | 352 MB (đo được ~290 MB) |
| postgres (`shared_buffers=128MB`) | 256 MB |
| rabbitmq (`vm_memory_high_watermark.absolute=180MB`) | 256 MB |
| redis | 96 MB |
| caddy | 128 MB (EC2: 33–38 MB lúc rảnh, 83 MB khi tải 400 người) |
| ai (`risk-service`, Node) | theo `compose.prod.yaml` |
| chat-ai (Python, ONNX) | theo `compose.prod.yaml` (khoảng 310 MB khi bật L3) |
| prometheus (retention 3 ngày) | 160 MB |
| redis_exporter + postgres_exporter | 64 MB |
| **Tổng** | khoảng 1,8 GB giới hạn + OS (P20 chưa chạy Prometheus / exporter: ~1,6 GB) |

Grafana: trên t4g.small chạy ở máy dev, nối Prometheus qua SSH tunnel. Nếu cần nâng lên t4g.medium (4 GB) thì bật Grafana trên server sau Caddy ở `/grafana` có đăng nhập.

**Lịch và cách triển khai:**
- dev bằng `deploy/compose.yaml` ở máy local;
- khoảng 28/11 dựng EC2, giữ chạy liên tục đến hết 11/12;
- build JAR ở máy dev (JAR không phụ thuộc kiến trúc CPU) rồi copy lên server, không build Gradle trên t4g.small;
- Brevo và FCM gọi qua HTTPS, không cần SMTP;
- không dùng ALB, RDS, Amazon MQ, ElastiCache hay read replica trong bản này;
- app mobile **không phát hành lên App Store / Google Play**: chạy bằng APK release hoặc development build cài trực tiếp.

## Các bước scale

| Bước | Khi nào | Thay đổi |
| --- | --- | --- |
| 0. Demo | Bây giờ, máy $20 | 1 api, 1 worker (1–2 consumer), 1 ai-service, PostgreSQL, Redis, RabbitMQ trên một máy |
| 1. Khoảng 1.000 users | Tải đo bằng k6 cho thấy API là nút thắt | 2 bản sao `platform-api` sau Caddy / ALB; không cần sticky session vì session ở Redis / PostgreSQL; flag tự đồng bộ trong 5 s |
| 2. AI chậm | `ai_call_duration_seconds` p95 hoặc tỉ lệ timeout tăng | Thêm bản sao ai-service, chỉnh bulkhead; contract giữ nguyên |
| 3. Hàng đợi chậm | `outbox_oldest_pending_age_seconds` hoặc `read_model_lag_seconds` tăng | Tăng consumer hoặc thêm process worker; ShedLock và idempotency đã sẵn |
| 4. DB đọc nặng | Truy vấn review làm chậm ghi | PostgreSQL read replica cho review, ghi vẫn ở primary |
| 5. Ảnh đại diện nhiều | Bảng `user_avatar` lớn | Chuyển ảnh sang object storage (S3), giữ nguyên route |
| 6. Một feature cần nhịp release riêng | Có số đo hoặc lý do vận hành cụ thể | Tách feature đó thành service; ranh giới package và ArchUnit đã chuẩn bị sẵn |

## Design pattern

| Pattern | Ở đâu | Mục đích |
| --- | --- | --- |
| Modular monolith | Package theo feature + ArchUnit | Ranh giới rõ mà vẫn một lần deploy |
| Feature toggle (kill switch) | `featureflag` + kiểm ở service | Tắt tính năng khi có sự cố mà không deploy lại |
| Optimistic concurrency | `@Version` + `expectedVersion` | Hai admin không ghi đè nhau; sau này transfer |
| Transactional Outbox | `OutboxWriter` + `OutboxPublisher` | Không mất event giữa commit và publish |
| Idempotent Consumer | `notif:` (push), sau này `processed_event` + `transferVersion` | Chịu được giao lặp và lệch thứ tự |
| CQRS (read model, P15) | `review_transfer_view` | Console không đọc bảng nóng |
| State Machine (P12) | `TransferStateMachine` | Chỉ cho chuyển trạng thái hợp lệ |
| Adapter / Port | `AiRiskPort` + `GrpcAiRiskAdapter`; `MailSender`, `PushSender` | Đổi nhà cung cấp không ảnh hưởng nghiệp vụ |
| Circuit Breaker, Bulkhead, Timeout | Resilience4j quanh AI | Lỗi AI không kéo sập platform |
| Retry with backoff | Push sender; sau này outbox publisher, consumer | Retry hữu hạn |
| Distributed lock | Redis `login:lock`, sau này ShedLock; PostgreSQL claim_id cho hội thoại | Một việc chạy một nơi |

Không dùng Saga vì AI chỉ đánh giá và hỏi, không thực hiện giao dịch tài chính, và ví là nội bộ (ghi sổ hai bên trong cùng một transaction PostgreSQL).

## Ranh giới với đội AI

Đội AI tự quyết cách xây ai-service (ngôn ngữ, mô hình, prompt, giao thức). Contract trong `proto/ai/v1/risk.proto` là **bản nháp phía platform** để viết stub và adapter; đội AI chốt contract thật và platform chỉnh adapter theo đó.  Spec của repo này không đặc tả chất lượng mô hình.

## P14 — hợp đồng PIN và hội thoại

AI service do hai thành viên AI của nhóm triển khai, bao gồm logic ba RPC, prompt, dữ liệu, đánh giá và client OpenAI API phía server. Package features/ai của platform chứa cổng và adapter gọi dịch vụ đó. Stub Node và server giả lập trong test thuộc bộ công cụ tích hợp platform. Trạng thái PostgreSQL, deadline, fallback và quyền cho tiền đi thuộc platform. Xem ai-service-handoff.md để đối chiếu đầu việc và phần nghiệm thu AI còn chờ bàn giao.

VerificationProperties đọc app.pin và các cấu hình hội thoại app.transfer. PinService sở hữu các cột pin_hash, pin_failures, pin_locked_until, pin_set_at trên app_user. Transfer chỉ gọi cổng public TransferPins. Xác minh PIN, đổi và reset tuần tự trên account row. Transaction REQUIRES_NEW commit bộ đếm sai trước khi ném ApiException ra ngoài.

InterventionRepository sở hữu bảng intervention và dialogue_turn, nằm trong features/transfer/schema. InterventionService chia giành lượt và hoàn tất thành hai transaction ngắn, có Converse ở giữa. Mỗi lần hoàn tất kiểm claim_id để chặn process cũ ghi kết quả sau khi lượt đã được giành lại. RedisRateLimiter.check trả trạng thái degraded để chuyển SCRIPTED. Quyền sở hữu transfer được kiểm ở server.

HeldTransferService giữ thứ tự khoá transfer rồi wallet. Cập nhật trạng thái qua TransferStateMachine, version được JPA tăng. Wallets.move, ledger và outbox nằm cùng transaction. Không đặt giữ chỗ tiền trong khi HELD. Thời điểm decided_at ban đầu được giữ cho điều kiện chờ 60 giây và kiểm toán.

Các API mới gồm PUT /v1/me/pin, POST /v1/me/pin/change, /reset, /reset/otp, POST /v1/transfers/{id}/answers, /release và /cancel. Màn hình tương ứng được triển khai ở P17.

## Contract worker P15 đã triển khai

- Worker không gọi AI trong expiry hoặc phục hồi. ASSESSING hơn 30 giây thành HELD/SCRIPTED, TTL mới tính từ lúc phục hồi.
- Consumer dùng snapshot qua public port của transfer. Snapshot có thể mới hơn event và gộp trạng thái trung gian. Transfer version chỉ tăng, còn đóng intervention được merge độc lập theo closed_at.
- Sự kiện intervention.closed cũ được đọc tương thích bằng AMQP metadata. Event mới dùng vỏ thống nhất. EXPIRED phát transfer.cancelled với reason EXPIRED.
- Reminder mặc định trong hai phút cuối, marker và yêu cầu push commit cùng transaction. Reminder không thay transfer version hoặc quyền thả lệnh.
- Publisher vẫn thuộc API. API tắt thì worker-generated outbox chờ PENDING bền vững.
- ShedLock core/JDBC dùng programmatic executor với giờ DB. Khóa có lease, nghiệp vụ vẫn cần parent lock và kiểm lại trạng thái.
- Worker yêu cầu migration V12 hoàn tất trước khi mở consumer. Shutdown dừng các listener đồng thời trong một ngân sách chung dưới 20 giây.

### P16 proactive held review
ADMIN reviews HELD transfers directly without a customer request. V14 appends manual decisions with command UUID idempotency and expected-latest-decision concurrency checks under the parent transfer lock. Approval grants at most five minutes, bounded by original hold expiry and version; sender PIN release remains mandatory. Cancellation closes the held transfer without debit/refund and emits ADMIN_REVIEW provenance. Existing V13 audit is preserved and imported with original deadlines.

## Part17 mobile transfer integration
App: PIN, khôi phục cùng Idempotency-Key, lệnh HELD và tín hiệu cuộc gọi. Backend giữ nguyên nghiệp vụ tiền, PIN và AI; P17 chỉ thêm `transferId` vào push giao dịch và gửi push Android dạng chỉ có `data`.

## Part18 chat 1-1
Bảng `conversation`, `chat_message`, `chat_image`, `chat_risk`, `chat_settings`, `chat_block`, `chat_report` (V15); feature `chat` (api), RPC `AnalyzeConversation` chạy nền, chỉ khi cả hai thành viên đồng ý quét. Rủi ro chat chỉ có thể giữ thêm lệnh chuyển tới đúng người đó (`CHAT_RISK`), không bao giờ thả lệnh.

## P28a — luồng tín hiệu lừa đảo

```text
module native (app)                     app (JS)                                  platform
-------------------                     --------                                  --------
SecureSharkCallObserver --2 s poll-->   SafetySignalsProvider (cả phiên app)
SecureSharkScreenCapture --onChange-->    | call, capture, sharing
  Android 15+: addScreenRecordingCallback |-- SafetyBanner / SensitiveMask / khoá nút (Mức 1)
  iOS: UIScreen.isCaptured                |-- dòng gợi ý khi đang gọi (Mức 2)
  Android ≤14: FLAG_SECURE (useSecureWindow)
                                          |-- sự kiện vào BehaviourCollector --> POST /v1/sessions/{id}/signals --> ScoreSession (AI)
                                          |
TransferReview "Chuyển tiền" -----------> POST /v1/transfers/precheck ---------------> RiskRules + session + chat (không ghi, không AI)
   pause=true  --> PauseCheckScreen (Mức 3): Huỷ (không gọi API) | Trợ lý / Vẫn chuyển (15 s) --> PIN
   pause=false --> PIN
PIN -------------------------------------> POST /v1/transfers {signals.callActive, screenCaptured, pauseAnswer}
                                            screenCaptured=true --> 409 SCREEN_SHARED_AT_CONFIRM
                                            pauseAnswer --> không bao giờ RELEASED lúc tạo (RiskRules.withPause)
```

- Platform quyết định giữ lệnh. App chỉ hiển thị và gửi trạng thái. Chỗ nào không đọc được tín hiệu thì gửi `null`, platform coi là không biết.
- Ba flag độc lập: `SIGNAL_CALL`, `SIGNAL_SCREEN_CAPTURE`, `PAUSE_CHECK`. Flag tắt thì cả app và platform bỏ qua phần đó.
- Code: `apps/mobile/modules/screen-capture-observer`, `apps/mobile/src/features/safety/`, `TransferService.precheck`, `RiskRules` (luật 61–70 trong `docs/spec.md`).

## P29 — điểm rủi ro, trợ lý hỏi trước PIN và hai service AI

- **Điểm rủi ro:** `RiskScorecard` trong platform cộng log-odds các tín hiệu (cuộc gọi, chia sẻ màn hình, người nhận mới, tỉ lệ số dư, thao tác vụng, dồn dập), ra NONE / WARN / HIGH (luật 71–76 trong spec).
- **Trợ lý hỏi:** mức WARN / HIGH mở `POST /v1/transfers/precheck/{id}/assistant`. `risk-service` chọn tối đa 3 câu từ kho cố định; DeepSeek chỉ viết câu nối và đọc câu gõ tự do. Kết luận `RED_FLAG` / `UNSURE` / `OK` do platform tính và lưu ở `transfer_precheck`.
- **Chia RPC:** `AnalyzeConversation` → `AI_CHAT_TARGET` (`chat-ai`); còn lại → `AI_SERVICE_TARGET` (`risk-service`). Chỉ `risk-service` nhận `DEEPSEEK_*`.
- **Khi lỗi:** DeepSeek lỗi thì bỏ câu nối, vẫn hỏi đủ; `risk-service` lỗi thì platform tự hỏi 3 câu chung; `chat-ai` lỗi thì chat vẫn chạy. Mọi trường hợp lỗi đều không thả thêm lệnh.
