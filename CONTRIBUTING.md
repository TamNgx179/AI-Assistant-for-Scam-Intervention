# Đóng góp cho Secure Shark

Tài liệu này dành cho mọi người sửa code, cấu hình hoặc tài liệu trong repo. Đọc hết trước khi bắt đầu.

Secure Shark gồm ví điện tử demo trên điện thoại và trợ lý AI chặn lừa đảo. Dự án **không phát hành lên App Store / Google Play**. App được chạy thử bằng bản build cài trực tiếp (APK release hoặc development build) trên máy thật hoặc emulator.

## Repo có gì

| Thư mục | Nội dung | Công nghệ |
| --- | --- | --- |
| `apps/platform` | Backend: một JAR, hai vai trò `api` (HTTP) và `worker` (hàng đợi, thông báo đẩy) | Spring Boot 4, Java 21, PostgreSQL + PostGIS, Redis, RabbitMQ, Flyway |
| `apps/mobile` | App ví cho người dùng | Expo SDK 57, React Native, expo-router, TanStack Query |
| `apps/review-web` | Web cho người kiểm duyệt (REVIEWER) | Vite, React 19, react-router, TanStack Query |
| `proto`, `stubs` | Hợp đồng gRPC với dịch vụ AI và bản stub để chạy local | Protobuf |
| `deploy` | Docker Compose cho hạ tầng local | Docker |
| `docs` | Thiết lập mobile, bàn giao dịch vụ AI, hình ảnh | Markdown |

Cách chạy từng phần có trong [README.md](README.md). Thiết lập Firebase và Google Sign-In cho app có trong [docs/mobile-setup.md](docs/mobile-setup.md).

## Trước khi sửa

- **Đọc yêu cầu và thiết kế liên quan.** Mỗi phần việc có phạm vi, quy tắc nghiệp vụ, trường hợp biên và tiêu chí nghiệm thu được chốt trước khi code. Code theo đúng những điều đã chốt, không chỉ dựa vào tên task.
- **Yêu cầu mới mâu thuẫn với điều đã chốt, hoặc cần đổi API / DB?** Thống nhất trước rồi mới làm, và cập nhật tài liệu trong cùng thay đổi.
- **Một thay đổi, một phạm vi rõ.** Không sửa phần của người khác khi chưa thống nhất.
- **Server quyết định quyền.** Ẩn nút ở app không phải là kiểm quyền: mọi kiểm tra quyền, giới hạn tần suất và kiểm dữ liệu đều nằm ở backend.
- **Không giả kết quả.** Chỉ nói "đã test" hay "đã chạy được" khi có lệnh thật và kết quả thật. Mock không chứng minh được máy thật, giao dịch DB, worker khởi động lại hay thông báo đẩy thật.

## Quy trình mỗi phần việc

1. **Khảo sát:** code hiện có, tài liệu liên quan, phiên bản thư viện đang dùng.
2. **Phương án:** ít nhất hai cách làm, đề xuất đúng một, nêu đánh đổi.
3. **Spec:** phạm vi, quy tắc, trường hợp biên (EC-n), tiêu chí nghiệm thu (AC-n, dạng When / then).
4. **Duyệt lần 1:** chủ dự án chọn phương án. Chưa duyệt thì chưa viết code hay test.
5. **Code và test:** test viết theo AC / EC; bảng đối chiếu ghi lệnh đã chạy và kết quả cho từng AC / EC.
6. **Kiểm tra thật:** chạy backend thật, app trên emulator hoặc máy thật, web trong trình duyệt. Kiểm cả màn hẹp.
7. **Duyệt lần 2:** chủ dự án xem kết quả. Chưa duyệt thì chưa commit / push.

## Nhánh, commit, push

- **Nhánh:** dạng `<type>/<slug>`, ví dụ `feat/foundation`, `fix/otp-resend`. Type là một trong `feat`, `fix`, `test`, `docs`, `ci`, `refactor`, `chore`, `perf`, `build`, `style`, `revert`.
- **Giai đoạn nền móng hiện tại:** các phần được commit lần lượt lên nhánh chung `feat/foundation`.
- **Commit:** theo Conventional Commits, `type(scope): mô tả`, ví dụ `feat(mobile): add live recipient search`. Mỗi commit chỉ chứa file của phần việc đó; thêm file bằng danh sách cụ thể, không `git add -A`.
- **Không bao giờ:** push thẳng `main`, `--force` / `--force-with-lease`, rebase hay amend commit đã push. Nhánh bị tụt so với nhánh gốc thì đồng bộ bằng `git merge`.
- **Khi mở Merge / Pull Request:** mô tả có đủ bốn mục **What changed**, **Why**, **Verification evidence** (lệnh đã chạy kèm kết quả), **How to re-test** (các bước người review tự làm lại được). Ít nhất một người khác review trước khi merge, và không merge khi còn kiểm tra đỏ.

## Kiểm tra trước khi commit

Chạy đủ các lệnh dưới cho phần bạn sửa và ghi kết quả vào mô tả thay đổi.

| Phần | Lệnh | Ghi chú |
| --- | --- | --- |
| Backend | `cd apps/platform && ./gradlew build` | Cần Docker: test tích hợp chạy PostgreSQL, Redis, RabbitMQ thật bằng Testcontainers, không mock service |
| Mobile | `cd apps/mobile && npm run typecheck && npm test` | Test truy vấn theo role / nhãn / chữ hiển thị |
| Web review | `cd apps/review-web && npm run typecheck && npm test && npm run build` | Cần npm ≥ 11 |
| App trên máy | build APK release hoặc dev build, chạy với backend local | Bắt buộc khi thay đổi giao diện: kiểm trên emulator / máy thật |

Thay đổi chỉ có tài liệu: ghi rõ là không chạy test app, và đã kiểm link, bảng, khoảng trắng (`git diff --check`).

## Bí mật và dữ liệu

- **Không đọc, in, dán hay commit** file `.env` thật, `JWT_SECRET`, khoá API mail, file service account Firebase, `google-services*.json`, `GoogleService-Info.plist`, khoá ký app. Repo chỉ có `.env.example` (tên biến, không có giá trị).
- **Test dùng dữ liệu giả**, email dạng `@example.com`. Khi cần gửi mail thật, chỉ gửi tới hộp thư test của nhóm. Chạy local thì để `MAIL_PROVIDER=log` (mã OTP hiện trong log).
- **Log không được chứa** mật khẩu, mã OTP, token hay số tài khoản đầy đủ.
- **Định danh đã đăng ký giữ nguyên** dù tên hiển thị là Secure Shark: package / bundle `com.frauddetection.app`, scheme QR `frauddetection://pay?account=`, project Firebase. Đổi các định danh này sẽ làm hỏng Firebase, Google Sign-In và mã QR đã phát.

## Giao diện

- Dùng màu, font và thành phần trong `apps/mobile/src/ui` (theme `theme.ts`). Web dùng cùng bảng màu.
- Mọi ô nhập có nhãn. Mọi nút có tên đọc được cho trình đọc màn hình. Vùng chạm tối thiểu 44 dp.
- Có đủ trạng thái đang tải / trống / lỗi. Bàn phím không được che ô đang nhập hay nút chính.
- Chữ hiển thị bằng tiếng Việt, lỗi lấy theo mã lỗi của server.
