# Triển khai Secure Shark lên AWS (Part 20)

Toàn bộ hệ thống chạy bằng Docker Compose trên **một EC2 t4g.small** (arm64, 2 GB RAM + 2 GB swap), sau **Caddy** lo HTTPS. Tên miền miễn phí dạng `<ip-có-gạch>.sslip.io` (hoặc `.nip.io`), chứng chỉ Let's Encrypt tự xin và tự gia hạn.

```
Internet ──80/443──► Caddy ──/v1/*──► api (Spring Boot) ──► PostgreSQL, Redis, RabbitMQ, ai (stub)
                        └── /* ──► web review (file tĩnh)        worker (Spring Boot) ──► PostgreSQL, Redis, RabbitMQ, FCM
```

Chỉ Caddy mở cổng ra ngoài. PostgreSQL, Redis, RabbitMQ, cổng api/worker, Actuator và cổng gRPC của AI chỉ nằm trong mạng nội bộ của Docker. `https://<host>/actuator/...` trả 404.

| File | Vai trò |
| --- | --- |
| `deploy/compose.prod.yaml` | Stack production: postgres:16-alpine, redis, rabbitmq, ai (stub), api, worker, caddy; healthcheck, thứ tự khởi động, giới hạn RAM |
| `deploy/Caddyfile` | HTTPS, `/v1/*` → api, `/actuator/*` → 404, còn lại → web review |
| `deploy/env.prod.example` | Tên các biến cần điền (không có giá trị) |
| `deploy/docker/*.Dockerfile` | Image platform (copy JAR, không build Gradle trên server) và risk-service (`apps/risk-service`, P29) |
| `deploy/scripts/server-setup.sh` | Cài Docker, swap 2 GB, thư mục trên server (chạy 1 lần) |
| `deploy/scripts/ship.sh` | Build JAR + web ở máy dev, đóng gói, chép lên server, khởi động lại, kiểm tra nhanh |
| `deploy/scripts/smoke.sh` | Kiểm tra nhanh sau mỗi lần deploy |
| `deploy/scripts/rollback.sh` | Quay về JAR trước đó |
| `deploy/scripts/apply-bundle.sh` | Chạy trên server: chép gói vào `~/secure-shark`, giữ JAR cũ, khởi động lại (dùng chung cho `ship.sh` và CI/CD) |
| `deploy/scripts/publish-apk.sh` | Chạy trên server (job CD `publish-apk`, P23): đăng APK Android vào `~/secure-shark/downloads`, giữ 3 bản, thay `latest.json` sau cùng. Xem [docs/mobile-release.md](mobile-release.md) |
| `deploy/app/index.html` | Trang tải app Android ở `/app/` (đi theo bundle vào `~/secure-shark/app-page`) |

## 1. Việc làm trên AWS Console (người có tài khoản AWS tự làm)

Vùng: **Asia Pacific (Singapore) ap-southeast-1**.

1. **Budgets** (Billing → Budgets → Create budget → Cost budget): ngân sách tháng $20, cảnh báo email ở $10 và $15.
2. **Key pair** (EC2 → Key Pairs → Create): tên `secure-shark`, kiểu ED25519, định dạng `.pem`. Lưu file ở máy mình (vd. `C:\Users\<bạn>\.ssh\secure-shark.pem`), không đưa vào repo, không gửi qua chat.
3. **Security group** (EC2 → Security Groups → Create) tên `secure-shark-web`:
   - Description viết không dấu (AWS không nhận ký tự có dấu), VPC chọn VPC `(default)`.
     Nếu ô VPC báo "No VPC available": kiểm tra vùng ở góc phải; đúng Singapore mà vẫn trống thì
     VPC → Your VPCs → Actions → Create default VPC;
   - Inbound SSH 22 — nguồn **My IP** (chỉ IP của bạn; đổi mạng thì sửa lại dòng này);
   - Inbound HTTP 80 — Anywhere-IPv4 `0.0.0.0/0` (Let's Encrypt cần);
   - Inbound HTTPS 443 — Anywhere-IPv4 `0.0.0.0/0`;
   - Không cần dòng IPv6 `::/0`: VPC mặc định không có IPv6 và `sslip.io` chỉ trỏ IPv4;
   - Không mở 5432, 6379, 5672, 15672, 8080, 8081, 8091, 50051. Outbound giữ mặc định.
4. **Launch instance** (EC2 → Instances → Launch):
   - AMI **Ubuntu Server 24.04 LTS**, kiến trúc **64-bit (Arm)**;
   - instance type **t4g.small**;
   - key pair `secure-shark`, security group `secure-shark-web`;
   - storage **20 GiB gp3**;
   - Advanced details → Credit specification: **Standard** (tránh phí unlimited).
5. **Elastic IP** (EC2 → Elastic IPs → Allocate → Associate với instance vừa tạo). Ghi lại IP, ví dụ `13.250.1.2`.
   Lưu ý chi phí: AWS tính phí mọi IPv4 công khai, kể cả Elastic IP đang gắn với máy đang chạy.
6. Tên miền: `13-250-1-2.sslip.io` (thay dấu chấm của IP bằng gạch). Thử: `nslookup 13-250-1-2.sslip.io` phải trả về đúng IP.

## 2. Chuẩn bị server (1 lần)

Từ máy dev (Git Bash), thư mục gốc repo:

```bash
KEY=~/.ssh/secure-shark.pem
HOST=ubuntu@13.250.1.2
chmod 600 "$KEY"     # trên Windows: chuột phải file → Properties → Security, chỉ để tài khoản của bạn
ssh -i "$KEY" "$HOST" 'bash -s' < deploy/scripts/server-setup.sh
```

Sau đó đăng nhập server một lần để tạo file cấu hình:

```bash
ssh -i "$KEY" "$HOST"
cd ~/secure-shark
nano .env.prod          # điền theo deploy/env.prod.example (bảng dưới)
chmod 600 .env.prod
exit
```

| Biến | Lấy ở đâu | Bí mật? |
| --- | --- | --- |
| `SITE_HOST` | `13-250-1-2.sslip.io` (mục 1.6) | Không |
| `POSTGRES_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_PASSWORD` | Tự sinh: `openssl rand -base64 32` | Có |
| `JWT_SECRET` | Tự sinh: `openssl rand -base64 48` | Có |
| `REVIEWER_EMAIL` / `REVIEWER_PASSWORD`, `ADMIN_EMAIL` / `ADMIN_PASSWORD` | Tài khoản web review do nhóm đặt; hai email khác nhau | Mật khẩu có |
| `GOOGLE_WEB_CLIENT_ID`, `GOOGLE_ALLOWED_CLIENT_IDS` | Google Cloud Console (xem `docs/mobile-setup.md`); bắt buộc với api | Không |
| `MAIL_PROVIDER` (`log` hoặc `brevo`), `MAIL_FROM`, `BREVO_API_KEY` | Brevo dashboard nếu gửi mail thật | Key có |
| `PUSH_PROVIDER` (`log` hoặc `fcm`), `FIREBASE_PROJECT_ID` | Firebase Console | Không |
| File service account Firebase | Firebase Console → Service accounts; chép lên `~/secure-shark/secrets/firebase-service-account.json`, rồi `sudo chown 999:999` và `sudo chmod 400` file đó (xem "Bật thông báo đẩy thật") | Có |
| `AI_SERVICE_TARGET` | Để trống = dùng risk-service đi kèm (`static://ai:50051`); khi đội AI bàn giao bản khác: `static://<host>:<port>` | Không |
| `DEEPSEEK_API_KEY` | DeepSeek Platform → API keys (P29). Chỉ container `ai` nhận; compose xoá biến này khỏi api và worker. Để trống = trợ lý chỉ dùng câu soạn sẵn và câu dự phòng | Có |
| `DEEPSEEK_MODEL` | Mặc định `deepseek-flash` | Không |
| `AI_CHAT_TARGET` | Để trống = `static://chat-ai:50051` (service phát hiện lừa đảo trong chat của đội AI). Quay về luật của risk-service: `static://ai:50051` | Không |
| `AI_ENABLE_TACTIC_MODEL` | `true` = bật L3 (mô hình ONNX, thêm khoảng 165 MB RAM) của `chat-ai`. Đặt `false` khi `free -m` còn dưới khoảng 600 MB available | Không |

Container `chat-ai` (gộp 03/12/2026) build từ `apps/ai-service/Dockerfile` của đội AI và chỉ trả lời `AnalyzeConversation`; image khoảng 1 GB, lần build đầu trên server mất vài phút. Đổi `AI_ENABLE_TACTIC_MODEL` xong: `cd ~/secure-shark && docker compose -f compose.yaml --env-file .env.prod up -d chat-ai`. CD phải checkout với Git LFS (đã bật trong `cd.yml`), nếu không `ship.sh` dừng vì file mô hình chỉ là con trỏ. Sau lần deploy đầu, kiểm `docker compose -f compose.yaml --env-file .env.prod ps chat-ai` (phải `healthy`) và `docker compose -f compose.yaml --env-file .env.prod logs chat-ai | grep -c exceeded`: nếu L3 liên tục vượt ngân sách 1500 ms (`AI_MODEL_BUDGET_MS` của đội AI), service đã tự bỏ L3, khi đó đặt `AI_ENABLE_TACTIC_MODEL=false` cho đỡ RAM.

Đổi `DEEPSEEK_API_KEY` trong `.env.prod` xong thì chỉ cần khởi động lại `ai`: `cd ~/secure-shark && docker compose -f compose.yaml --env-file .env.prod up -d ai`. Log `ai` chỉ ghi số token và độ trễ, không ghi nội dung hay key.

Chép file Firebase (nếu dùng `fcm`): `scp -i "$KEY" <đường-dẫn-file-json> "$HOST":secure-shark/secrets/firebase-service-account.json`.

Không bao giờ commit `.env.prod`, file `.pem` hay file service account, và không dán giá trị bí mật vào chat hay tài liệu.

### Bật thông báo đẩy thật (FCM)

Mặc định `PUSH_PROVIDER=log`: worker chỉ **ghi log** thông báo (`LogPushSender : push_logged …`), không gửi tới điện thoại. Muốn gửi thật:

1. `.env.prod`: `PUSH_PROVIDER=fcm`, `FIREBASE_PROJECT_ID=<id dự án Firebase>`.
2. Chép file service account lên `~/secure-shark/secrets/firebase-service-account.json` (lệnh `scp` ở trên).
3. Cho container đọc được file. Container chạy bằng uid 999 (user `app` trong `deploy/docker/platform.Dockerfile`), không phải `ubuntu`:
   ```bash
   cd ~/secure-shark
   chmod 711 secrets
   sudo chown 999:999 secrets/firebase-service-account.json
   sudo chmod 400 secrets/firebase-service-account.json
   docker compose -f compose.yaml --env-file .env.prod up -d api worker
   ```
   `apply-bundle.sh` giữ thư mục ở `711` mỗi lần deploy, và in cảnh báo nếu có file trong `secrets/` mà container không đọc được.
4. Kiểm: `docker compose -f compose.yaml --env-file .env.prod logs --since 10m worker | grep -E 'push_done|FcmPushSender|Missing required'`. Nếu thấy `Missing required settings: FIREBASE_SERVICE_ACCOUNT_FILE (… no readable file at that path)` thì worker không đọc được file: làm lại bước 3.

## 3. Deploy lần đầu và các lần sau

Từ P21, merge vào `main` sẽ tự deploy qua GitHub Actions (cài đặt một lần: [docs/ci-cd.md](ci-cd.md)). `ship.sh` vẫn dùng được để deploy tay từ máy có quyền SSH.

```bash
bash deploy/scripts/ship.sh "$HOST" -i "$KEY"
```

Script sẽ:
1. build `platform.jar` (Gradle) và web review (Vite) ở máy dev;
2. đóng gói vào `deploy/build/bundle` (chỉ compose, Caddyfile, Dockerfile, cấu hình RabbitMQ, JAR, mã stub, web đã build) — không có `.env` hay khoá;
3. chép gói lên `~/secure-shark-incoming` rồi chạy `apply-bundle.sh` trên server: giữ JAR đang chạy thành `platform.prev.jar`, chép gói vào `~/secure-shark`;
4. `docker compose up -d --build --wait` (thứ tự: PostgreSQL, Redis, RabbitMQ, ai → api (chạy migration) → worker, Caddy);
5. chạy `smoke.sh https://<SITE_HOST>`.

Lần đầu Caddy cần vài giây để xin chứng chỉ. Nếu smoke báo lỗi HTTPS, xem mục 6.

Đã có bản build mới nhất thì thêm `--skip-build`. Chỉ muốn tạo gói để xem: `bash deploy/scripts/ship.sh --bundle-only`.

## 4. Kiểm tra

```bash
bash deploy/scripts/smoke.sh https://13-250-1-2.sslip.io
```

Kiểm tra: `/v1/features` 200, web review trả trang, `/transfers` (đường dẫn SPA) 200, `/actuator/health` 404, `/v1/me` không token 401, HTTP chuyển sang HTTPS (308), các cổng 5432, 6379, 5672, 15672, 8080, 8081, 8091, 50051 đóng từ bên ngoài.

Trên server: `cd ~/secure-shark && docker compose -f compose.yaml --env-file .env.prod ps` (mọi dịch vụ `healthy`), `docker compose ... logs -f api`, `docker stats`.

**App mobile** dùng server này: build APK với `EXPO_PUBLIC_API_URL=https://13-250-1-2.sslip.io` (các biến khác như `docs/mobile-setup.md`), cài trực tiếp lên máy:

```bash
cd apps/mobile/android
rm -rf app/build/generated/assets/react/release   # bắt buộc khi đổi URL: Gradle coi bundle cũ là "UP-TO-DATE"
ANDROID_HOME="$LOCALAPPDATA/Android/Sdk" EXPO_PUBLIC_API_URL=https://13-250-1-2.sslip.io ./gradlew.bat assembleRelease
grep -c 13-250-1-2.sslip.io app/build/generated/assets/react/release/index.android.bundle   # phải ra 1
```

File APK: `app/build/outputs/apk/release/app-release.apk`. Web review: mở `https://13-250-1-2.sslip.io/` và đăng nhập bằng tài khoản reviewer/admin.

## 5. Quay lại bản trước, sao lưu, dừng

- **Quay lại JAR trước:** `bash deploy/scripts/rollback.sh "$HOST" -i "$KEY"`. Migration không bị gỡ (Flyway chỉ thêm), JAR cũ vẫn chạy được.
- **Sao lưu database:**
  ```bash
  ssh -i "$KEY" "$HOST" 'cd ~/secure-shark && docker compose -f compose.yaml --env-file .env.prod exec -T postgres sh -c "pg_dump -U \$POSTGRES_USER -d \$POSTGRES_DB -Fc"' > backup-$(date +%F).dump
  ```
  Khôi phục: chép file lên, `docker compose ... exec -T postgres pg_restore -U <user> -d <db> --clean < backup.dump`. File backup có dữ liệu người dùng: giữ riêng tư.
- **Khởi động lại máy:** Docker tự bật khi boot và mọi container có `restart: unless-stopped`, nên tự lên lại theo healthcheck. Chạy lại smoke sau khi máy lên.
- **Dừng để không tốn tiền:** dừng stack `docker compose ... down` (giữ dữ liệu) rồi **Stop** instance. Hết dự án: **Terminate** instance, **Release** Elastic IP (EIP không release vẫn bị tính tiền), xoá volume EBS còn sót và budget nếu không cần.

## 6. Sự cố thường gặp

| Hiện tượng | Kiểm tra / cách xử lý |
| --- | --- |
| HTTPS lỗi chứng chỉ lần đầu | `docker compose ... logs caddy`. Cổng 80 và 443 phải mở trong security group; `nslookup <SITE_HOST>` phải ra Elastic IP. Bị giới hạn số chứng chỉ thì đổi `sslip.io` ↔ `nip.io` trong `SITE_HOST` rồi `docker compose ... up -d caddy`. |
| `.env.prod missing` khi ship | Chưa tạo file ở mục 2. |
| `required variable ... is missing a value` | Thiếu biến bắt buộc trong `.env.prod`; compose không khởi động gì cả. |
| api không `healthy` | `docker compose ... logs api`: thường do sai mật khẩu DB/Redis/RabbitMQ hoặc thiếu `JWT_SECRET` / `GOOGLE_WEB_CLIENT_ID`. Nếu vừa deploy JAR lỗi: chạy rollback. |
| Container bị khởi động lại liên tục | `docker stats`, `dmesg | grep -i oom`: vượt `mem_limit`. Swap 2 GB đã bật; cân nhắc t4g.medium nếu thường xuyên. |
| AI chậm / tắt | api vẫn chạy: lệnh chuyển bị giữ để xác minh, trợ lý trả lời dự phòng. Xem `docker compose ... logs ai`. |

## Bộ nhớ đã đo

Máy dev (Docker Desktop) và EC2 t4g.small thật (30/11/2026, ngay sau deploy và sau khi thử app):

| Container | Giới hạn | Máy dev | EC2 |
| --- | --- | --- | --- |
| api (`-Xmx256m`, SerialGC, metaspace ≤ 192 MB) | 448 MB | ~335 MB | 355–385 MB |
| worker (`-Xmx160m`, SerialGC, metaspace ≤ 160 MB) | 352 MB | ~290 MB | 306–318 MB |
| postgres | 256 MB | ~57 MB | ~50–63 MB |
| rabbitmq | 256 MB | ~80–150 MB | ~70–75 MB |
| redis | 96 MB | ~3 MB | ~5–7 MB |
| ai (stub) | 160 MB | ~18 MB | ~21–29 MB |
| caddy | 128 MB | ~15 MB | 33–38 MB lúc rảnh; 83 MB khi tải 400 người (64 MB cũ bị OOM-kill, xem docs/load-test.md) |

Tổng giới hạn khoảng 1,6 GB; thực dùng trên EC2 khoảng 0,9 GB, swap gần như không dùng. worker và api chạy gần giới hạn: nếu `docker stats` thấy thường xuyên trên 95% hoặc `dmesg` có OOM, nâng `mem_limit` của container đó (máy còn khoảng 500 MB) hoặc chuyển t4g.medium. Prometheus / Grafana để P22.
