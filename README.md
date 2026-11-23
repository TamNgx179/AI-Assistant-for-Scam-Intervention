# AI-Assistant-for-Scam-Intervention

Detects unusual checkout behavior that may signal scam pressure and triggers an AI assistant to ask targeted verification questions before the transfer is sent.

## Tài liệu

- [Kiến trúc](docs/architecture.md)
- [Đặc tả yêu cầu platform](docs/spec.md)
- [Ghi chú cho đội AI-service](docs/ai-service-handoff.md)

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
| `deploy` | Docker Compose, Caddy, Prometheus, Grafana, RabbitMQ |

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

Trạng thái: mới có hạ tầng local và tài liệu thiết kế, chưa có source ứng dụng.
