# Nhắn tin 1-1 trên Secure Shark (Part 18)

## Người dùng

Tab **Tin nhắn** thay cho tab Danh bạ. Đầu tab là hàng Danh bạ (người nhận đã lưu, bấm là mở chat, "Xem tất cả" mở màn Danh bạ), dưới là các cuộc trò chuyện mới nhất trước, có số tin chưa đọc và dấu cảnh báo khi cuộc trò chuyện có dấu hiệu lừa đảo. Nút nhắn tin mới mở màn tìm người; thẻ người nhận (tìm kiếm hoặc quét QR) có nút **Nhắn tin**.

Màn trò chuyện theo bố cục MoMo, giữ nhận diện Secure Shark:

- đầu trang có ảnh, tên người kia, nút **Lịch sử giao dịch** giữa hai người và menu (Báo cáo lừa đảo, Chặn / Bỏ chặn);
- tin chữ, ảnh (bấm để xem lớn) và **thẻ giao dịch** giữa hai người xen trong dòng tin theo thời gian; bấm thẻ mở biên nhận;
- "Đã xem" dưới tin cuối của mình khi người kia đã đọc;
- ô soạn có nút **+** (Ảnh, Chuyển tiền — mở màn nhập tiền đã điền sẵn người nhận) và nút gửi. Tin gửi lỗi giữ nguyên, bấm "Gửi lại" dùng đúng mã tin cũ nên không bị trùng.

Màn đang mở hỏi tin mới mỗi 3 giây (chỉ khi app ở trước). Khi ở ngoài, push **"Tin nhắn mới"** báo có tin (không chứa nội dung); bấm vào mở đúng cuộc trò chuyện sau các cổng đăng nhập / PIN. Đang mở đúng cuộc đó thì không hiện thông báo lặp.

Chặn: hai bên không nhắn được cho nhau, không có push; lịch sử vẫn còn. Người kia xoá tài khoản: lịch sử còn, hiện "Tài khoản đã xoá", không gửi được nữa.

## Quét tin nhắn lừa đảo

- Bật mặc định, nhưng chỉ có hiệu lực sau khi người dùng đọc lời giải thích ở lần đầu mở tab (Đồng ý / Tắt quét). Công tắc **Quét tin nhắn lừa đảo** nằm trong Hồ sơ; màn Chính sách mô tả rõ.
- Một cuộc trò chuyện chỉ được phân tích khi **cả hai người** đều bật và đã xem lời giải thích, và cờ `CHAT_SCAN` đang bật. Một người tắt là không tin nào của cuộc đó được gửi.
- Gửi tối đa 20 tin chữ gần nhất; số có từ 9 chữ số trở lên (kể cả có dấu cách, chấm, gạch) thành `[SO]`, email thành `[EMAIL]`, link chỉ giữ tên miền. Không gửi ảnh, tên, số tài khoản hay id người dùng; cuộc trò chuyện được gọi bằng mã băm.
- Chạy nền sau tin chữ mới, gộp một loạt tin trong 10 giây, tối đa 50 lần mỗi cuộc mỗi ngày. AI lỗi / chậm không ảnh hưởng việc nhắn tin và không xoá kết quả cũ.
- Kết quả lưu riêng cho từng người. Mức MEDIUM / HIGH hiện cảnh báo trong chat (không nói cách phát hiện). Khi chuyển tiền tới người đó: HIGH đưa lệnh vào làn đỏ, MEDIUM trong 24 giờ giữ lệnh để xác minh (lý do `CHAT_RISK`). Platform quyết định, không phải mô hình.

## API (USER)

`POST/GET /v1/conversations`, `GET /v1/conversations/{id}`, `GET|POST /v1/conversations/{id}/messages` (`before` / `after`, `clientMessageId`), `PUT …/read`, `POST|DELETE …/block`, `POST …/report`, `GET /v1/chat/images/{messageId}`, `GET|PUT /v1/me/chat-scan`, `POST /v1/me/chat-scan/notice`, `GET /v1/transfers?peer=` (giao dịch giữa hai người). Người ngoài cuộc trò chuyện nhận 404. Cờ `CHAT` tắt thì trả `403 FEATURE_DISABLED` như các cờ khác. Giới hạn 30 tin / phút, 10 ảnh / 10 phút.

## Kiểm tra

`npm test` trong `apps/mobile`; `./gradlew test` trong `apps/platform` (ChatIT chạy trên PostgreSQL, Redis, RabbitMQ thật, AI là dịch vụ gRPC giả lập đếm số lần gọi). Stub (`stubs/ai-stub`) trả HIGH khi tin của người kia có các cụm như "mã OTP", "chuyển gấp", "tài khoản an toàn" — chỉ để demo; mô hình thật do đội AI làm.
