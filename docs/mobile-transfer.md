# Chuyển tiền trên Secure Shark (Part 17)

Ví dùng tiền demo nội bộ, không phải tài khoản MoMo hoặc ngân hàng thật.

## Người dùng

Sau khi đăng nhập và chọn username, tài khoản chưa có PIN phải tạo PIN 6 số rồi nhập lại lần nữa. PIN được kiểm ở server; app không lưu PIN vào thiết bị, đường dẫn hay bộ nhớ query/mutation. Hồ sơ có Đổi mã PIN và Quên mã PIN (mật khẩu tài khoản, hoặc OTP email với tài khoản chỉ đăng nhập Google).

Nút quét ở giữa thanh điều hướng mở camera quét QR, kèm nút "Tải ảnh QR" để đọc mã QR từ ảnh trong máy. Quyền nhận biết cuộc gọi bật trong Hồ sơ → Tiện ích → Nhận biết cuộc gọi.

Màn Chuyển tiền (bố cục theo MoMo) có ô tìm username / số tài khoản, hàng avatar **Người nhận gần đây** (lấy từ trang lịch sử đầu tiên, chỉ lệnh chuyển đi) và **Danh bạ** (payee đã lưu), cùng lối tắt Quét mã QR. Bấm một avatar là vào thẳng màn nhập tiền; kết quả tìm kiếm hoặc mã QR mở thẻ người nhận (có nút Chuyển tiền và Lưu vào danh bạ).

Màn "Chuyển tiền tới" hiện thẻ người nhận với ảnh đại diện (hoặc chữ viết tắt), @username, số tài khoản và dải "Secure Shark kiểm tra an toàn trước khi tiền được chuyển". Dải này chỉ mô tả việc hệ thống làm, không phải tra cứu báo cáo lừa đảo (backend chưa có dữ liệu đó). Số tiền nhập lớn ở giữa, có chip 100.000 / 200.000 / 500.000, ô "Thêm lời nhắn" và chip lời nhắn nhanh. Màn kiểm tra hiển thị lại người nhận, số tài khoản, số tiền, nguồn ví và nội dung.

Màn "Xác nhận giao dịch" (giống MoMo) hiện avatar, @username, số tài khoản người nhận, các dòng Số tiền, Phí giao dịch (Miễn phí), Nguồn tiền, Nội dung và Tổng tiền. Bấm "Chuyển tiền" thì popup nhập PIN trượt lên ngay trên màn này, không chuyển sang trang khác. Nhập PIN là 6 ô vuông lớn dùng bàn phím số của hệ thống (giống MoMo). Ô chỉ hiện chấm, đầu vào là trường bảo mật, tắt tự điền, gợi ý và menu dán; rời app thì xoá phần đã nhập. Nhập đủ 6 số thì tự gửi (đổi / tạo PIN thì tự sang bước sau). Riêng khi đang có cuộc gọi, app không tự gửi mà người dùng phải bấm nút Xác nhận ở chân màn hình.

Bố cục tham khảo hướng dẫn chính thức của MoMo, giữ nhận diện Secure Shark và chỉ hiển thị nghiệp vụ backend thực sự có.

## Chi tiết giao dịch và mã QR

Chi tiết giao dịch là biên nhận kiểu MoMo: biểu tượng và tên trạng thái, số tiền (chỉ có dấu +/− khi đã hoàn tất), thời gian; thẻ "Thông tin giao dịch" gồm người nhận / người chuyển kèm avatar, số tài khoản, nguồn tiền, nội dung, thời gian và mã giao dịch (bấm để sao chép). Lệnh đang giữ có thêm thẻ "Xác minh giao dịch". Chân màn hình có nút "Chuyển thêm" (hoặc "Chuyển lại") và "Về ví".

Màn Mã QR có nút "Tải về máy": app vẽ mã QR thành ảnh PNG và lưu vào thư viện ảnh (chỉ xin quyền ghi ảnh), thay cho nút chia sẻ số tài khoản dạng chữ.

## Chưa rõ kết quả

Trước khi gửi, app lưu một intent nhỏ theo tài khoản trong SecureStore, gồm UUID idempotency và các trường xác định lệnh, không có PIN. Khi timeout hoặc app bị đóng, app không tự gửi giao dịch mới. Người dùng xem lịch sử hoặc nhập PIN lại để gửi cùng mã và snapshot cũ. Server vẫn kiểm PIN và chống ghi tiền hai lần. Nếu không lưu được thông tin khôi phục thì lệnh không được gửi, và app không nói lệnh "có thể đã được tiếp nhận".

Thông tin chưa rõ kết quả chỉ được mở lại bởi cùng tài khoản; đăng xuất xoá trạng thái đang hiển thị. Không khẳng định timeout nghĩa là chuyển thất bại.

## Đang xác minh

HELD nghĩa là tiền chưa bị trừ. App hiển thị câu hỏi hiện tại của API và cho trả lời, tải lại hoặc huỷ. Hỏi đáp AI / fallback đi qua backend hiện có; hai thành viên AI sở hữu mô hình, prompt và chất lượng câu hỏi. App không chứa OpenAI key.

Khi `canRelease=true` (từ xác minh hoặc admin), người gửi vẫn phải nhập PIN và API kiểm lại version, hạn giữ, người nhận, số dư. Không biến quyền xác nhận thành thông báo thành công. Không bịa thời gian hết quyền admin vì DTO của người gửi chưa có trường đó.

Khi đã quá hạn nhưng worker chưa ghi EXPIRED, app nói rõ hạn đã qua và không cho release; người gửi vẫn có thể huỷ lệnh HELD theo API. CANCELLED / EXPIRED không mở lại được. Không có nút gửi yêu cầu xem xét.

## Tín hiệu

Chỉ gửi loại sự kiện, thời gian và số đếm theo P13. Batch không có PIN, nội dung ô nhập hay clipboard. Nút dán chỉ đọc clipboard khi người dùng chủ động bấm. App đọc JSON của phản hồi 202 để nhận `accepted` / `risk`; `UNKNOWN` không có nghĩa là an toàn.

Module Expo cục bộ (`modules/call-observer`) quan sát trạng thái cuộc gọi do hệ điều hành cung cấp: Android dùng phone state với quyền `READ_PHONE_STATE` (xin sau khi người dùng đồng ý), audio mode là tín hiệu bổ sung; iOS dùng CallKit. Không thu âm, không đọc số gọi, call log hay danh bạ. Từ chối quyền, lỗi hoặc không hỗ trợ đều là `unknown`; không đảm bảo phát hiện mọi cuộc gọi VoIP.

Hành vi, chuyển app và `call_active` là dữ kiện hỗ trợ, không phải kết luận lừa đảo; server quyết định giao dịch.

## Lịch sử và thông báo

Lịch sử lấy các trang cursor từ API. Bộ lọc chuyển / nhận áp dụng trên các trang đã tải; nếu còn trang tiếp thì không kết luận là không có giao dịch. Chỉ giao dịch đã hoàn tất mới có dấu +/−; lệnh đang giữ, đã huỷ hay hết hạn hiện số tiền không dấu vì tiền chưa đi. Người nhận chỉ thấy giao dịch incoming đã RELEASED.

Push giao dịch mang `transferId` (UUID) trong data. Trên Android, backend gửi tin chỉ có `data` và app tự hiển thị (kể cả khi app đã tắt, qua trình xử lý nền của Firebase), nên bấm thông báo luôn mở được đúng giao dịch. Bấm dòng tóm tắt của một nhóm thông báo đang thu gọn chỉ mở app; mở rộng nhóm rồi bấm từng thông báo để vào giao dịch. App chỉ chuyển tới giao dịch có UUID hợp lệ, và chỉ sau khi qua các cổng đăng nhập / username / PIN. Trang đích luôn gọi API để kiểm chủ sở hữu; không tin URL hay trạng thái do payload đưa vào.

## Build và kiểm tra

Dùng dev build hoặc bản release, không dùng Expo Go. Trong `apps/mobile` chạy `npm test` và `npm run typecheck`; Android dùng cấu hình build hiện có cùng module Expo cục bộ. iOS native cần macOS / Xcode hoặc dịch vụ build đã cấu hình; test TypeScript không phải là kiểm chứng iOS.

Part 17 không sửa model / ai-service. P18 (chat người với người) và P19 (chat với trợ lý) là các phần tiếp theo.
