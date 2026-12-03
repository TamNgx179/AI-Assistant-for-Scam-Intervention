# AI-Assistant-for-Scam-Intervention

Detects unusual checkout behavior that may signal scam pressure and triggers an AI assistant to ask targeted verification questions before the transfer is sent.

## Tài liệu

- [Kiến trúc](docs/architecture.md)
- [Đặc tả yêu cầu platform](docs/spec.md)
- [Ghi chú cho đội AI-service](docs/ai-service-handoff.md)
- [AI service: phát hiện lừa đảo (cách chạy, các lớp, số đo)](docs/ai-service.md)
- [Kế hoạch nghiên cứu: áp lực và hành vi chuyển tiền](docs/pressure-study.md)
- [Hướng dẫn gán nhãn chiến thuật thao túng](docs/tactic-annotation-guide.md)
- [Cài thông báo đẩy và đăng nhập Google cho app (Android / iOS)](docs/mobile-setup.md)
- [Triển khai lên AWS EC2](docs/deploy.md) và [CI/CD với GitHub Actions](docs/ci-cd.md)
- [Phát hành app Android: APK tải ở /app, báo bản mới](docs/mobile-release.md)
- [Bàn giao iOS (cuộc gọi, chat xác minh)](docs/ios-handoff.md)
- [Load test trên EC2 (kết quả AC-22)](docs/load-test.md)

![Kiến trúc tổng quan](docs/images/kien-truc-tong-quan.png)

## Cấu trúc repo

| Thư mục | Nội dung |
| --- | --- |
| `apps/platform` | Spring Boot: `platform-api` và `platform-worker` (cùng codebase, hai profile) |
| `apps/ai-service` | AI service, đội AI sở hữu |
| `apps/mobile` | App React Native (Expo) |
| `apps/review-web` | Dashboard review (React) |
| `proto/ai/v1` | Contract gRPC giữa platform và AI |
| `stubs/ai-stub` | Stub AI để dev và test platform |
| `deploy` | Docker Compose (dev và production), Caddy, Prometheus, Grafana, RabbitMQ; triển khai AWS: [docs/deploy.md](docs/deploy.md) |
| `.github/workflows` | CI (`ci.yml`): test mọi push `feat/**`/PR; CD (`cd.yml`): tự deploy lên EC2 khi merge vào `main` (không chạy lại test): [docs/ci-cd.md](docs/ci-cd.md) |

## Chạy hạ tầng local

Cần Docker Desktop. Hạ tầng gồm PostgreSQL 16, Redis 7 và RabbitMQ 4.2 (có giao diện quản trị).

```bash
cp .env.example .env          # rồi điền POSTGRES_PASSWORD, REDIS_PASSWORD, RABBITMQ_PASSWORD
docker compose -f deploy/compose.yaml --env-file .env up -d
bash deploy/scripts/verify-infra.sh   # kiểm tra healthy, hàng đợi, cấu hình Redis, cổng (Git Bash trên Windows)
```

| Dịch vụ | Địa chỉ trên máy |
| --- | --- |
| PostgreSQL | `127.0.0.1:55432` |
| Redis | `127.0.0.1:56379` |
| RabbitMQ (AMQP) | `127.0.0.1:55672` |
| RabbitMQ UI | http://127.0.0.1:55673 |

Cổng khác mặc định để không đụng PostgreSQL/Redis cài sẵn trên máy; đổi trong `.env` nếu cần. Exchange và queue của RabbitMQ được nạp sẵn từ `deploy/rabbitmq/definitions.json` mỗi lần khởi động. Dừng: `docker compose -f deploy/compose.yaml --env-file .env down` (thêm `-v` để xoá dữ liệu).

## Chạy platform

Cần JDK 21. Platform (`apps/platform`, Spring Boot) là một JAR chạy hai vai trò bằng profile: `api` hoặc `worker`, phải chọn đúng một. Nó đọc thẳng `.env` ở gốc repo, nên chỉ cần hạ tầng ở trên đang chạy.

```bash
cd apps/platform
./gradlew build                      # unit test, ArchUnit, test tích hợp (Testcontainers, cần Docker)
./gradlew bootRun --args='--spring.profiles.active=api'
./gradlew bootRun --args='--spring.profiles.active=worker'
# hoặc: java -jar build/libs/platform.jar --spring.profiles.active=api
```

| Vai trò | Cổng | Health |
| --- | --- | --- |
| api | 8080 (REST), 8081 (Actuator) | http://127.0.0.1:8081/actuator/health |
| worker | 8091 (chỉ Actuator) | http://127.0.0.1:8091/actuator/health |

Chỉ `api` chạy migration Flyway. Chạy JAR từ thư mục khác thì trỏ tới file env bằng `PLATFORM_ENV_FILE`. Đổi cổng bằng `PLATFORM_API_PORT`, `PLATFORM_MANAGEMENT_PORT`, `PLATFORM_WORKER_PORT`.

## Đăng nhập (API)

Đăng ký / đăng nhập bằng email + mật khẩu (≥ 8 ký tự, có chữ và số), hoặc bằng Google. Quên mật khẩu thì nhận mã OTP 6 số qua email. Trước khi chạy `api`, điền trong `.env`: `JWT_SECRET`, `GOOGLE_WEB_CLIENT_ID`, `GOOGLE_ALLOWED_CLIENT_IDS`, `MAIL_PROVIDER` (và với `brevo`: `BREVO_API_KEY`, `MAIL_FROM`). Thiếu biến nào thì `api` không khởi động và báo tên biến. Xem `.env.example`.

| Route | Body | Kết quả |
| --- | --- | --- |
| `POST /v1/auth/register` | `email`, `password`, `username` | 201 + cặp token (email chưa xác minh) |
| `GET /v1/auth/username-available?username=` | — | `{username, available, reason}`; reason `INVALID` / `RESERVED` / `TAKEN` (giới hạn theo IP) |
| `POST /v1/auth/login` | `email`, `password` | 200 + cặp token |
| `POST /v1/auth/password/otp` | `email` | luôn 202; chỉ email có tài khoản mới nhận mã |
| `POST /v1/auth/password/otp/verify` | `email`, `otp` | 204 nếu mã đúng (chưa tiêu mã, sai vẫn bị đếm vào 5 lần) |
| `POST /v1/auth/password/reset` | `email`, `otp`, `newPassword` | 204; đăng xuất mọi thiết bị |
| `POST /v1/auth/google/start` | — | `challengeId`, `nonce` (dùng một lần, 5 phút) |
| `POST /v1/auth/google` | `challengeId`, `idToken` | 201 tạo tài khoản / 200 đăng nhập |
| `POST /v1/auth/refresh` | `refreshToken` | 200 + cặp token mới (token cũ hết dùng) |
| `POST /v1/auth/logout` | `refreshToken` (kèm `Authorization: Bearer`) | 204 |

Mã OTP sống 10 phút, sai 5 lần thì huỷ, gửi lại sau 60 giây, tối đa 10 mã / ngày. Mail đi qua API HTTPS của Brevo nên không cần cổng SMTP hay tên miền riêng; thư có thể vào mục Spam vì người gửi là địa chỉ Gmail đã xác minh. Đăng nhập Google bằng email trùng một tài khoản chưa xác minh sẽ gỡ mật khẩu cũ của tài khoản đó (có thể do người khác đặt) và thu hồi mọi phiên cũ.

Access token sống 15 phút; refresh token 30 ngày, mỗi lần refresh được làm mới nên người dùng còn mở app thì không phải đăng nhập lại. App lưu refresh token bằng `expo-secure-store` (Keychain / Keystore), access token chỉ giữ trong RAM, và chỉ gọi refresh một luồng. Dùng lại refresh token cũ sẽ thu hồi cả phiên. Sai mật khẩu 5 lần khoá email đó 15 phút.

## Hồ sơ, số tài khoản và danh bạ (API)

App là ví nội bộ: mỗi người có một **số tài khoản** 10 chữ số do server cấp (ngẫu nhiên, không trùng, không đổi) và một **username** (3–30 ký tự `a–z 0–9 . _`, bắt đầu bằng chữ, không trùng). Không có tên hiển thị: mọi nơi hiện `@username`. Username đổi được tối đa 1 lần mỗi 30 ngày; tên cũ bị giữ 30 ngày, chỉ chủ cũ lấy lại được, để không ai mạo danh. Tài khoản tạo bằng Google chưa có username: `GET /v1/me` trả `usernameRequired: true` và app gọi `PUT /v1/me/username`. Mã QR của mỗi người là chuỗi `qrPayload` (`frauddetection://pay?account=<số tài khoản>`), nên quét ra luôn đúng một người.

| Route | Quyền | Body / tham số | Kết quả |
| --- | --- | --- | --- |
| `GET /v1/me` | USER, REVIEWER, ADMIN | — | hồ sơ, `accountNumber`, `qrPayload`, số dư |
| `PUT /v1/me/username` | USER, REVIEWER, ADMIN | `username` | 200; đổi lần nữa trong 30 ngày → 409 `USERNAME_CHANGE_TOO_SOON`; `usernameChangeAvailableAt` trong `/v1/me` |
| `PUT /v1/me/avatar` | USER, REVIEWER | `imageBase64` (JPEG / PNG ≤ 1 MB, cạnh ≤ 4096) | 200; server cắt vuông 256 px, ghi lại JPEG (bỏ EXIF) |
| `DELETE /v1/me/avatar` | USER, REVIEWER | — | 204 |
| `GET /v1/accounts/{accountNumber}/avatar` | đã đăng nhập | `If-None-Match` tuỳ chọn | `image/jpeg` + `ETag` / 304 / 404 |
| `POST /v1/me/password` | USER, REVIEWER | `currentPassword`, `newPassword` | 200 + cặp token mới; mọi phiên khác bị thu hồi; tài khoản chỉ Google → 409 `PASSWORD_NOT_SET` |
| `POST /v1/me/deletion` | USER | `password` (hoặc `confirmation` = username / email nếu chỉ dùng Google) | 204; xoá hẳn; số tài khoản không cấp lại, username giữ 30 ngày |
| `GET /v1/accounts/search?q=` | USER | ≥ 2 ký tự: một phần username hoặc các số đầu của số tài khoản | tối đa 10 `{accountNumber, username, avatarUrl}` |
| `GET /v1/accounts/lookup?q=` | USER | username, `@username`, số tài khoản hoặc `qrPayload` | `accountNumber`, `username`, `avatarUrl`, `self` |
| `GET /v1/payees` | USER | — | danh bạ, mới nhất trước |
| `POST /v1/payees` | USER | `recipient` (như `q`), `nickname` tuỳ chọn | 201; trùng / chính mình / quá 50 → 409 / 400 / 409 |
| `DELETE /v1/payees/{id}` | USER | — | 204; của người khác → 404 |

Lưu vào danh bạ không làm người nhận thành "quen"; cờ đó tính từ các lệnh đã `RELEASED` ở phần chuyển tiền.

## Thông báo đẩy (API + worker)

App đăng ký token FCM của máy bằng `POST /v1/devices` (`token`, `platform` = `ANDROID` | `IOS`) và xoá bằng `DELETE /v1/devices` khi đăng xuất; `POST /v1/devices/test` gửi thông báo thử cho chính mình (3 lần / phút). Quyền: USER, REVIEWER.

api ghi yêu cầu thông báo vào bảng `outbox_event` trong cùng transaction với thay đổi; publisher trong api gửi lên exchange `transfer.events` (routing `notification.*`) và chỉ coi là xong khi RabbitMQ xác nhận, lỗi thì thử lại sau 1 s, 2 s, 4 s … tối đa 60 s, không bỏ event nào (RabbitMQ tắt thì thông báo đến muộn chứ không mất); worker nhận ở hàng `worker.notifications` và gửi qua FCM HTTP v1. Token chết thì xoá; lỗi tạm thử lại 3 lần rồi vào `worker.notifications.dlq`; cùng một sự kiện không gửi hai lần. Hiện có thông báo đổi mật khẩu, liên kết Google và thông báo thử.

Worker mặc định `PUSH_PROVIDER=log` (chỉ ghi log). Gửi thật thì đặt `PUSH_PROVIDER=fcm`, `FIREBASE_PROJECT_ID`, `FIREBASE_SERVICE_ACCOUNT_FILE` (đường dẫn file service account, để ngoài repo, không commit). Chi tiết ở `docs/mobile-setup.md` mục 3.5.

## Chuyển tiền (API)

Chuyển tiền giữa các tài khoản trong ví. Server tự quyết định thả ngay hay tạm giữ để xác minh; lỗi của AI hay Redis chỉ làm lệnh bị giữ, không bao giờ làm tiền đi sai.

| Route | Quyền | Body / tham số | Kết quả |
| --- | --- | --- | --- |
| `POST /v1/transfers` | USER | header `Idempotency-Key` (UUID); `recipient` (username, `@username`, số TK 10 số hoặc `qrPayload`), `amountMinor` (1.000–50.000.000), `note` (≤ 140, tuỳ chọn), `signals` (`msFromOpenToConfirm`, `accountPasted`, `backgroundCount`, `confirmAttempts`), `sessionId` (tuỳ chọn, dùng từ P13) | 201 `{id, status: RELEASED \| HELD, lane: GREEN \| GREY \| RED, hold?, balanceMinor, …}`; cùng key cùng body → 200 lệnh cũ; cùng key khác body → 409 `IDEMPOTENCY_KEY_REUSED`; số dư không đủ → 422 `INSUFFICIENT_BALANCE`; 10 lệnh / phút |
| `GET /v1/transfers/{id}` | USER | — | người gửi: đủ thông tin; người nhận: chỉ lệnh `RELEASED` (`direction: IN`); người khác → 404 |
| `GET /v1/transfers?cursor=&limit=` | USER | `limit` 1–50 (mặc định 20) | `{items, nextCursor}`, lệnh gửi và lệnh nhận, mới nhất trước |

Phân làn (ngưỡng trong `app.transfer.*`):
- **Đỏ:** người nhận mới kèm dán số TK / xác nhận dưới 5 giây / xuống nền từ 2 lần; số tiền > 3 lần baseline; bấm xác nhận từ 3 lần → giữ ngay, không gọi AI.
- **Xanh:** người nhận quen (đã có lệnh thả) và số tiền ≤ 1,5 lần baseline → thả ngay.
- **Xám:** còn lại → `Assess` (800 ms); chỉ thả khi AI trả `LOW`, mọi lỗi → giữ.

Thả lệnh trừ người gửi và cộng người nhận trong cùng transaction, kèm hai dòng `ledger_entry`; event và thông báo đẩy ("Bạn vừa nhận tiền", "Lệnh chuyển đang được giữ") đi qua outbox. Hội thoại xác minh và thả / huỷ lệnh bị giữ có ở P14.

## Phiên hành vi (API)

App mở phiên khi vào màn chuyển tiền rồi gửi lô tín hiệu. Tất cả cần token USER.

```
POST /v1/sessions                    -> 201 {sessionId, expiresAt}   (hết hạn sau 15 phút không có tín hiệu)
POST /v1/sessions/{id}/signals       -> 202 {accepted, risk{level, interrupt, firstQuestion?, scoredAt?, seq?}}
     body {"seq": 1, "events": [{"type": "field_paste", "atMs": 1200, "values": {"len": 12}}]}
```

- Tối đa 50 sự kiện mỗi lô, 5 giá trị số mỗi sự kiện (khoá `[a-z_]{1,24}`, trị tuyệt đối ≤ 1e9), `atMs` 0..86 400 000. Sự kiện có `type` lạ bị bỏ; vi phạm khác trả 400 `VALIDATION_FAILED`. Không có trường nào chứa chữ người dùng gõ.
- `seq` lặp hoặc cũ: 202 với `accepted=false`. Phiên của người khác hoặc hết hạn: 404 `SESSION_NOT_FOUND`. Quá giới hạn (20 lần mở/phút/user, 60 lô/phút/phiên): 429.
- Điểm phiên chấm nền (tối đa 1 lần mỗi 3 giây, 20 lần mỗi phiên), nên 202 không chờ AI. `risk.level=UNKNOWN` khi chưa chấm hoặc Redis mất.
- `POST /v1/transfers` nhận `sessionId` tuỳ chọn. Điểm phiên chỉ giữ thêm lệnh (`hold.reason=SESSION_RISK`), không thả thêm. `sessionId` của user khác trả 404; phiên hết hạn hoặc không có thì bỏ qua điểm.

## Feature flag (API)

Quản trị viên tạm tắt tính năng mobile từ web console, không cần build lại app. Server tự chặn tính năng bị tắt (403 `FEATURE_DISABLED`, kèm `feature`); app ẩn hoặc khoá phần đó. Mỗi process đọc lại flag sau tối đa 5 giây.

| Route | Quyền | Body / tham số | Kết quả |
| --- | --- | --- | --- |
| `GET /v1/features` | công khai | — | `{features: {REGISTRATION: true, …}}`, `Cache-Control: no-store` |
| `GET /v1/admin/feature-flags` | REVIEWER, ADMIN | — | mỗi flag: `key`, `title`, `description`, `enabled`, `version`, `updatedAt`, `updatedBy` |
| `GET /v1/admin/feature-flags/changes?limit=` | REVIEWER, ADMIN | `limit` 1–100 (mặc định 50) | lịch sử, mới nhất trước: `key`, `enabled`, `reason`, `actorEmail`, `changedAt` |
| `PUT /v1/admin/feature-flags/{key}` | ADMIN | `enabled`, `expectedVersion`, `reason` (3–200 ký tự) | 200 flag mới; version lệch → 409 `FLAG_VERSION_CONFLICT`; khoá lạ → 404; lý do sai → 400 (30 lần / phút) |

| Flag | Khi tắt |
| --- | --- |
| `REGISTRATION` | Không đăng ký mới được (cả Google lần đầu); tài khoản đã có vẫn đăng nhập |
| `GOOGLE_SIGN_IN` | Không đăng nhập Google; app ẩn nút Google |
| `RECIPIENT_SEARCH` | Không gợi ý khi gõ; vẫn tra chính xác username / số tài khoản |
| `QR_SCAN` | App không mở camera quét QR (chỉ phía app) |
| `AVATAR_UPLOAD` | Không tải ảnh mới; xoá ảnh vẫn được |
| `USERNAME_CHANGE` | Không đổi username; chọn lần đầu vẫn được |
| `PUSH_NOTIFICATIONS` | Worker bỏ thông báo, không gửi bù |

Đăng nhập, đổi / quên mật khẩu và xoá tài khoản không có flag.

## Chạy app mobile

App Expo (SDK 58, dev build) ở `apps/mobile`: đăng ký / đăng nhập (email, Google), quên mật khẩu bằng OTP, đặt username, trang chủ ví, lịch sử giao dịch (đang trống), mã QR của tôi, quét QR, tìm người nhận, danh bạ, hồ sơ, thông báo đẩy. Chưa có chuyển tiền (các phần sau).

```
cd apps/mobile
npm install
cp .env.example .env           # điền giá trị công khai, xem docs/mobile-setup.md mục 5
npx expo prebuild -p android --clean
npx expo run:android
npm test
```

Android build trên Windows / macOS / Linux; iOS build trên Mac (`npx expo run:ios`). Chi tiết, kể cả Firebase và Google Sign-In: `docs/mobile-setup.md`.

Bản Android phát hành: mỗi lần merge có thay đổi `apps/mobile/**`, CD build APK ký release và đăng ở `https://<SITE_HOST>/app/` (trang tải, QR, `latest.json`); app tự báo khi có bản mới. Xem `docs/mobile-release.md`.

## Chạy web review

Web console cho tài khoản REVIEWER và ADMIN ở `apps/review-web` (Vite + React + TypeScript):

P16 bổ sung danh sách lệnh, chi tiết xác minh, thống kê và hộp yêu cầu xem xét. Admin xử lý yêu cầu với lịch sử rõ ràng; khách vẫn phải xác nhận PIN để chuyển tiền. Xem [hướng dẫn review console](docs/review-console.md) về bộ lọc, quyền truy cập và độ mới dữ liệu.
- đăng nhập, khung trang;
- trang "Lệnh chuyển" với bộ lọc (dữ liệu có khi phần chuyển tiền xong);
- trang "Feature flags": ADMIN bật / tắt có xác nhận và lý do, REVIEWER xem chỉ đọc.

Tài khoản USER bị chặn.

```
cd apps/review-web
npx npm@11 install        # npm 10 có lỗi khi cài vitest 5; npm >= 11 cài bình thường
npm run dev               # http://localhost:5180, proxy /v1 -> http://127.0.0.1:18080 (đổi bằng REVIEW_API_TARGET)
npm test
npm run build             # dist/ để Caddy phục vụ tĩnh
```

Phiên web: `POST /v1/auth/web/login | /refresh | /logout` (cần header `X-Fraud-Review: 1`). Refresh token nằm trong cookie `fd_review_rt` (HttpOnly, SameSite=Strict, Path `/v1/auth/web`, Secure theo `WEB_COOKIE_SECURE`, mặc định bật); access token chỉ giữ trong bộ nhớ, tải lại trang thì web tự refresh bằng cookie. Web và API phải cùng origin (Vite proxy khi dev, Caddy khi deploy). Tài khoản reviewer tạo bằng `REVIEWER_EMAIL` / `REVIEWER_PASSWORD`, tài khoản quản trị bằng `ADMIN_EMAIL` / `ADMIN_PASSWORD` (hai email phải khác nhau; API tạo hoặc đặt lại khi khởi động).

## Chạy stub AI

Cần Node 22. Stub (`stubs/ai-stub`) giả lập ai-service theo contract `proto/ai/v1/risk.proto` để platform gọi được khi đội AI chưa xong.

```bash
cd stubs/ai-stub
npm ci
npm start      # gRPC 127.0.0.1:50051; AI_STUB_DELAY_MS, AI_STUB_MODE=invalid|error để giả lập lỗi
npm test
```

Platform (vai trò `api`) gọi tới `AI_SERVICE_TARGET`, mặc định `static://127.0.0.1:50051`. AI chậm, tắt hoặc trả lời hỏng không làm platform lỗi: kết quả chuyển thành fallback để nghiệp vụ giữ lệnh. Hợp đồng và phần đội AI tự quyết: [docs/ai-service-handoff.md](docs/ai-service-handoff.md).

Trạng thái: backend đã có tài khoản, ví, chuyển tiền, phiên hành vi, hội thoại xác minh và worker P15. AI service thật do đội AI bàn giao riêng. Cách chạy và giới hạn worker nằm trong [docs/worker.md](docs/worker.md).

## PIN và giao dịch bị giữ

Phần AI service do hai thành viên AI của nhóm phụ trách, gồm ScoreSession, Assess, Converse, prompt, dữ liệu, đánh giá và tích hợp OpenAI API phía server. Backend P14 cung cấp lớp tích hợp, hội thoại có lưu trạng thái và luật an toàn giao dịch. Stub và test giả lập giúp kiểm chứng platform trong lúc chờ AI service thật. Phân công và yêu cầu bàn giao được ghi trong [tài liệu AI service](docs/ai-service-handoff.md).

Trước khi tạo lệnh, USER tạo PIN bằng PUT /v1/me/pin với body {"pin":"<6 chữ số>"}. GET /v1/me trả pinSet. PIN lặp và dãy liên tiếp bị từ chối. Gửi pin trong body tạo lệnh và thả lệnh. Sai 5 lần liên tiếp sẽ khoá PIN 15 phút, kể cả khi Redis tắt.

Lệnh HELD trả intervention với câu hỏi đang mở. POST /v1/transfers/{id}/answers nhận turnSeq và answer. Gửi lại lượt vừa trả lời trả kết quả cũ. Khi canRelease=true, POST /release với expectedVersion và pin. POST /cancel chỉ cần expectedVersion. Các route chỉ dành cho người gửi. Redis hoặc AI lỗi chuyển hội thoại sang hai câu hỏi dự phòng, kèm thời gian chờ tối thiểu 60 giây trước khi thả.

Đổi PIN qua POST /v1/me/pin/change. Reset qua POST /v1/me/pin/reset với newPin và password cho tài khoản có mật khẩu. Tài khoản chỉ Google xin OTP qua POST /v1/me/pin/reset/otp rồi reset bằng newPin và otp. Màn hình mobile cho các API này thuộc P17.

MAIL_PROVIDER=log là sink phát triển, chỉ ghi trạng thái và không ghi nội dung email hay OTP. Cấu hình MAIL_PROVIDER=brevo để gửi email khôi phục thật.

## Part17 mobile transfer integration
Luồng chuyển tiền trên app (PIN, xác minh lệnh HELD, lịch sử, push và tín hiệu hành vi) được mô tả tại [mobile-transfer](docs/mobile-transfer.md).

## Part18 nhắn tin 1-1
Chat giữa hai người dùng (ảnh, giao dịch trong dòng tin, chặn / báo cáo) và quét tin nhắn lừa đảo có đồng ý của cả hai bên: [mobile-chat](docs/mobile-chat.md). Contract AI: `AnalyzeConversation` trong [ai-service-handoff](docs/ai-service-handoff.md).

Trợ lý AI hỏi đáp về lừa đảo (ghim đầu tab Tin nhắn và nút nổi góc phải trang chủ, lịch sử riêng từng người, xoá được, có câu trả lời dự phòng khi AI lỗi): [mobile-assistant](docs/mobile-assistant.md). Contract AI: `AssistantChat`; bàn giao cho đội AI: [ai-assistant-handoff](docs/ai-assistant-handoff.md).
