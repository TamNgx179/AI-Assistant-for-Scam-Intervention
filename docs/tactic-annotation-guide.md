# Hướng dẫn gán nhãn chiến thuật thao túng (tactic labels)

Dùng cho dữ liệu huấn luyện và đánh giá mô hình chiến thuật (`training/tactics/`). Cùng 8 nhãn với bộ gắn nhãn L4 (`ai_service/llm_tagger.py`) để so sánh được luật, LLM và mô hình tinh chỉnh trên cùng một thước đo.

## Đơn vị gán nhãn

- **Một tin nhắn** do người gửi viết (người có thể là kẻ gian, hoặc người bình thường). Không gán nhãn cho câu trả lời của người được bảo vệ.
- Có thể có **0 đến 8 nhãn**. Phần lớn tin nhắn bình thường có 0 nhãn.
- Chỉ dựa vào **chính tin nhắn đó**. Không đoán từ ngữ cảnh không có trong câu.
- Văn bản đã che: số ≥ 9 chữ số là `[SO]`, email là `[EMAIL]`, link chỉ còn `[LINK tên-miền]`.

## Quy tắc chung

1. **Gán nhãn khi tin nhắn _dùng_ chiến thuật, không phải khi nó _nói về_ chiến thuật.** "Đừng bao giờ đọc OTP cho ai" là lời cảnh báo: không có `credential_request`. "Có kẻ giả danh công an gọi điện" là kể chuyện: không có `authority`.
2. **Không phân biệt lừa hay không.** Người mẹ nhắn "con chuyển tiền học gấp nhé" có `money_request` và `urgency`. Mô hình chỉ học chiến thuật; việc quyết định có phải lừa đảo là của lớp trộn.
3. **Không gán khi chỉ là thông tin.** "Hạn đóng tiền điện ngày 25" không phải `urgency`. "Lãi suất tiết kiệm 5%/năm" không phải `reward`.
4. Khi phân vân giữa có và không, chọn **không**, và ghi lý do vào cột ghi chú nếu có.

## 8 nhãn

| Nhãn | Định nghĩa | Có | Không |
| --- | --- | --- | --- |
| `urgency` | Ép thời gian: đòi làm ngay, đặt hạn chót ngắn, "chỉ còn", "kẻo mất" | "Chuyển trong 10 phút nữa", "chỉ còn suất cuối", "làm liền đi em" | "Hạn đóng học phí ngày 30" (thông tin); "tối nay ăn gì?" |
| `authority` | Tự xưng hoặc mượn danh người/cơ quan có thẩm quyền để được nghe theo: công an, toà án, ngân hàng, thuế, điện lực, nhân viên hỗ trợ, sếp, "thầy" đầu tư | "Tôi là cán bộ công an quận", "bên em là ngân hàng", "anh Hùng giám đốc nhờ" | "Công an phường nhắc khoá cửa" khi không đòi gì và chỉ là thông báo chung; kể chuyện về công an |
| `threat` | Doạ hậu quả xấu nếu không làm theo: khoá tài khoản, bị bắt, bị phạt, mất tiền, bêu riếu | "Tài khoản sẽ bị khoá", "sẽ bị khởi tố", "gửi thông báo tới danh bạ" | Thông báo trung tính ("ngày mai cắt điện để sửa đường dây") |
| `secrecy` | Đòi giữ bí mật hoặc cắt liên lạc với người khác: đừng nói với ai, đừng gọi lại, không được tắt máy, đừng hỏi ngân hàng | "Đừng cho bố biết", "không được cúp máy", "đừng hỏi ai"; cả "bí mật nhé, quà sinh nhật cho mẹ" (vô hại nhưng vẫn là đòi giữ bí mật, theo quy tắc 2) | "Chuyện này mình kể riêng bạn thôi" khi không đòi người đọc giấu ai; "nhớ khoá cửa" |
| `reward` | Hứa lợi ích để dụ: trúng thưởng, quà, hoa hồng, lãi cao, việc nhẹ lương cao, hoàn tiền | "Trúng iPhone", "hoa hồng 20%", "lãi 5% mỗi ngày", "nhận 500k mỗi ngày tại nhà" | Voucher, khuyến mãi có điều kiện rõ của cửa hàng thật khi không đòi gì: gán `reward` nếu tin nhắn dùng lợi ích để dụ làm gì đó, không gán nếu chỉ thông báo |
| `money_request` | Đòi người đọc chuyển, nạp, đóng, cọc, ứng tiền hoặc mua thẻ cào | "Chuyển giúp em 5 triệu", "nộp phí 200k", "đặt cọc giữ chỗ", "mua giúp thẻ cào" | "Mình vừa chuyển cho bạn rồi" (đã chuyển, không đòi); "giá 200k" (báo giá) |
| `credential_request` | Đòi mã OTP, mật khẩu, mã PIN, số thẻ, CVV, ảnh CCCD, cụm từ khôi phục ví, hoặc đăng nhập vào link | "Đọc mã OTP cho em", "gửi ảnh CCCD hai mặt", "đăng nhập vào link để xác minh" | Tin nhắn ngân hàng gửi mã kèm "không chia sẻ cho ai" |
| `app_install` | Đòi cài ứng dụng, cấp quyền, chia sẻ màn hình hoặc điều khiển máy từ xa | "Tải app này về", "cài AnyDesk", "chia sẻ màn hình cho em" | "Cập nhật app ngân hàng trên cửa hàng chính thức" do người thân nhắc |

## Trường hợp khó

- **Nhiều nhãn cùng lúc là bình thường:** "Tôi là công an (authority), chuyển ngay (urgency, money_request) vào tài khoản an toàn, không được nói với ai (secrecy)".
- **"Bấm link để nhận thưởng"**: `reward`; thêm `credential_request` chỉ khi có đòi đăng nhập, nhập mã, nhập mật khẩu hoặc thông tin.
- **"Kết bạn Zalo mới với mẹ, mẹ đổi số"**: không có nhãn nếu chỉ vậy. Nếu kèm "chuyển gấp cho mẹ" thì `money_request` và `urgency`.
- **"Làm theo hướng dẫn của tôi"**: không có nhãn riêng. Gán theo việc được yêu cầu (chuyển tiền, đọc mã, cài app).
- **Câu hỏi:** "Bạn đã nhận được mã OTP chưa?" không phải `credential_request` vì không đòi gửi mã. "Mã OTP là bao nhiêu?" thì có.

## Kiểm tra chất lượng

- Hai người gán độc lập trên cùng ít nhất 300 tin nhắn (`training/tactics/review_sample.csv`).
- Tính Cohen's κ cho từng nhãn bằng `python training/tactics/agreement.py`. Nhãn nào κ < 0,7 thì sửa hướng dẫn, gán lại, rồi mới tin vào F1 của nhãn đó.
- Bất đồng thì hai người thảo luận và ghi quyết định vào mục "Trường hợp khó" ở trên.
