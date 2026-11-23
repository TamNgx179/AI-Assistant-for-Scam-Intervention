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

Trạng thái: mới có khung thư mục và tài liệu thiết kế, chưa có source.
