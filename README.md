# Secure Shark: trợ lý AI can thiệp lừa đảo khi chuyển tiền

Ví điện tử có lớp chống lừa đảo. Khi người dùng chuyển tiền trong lúc đang nghe điện thoại, đang chia sẻ màn hình, chuyển cho người lạ hoặc vừa nhận tin nhắn đáng ngờ, app tạm dừng lệnh. Trợ lý AI hỏi lại vài câu, rồi server quyết định cho chuyển, cảnh báo hay giữ lệnh để nhân viên duyệt.

## Dùng thử

| | Link |
| --- | --- |
| App Android (tải APK, có QR) | https://18-136-182-249.sslip.io/app |
| Web quản trị (REVIEWER / ADMIN) | https://18-136-182-249.sslip.io |

Tài khoản dùng thử có trong **Tài liệu hướng dẫn sử dụng (PDF)** nộp kèm.

## Tính năng chính

- **Ví nội bộ:** đăng nhập email hoặc Google, số tài khoản, QR, danh bạ, PIN 6 số.
- **Điểm rủi ro trước PIN:** cộng các tín hiệu thành 3 mức: không rủi ro, cảnh báo, cao.
- **Trợ lý hỏi lại:** 3 câu từ kho cố định. DeepSeek viết câu nối và hiểu câu gõ tự do. Kết luận đỏ / vàng / xanh do server tính.
- **Chat 1-1 có quét lừa đảo:** lệnh chuyển cho người vừa nhắn lừa đảo bị giữ.
- **Chia sẻ màn hình:** che số dư và số tài khoản, khoá nút chuyển.
- **Trợ lý hỏi đáp về lừa đảo:** câu hỏi gợi ý và câu trả lời ngắn.
- **Web quản trị:** duyệt lệnh bị giữ, thống kê, bật / tắt tính năng.

## Kiến trúc

![Kiến trúc tổng quan](docs/images/kien-truc-tong-quan.png)

![Luồng chuyển tiền](docs/images/luong-chuyen-tien.png)

![Triển khai và CI/CD](docs/images/trien-khai-ci-cd.png)

Chi tiết: [docs/architecture.md](docs/architecture.md). Yêu cầu và tiêu chí nghiệm thu: [docs/spec.md](docs/spec.md).

## Công nghệ sử dụng

| Phần | Công nghệ |
| --- | --- |
| App mobile | React Native 0.88, Expo SDK 58, TypeScript |
| Web quản trị | React 19, Vite, TypeScript |
| Backend | Java 21, Spring Boot 4 (process `api` và `worker`) |
| AI rủi ro và trợ lý | Node.js 22, gRPC, DeepSeek API |
| AI phát hiện lừa đảo trong chat | Python 3.12, scikit-learn, ONNX Runtime (ViSoBERT) |
| Dữ liệu | PostgreSQL 16, Redis 7.4, RabbitMQ 4.2 |
| Hạ tầng | Docker Compose, Caddy, AWS EC2 t4g.medium (ARM64), Prometheus, Grafana |
| Dịch vụ ngoài | DeepSeek, Firebase Cloud Messaging, Google Sign-In, Brevo |
| CI/CD | GitHub Actions |

## Cấu trúc repo

| Thư mục | Nội dung |
| --- | --- |
| `apps/mobile` | App React Native (Expo) |
| `apps/review-web` | Web quản trị (React) |
| `apps/platform` | Backend Spring Boot (`api`, `worker`) |
| `apps/risk-service` | AI rủi ro chuyển tiền và trợ lý (Node, DeepSeek) |
| `apps/ai-service` | AI phát hiện lừa đảo trong chat (Python, đội AI) |
| `proto/ai/v1` | Hợp đồng gRPC |
| `deploy` | Docker Compose, Caddy, Prometheus, Grafana, script deploy |
| `docs` | [Đặc tả](docs/spec.md), [kiến trúc](docs/architecture.md), sơ đồ |

## Cách chạy

**Dùng ngay:** mở link ở mục [Dùng thử](#dùng-thử). Trên Android, mở `/app`, tải APK, cho phép cài, rồi đăng nhập.

**Chạy trên máy** (cần Docker, JDK 21, Node 22, Python 3.12, Git LFS):

```bash
# 1. Hạ tầng: PostgreSQL, Redis, RabbitMQ
cp .env.example .env                       # điền giá trị, file mẫu chỉ có tên biến
docker compose -f deploy/compose.yaml --env-file .env up -d

# 2. AI rủi ro và trợ lý (gRPC :50051). Không có DEEPSEEK_API_KEY vẫn chạy.
cd apps/risk-service && npm ci && npm start

# 3. Backend
cd apps/platform
./gradlew bootRun --args='--spring.profiles.active=api'      # REST :8080
./gradlew bootRun --args='--spring.profiles.active=worker'

# 4. Web quản trị (http://localhost:5180)
cd apps/review-web && npx npm@11 install && npm run dev

# 5. App Android
cd apps/mobile && npm install && cp .env.example .env
npx expo prebuild -p android --clean && npx expo run:android

# 6. (Tuỳ chọn) AI chat của đội AI; không chạy thì dùng luật dự phòng
cd apps/ai-service && pip install -r requirements-dev.txt
python scripts/gen_proto.py && AI_SERVICE_PORT=50052 python -m ai_service.server
# rồi đặt AI_CHAT_TARGET=static://127.0.0.1:50052 trong .env cho backend
```

**Chạy app bằng Expo Go** (iPhone hoặc Android, không cần build native, dùng server có sẵn):

```bash
cd apps/mobile && npm ci && cp .env.example .env
# Sửa .env: EXPO_PUBLIC_API_URL=https://18-136-182-249.sslip.io
#           EXPO_PUBLIC_SIMULATE_CALL=true   (tuỳ chọn: giả lập "đang có cuộc gọi")
npx expo login                             # Expo Go SDK 58 cần đăng nhập
npm run start:go                           # quét QR bằng Expo Go
```

- Đăng nhập **cùng một tài khoản Expo** trên Expo Go và Expo CLI. Điện thoại và máy tính dùng chung Wi-Fi, hoặc chạy `npx expo start --go --tunnel`.
- `EXPO_PUBLIC_API_URL` phải là địa chỉ điện thoại truy cập được. `127.0.0.1` trên điện thoại là chính điện thoại. Đổi `.env` thì chạy lại Metro với `--clear`.
- Expo Go không có module native, nên không có: phát hiện cuộc gọi thật (chỉ có giả lập), phát hiện chia sẻ màn hình, thông báo đẩy, đăng nhập Google. Các phần này cần bản build native (bước 5). App tự nhận biết Expo Go (`src/runtime.ts`) và bỏ qua các phần đó.

**Test:** `./gradlew build` (backend, cần Docker), `npm test` (mobile, web, risk-service), `pytest` (ai-service).

**Production:** merge vào `main` thì GitHub Actions tự deploy lên EC2 bằng Docker Compose (`deploy/compose.prod.yaml`) và build APK. Cấu hình server lấy từ `deploy/env.prod.example` (chỉ có tên biến).

## Tài sản có sẵn

| Tài sản | Nguồn | Giấy phép | Dùng để |
| --- | --- | --- | --- |
| Mô hình ViSoBERT `5CD-AI/visobert-14gb-corpus` | Hugging Face | theo trang mô hình | Tinh chỉnh nhận diện 8 chiến thuật thao túng |
| TeleAntiFraud-28k bản tiếng Việt | [hoangvt2501/data_scam](https://github.com/hoangvt2501/data_scam), gốc [TeleAntiFraud](https://github.com/JimmyMa99/TeleAntiFraud) (Apache-2.0) | bản tiếng Việt chưa ghi | Chỉ để đánh giá, không đưa vào repo |
| Danh sách tên miền lừa đảo | [Phishing.Database](https://github.com/mitchellkrogza/Phishing.Database) | MIT | Luật chặn link |
| Font Be Vietnam Pro | Google Fonts | SIL OFL 1.1 | Chữ trên app và web |
| Icon Lucide | lucide.dev | ISC | Icon trên app và web |
| Logo công nghệ trong sơ đồ | [Devicon](https://devicon.dev) (MIT) và [Simple Icons](https://simpleicons.org) (CC0) | logo là thương hiệu của chủ sở hữu | Sơ đồ kiến trúc |
| Docker image chính thức | PostgreSQL, Redis, RabbitMQ, Caddy | theo từng image | Hạ tầng |

Nhóm tự làm: dữ liệu huấn luyện tổng hợp, kho câu hỏi kiểm tra, mô hình TF-IDF, logo và hình cá mập.

## Thư viện mã nguồn mở

Phiên bản chính xác nằm trong `apps/*/package.json`, `apps/platform/build.gradle.kts`, `apps/ai-service/requirements*.txt`.

| Phần | Thư viện chính |
| --- | --- |
| Mobile | Expo, React Native Firebase, TanStack Query, Zustand, React Hook Form, Zod, Reanimated, react-native-svg, react-native-qrcode-svg; test: Jest, Testing Library |
| Web | React Router, TanStack Query; test: Vitest, Testing Library |
| Backend | Spring Boot (Web, Security, Data JPA, Redis, AMQP, gRPC), Flyway, Resilience4j, ShedLock; test: JUnit 5, Testcontainers, ArchUnit |
| risk-service | `@grpc/grpc-js`, `@grpc/proto-loader`, `grpc-health-check` |
| ai-service | grpcio, NumPy, scikit-learn, ONNX Runtime, Tokenizers; huấn luyện: Transformers, PyTorch; test: pytest |

## Công cụ AI đã dùng

| Công cụ | Dùng cho |
| --- | --- |
| **DeepSeek API** (trong sản phẩm) | Câu nối và hiểu câu gõ tự do khi kiểm tra trước PIN; trả lời trợ lý hỏi đáp. Không gửi số tài khoản, PIN, OTP hay tên người nhận |
| **ViSoBERT** (trong sản phẩm, chạy tại server) | Nhận diện chiến thuật thao túng trong chat |
| Claude Code | Lập kế hoạch, viết prompt, review, PR, sửa CI/CD |
| Kiro | Hiện thực tính năng (đặc tả, code, test) |
| OpenAI Codex | Soạn tài liệu hướng dẫn sử dụng |
| LLM | Viết và gán nhãn dữ liệu huấn luyện tổng hợp cho mô hình chat |

LLM không bao giờ quyết định giữ hay thả lệnh.
