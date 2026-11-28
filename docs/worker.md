# Worker chuyển tiền (P15)

Worker dùng chung JAR với API và chạy profile `worker`. Chạy API để Flyway hoàn tất V12 trước khi bật worker. Worker kiểm tra schema trước khi mở consumer và từ chối khởi động nếu thiếu bảng hoặc cột bắt buộc. Worker không cung cấp endpoint nghiệp vụ, chỉ có Actuator.

## Nhận sự kiện và cập nhật dữ liệu review

`worker.read-model` nhận các sự kiện `transfer.held`, `transfer.released`, `transfer.cancelled`, `intervention.closed`. Consumer xác nhận thủ công sau khi PostgreSQL commit, prefetch 5. Biến `WORKER_CONSUMERS` nhận 1 hoặc 2, mặc định 1. Consumer thông báo đẩy giữ cách xác nhận AUTO riêng.

Mỗi sự kiện mới có vỏ chứa `eventId`, `type`, `schemaVersion=1`, `transferId`, `transferVersion`, `occurredAt`, `payload`. AMQP có `message_id` bằng `eventId`, header `type` và `schemaVersion`, routing key bằng type. Bản cũ của Part14 với nội dung phẳng `intervention.closed` vẫn đọc được nếu AMQP có đủ metadata hợp lệ.

Một transaction giành `processed_event(event_id, consumer)`, khóa transfer qua public port của module transfer, đọc snapshot hiện tại và cập nhật `review_transfer_view`. Consumer không tự truy cập repository nội bộ của module transfer.

Trường giao dịch chỉ thay khi version nguồn lớn hơn version đã chiếu. Đóng intervention được cập nhật theo `closed_at` độc lập vì đóng hội thoại không tăng transfer version. Trạng thái CLOSED không bị mở lại bởi sự kiện cũ. Bảng review không chứa nội dung chuyển khoản, hội thoại, tín hiệu thô, PIN hoặc số tài khoản đầy đủ. Người dùng bị xóa được đặt ID thành null bằng FK.

Snapshot có thể mới hơn sự kiện nhận được, nên view có thể bỏ qua một trạng thái trung gian. Đây là dữ liệu phục vụ review, không thay thế lịch sử outbox hoặc sổ cái. `last_event_at` là thời gian sự kiện mới nhất đã quan sát, không chứng minh hàng đợi đã hết hay các sự kiện trước đó đều đến.

JSON sai, type/schema không hỗ trợ hoặc metadata mâu thuẫn vào DLQ ngay. Lỗi DB tạm thời thử lại tối đa 3 lần sau lượt đầu, chờ 1/2/4 giây bên ngoài transaction. PostgreSQL lock timeout, statement timeout, deadlock và lỗi kết nối được nhận diện theo SQLState khi cần. Hết lượt thì vào `worker.read-model.dlq`. Không tự đọc lại DLQ. Replay thủ công chỉ thực hiện trong công cụ quản trị RabbitMQ nội bộ.

## Job

| Job | Chu kỳ mặc định | Xử lý |
| --- | --- | --- |
| hold-expiry | 30 giây | Tối đa 100 lệnh đã hết hạn, HELD thành EXPIRED qua module transfer. Ghi đúng một `transfer.cancelled` với `reason=EXPIRED`, đóng hội thoại đang mở, không chuyển tiền |
| nhắc hết hạn | Trong lượt hold-expiry | Tối đa 100 lệnh còn giữ trong hai phút cuối. Marker và yêu cầu push ghi cùng transaction. Không đổi transfer version |
| stale-assessment | 15 giây | Tối đa 100 lệnh ASSESSING hơn 30 giây thành HELD/SCRIPTED, TTL mới theo cấu hình giữ lệnh |
| retention-cleanup | 1 giờ | Mỗi bảng tối đa 1.000 dòng. Chỉ xóa outbox SENT theo sent_at và processed_event theo processed_at quá 7 ngày |
| hold-gauge | 15 giây | Đọc số lệnh HELD để cập nhật gauge |

Transfer, intervention, dialogue_turn và ledger_entry không bị cleanup trong demo. Không xóa outbox PENDING.

Job thay đổi dữ liệu dùng ShedLock core/JDBC 6.10.0 với giờ PostgreSQL và lease 60 giây. Lượt expiry/recovery có ngân sách xử lý 8 giây, mỗi dòng có transaction riêng, lock timeout 200 ms và statement timeout 2 giây. Một dòng tranh chấp không chặn các dòng sau. Trạng thái và transaction bảo vệ nghiệp vụ kể cả khi process chết hoặc lease được tiếp quản. ShedLock là khóa có thời hạn, không phải cam kết mọi tác vụ chạy đúng một lần.

Publisher outbox vẫn thuộc API như P11. Khi API tắt, worker vẫn commit trạng thái và outbox, nhưng push và sự kiện chờ API hoạt động lại. Không có publisher thứ hai âm thầm chạy trong worker.

Push nhắc có thể đến trễ nếu hạ tầng lỗi. Marker ngăn tạo nhiều yêu cầu cho cùng lệnh, còn việc hiển thị trên thiết bị vẫn chịu cơ chế at-least-once và giới hạn chống trùng của FCM/Redis. Push không cho phép thả lệnh hay thay đổi số dư.

## Dừng và chạy lại

Worker dừng nhận công việc, để transaction job đang chạy kết thúc trong giới hạn rồi dừng các dòng tiếp theo, và dừng các listener đồng thời trong một ngân sách chung dưới 20 giây. Cách này cho job nhả khóa JDBC trước khi đóng pool. Sự kiện chưa xác nhận được broker giao lại. Nếu PostgreSQL đã commit nhưng ack bị mất, processed_event giúp bỏ qua lần giao lại.

Các metric ban đầu gồm `worker_job_last_success_timestamp_seconds{job}` và `worker_open_holds`. Lượt lỗi không cập nhật thời gian thành công. Việc scrape, dashboard, alert và đo lag đầy đủ thuộc P22.

## Kiểm chứng

Trong `apps/platform`, dùng JDK 21 và Docker đang chạy.

```powershell
.\gradlew.bat test --tests '*Worker*' --console=plain
.\gradlew.bat clean build --console=plain
```

Task test phụ thuộc bootJar. WorkerProcessIT chạy JAR thật trong image `eclipse-temurin:21-jre`, dùng PostgreSQL/RabbitMQ/Redis test riêng. Docker cần tải được image này. Các ca TERM/KILL chạy trong Linux container để gửi tín hiệu thực, kể cả khi máy phát triển là Windows.

Phần AI service, mô hình, prompt, dữ liệu và OpenAI do hai thành viên AI phụ trách. P15 không gọi AI và không tạo thêm luồng suy luận. Phục hồi dùng câu hỏi dự phòng và luật an toàn của platform.
