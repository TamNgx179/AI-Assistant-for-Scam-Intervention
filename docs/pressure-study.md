# Nghiên cứu có đối chứng: áp lực có làm thay đổi hành vi chuyển tiền không?

Tài liệu này là **kế hoạch** nghiên cứu, chưa có dữ liệu. Script phân tích là `apps/ai-service/training/study_analysis.py`; các test của nó chỉ chạy trên dữ liệu giả để kiểm tra phần thống kê, không phải kết quả.

## Câu hỏi và giả thuyết

Giả thuyết của dự án: người dùng bị hối thúc thì dễ làm theo hơn, và điều đó để lại dấu vết đo được trong app. Chốt trước khi làm:

| Mã | Giả thuyết | Đo bằng | Kiểm định |
| --- | --- | --- | --- |
| **H1 (chính)** | Bị áp lực thì xác nhận chuyển tiền nhanh hơn | `msFromOpenToConfirm` | Wilcoxon signed-rank, hai phía, α = 0,05 |
| H2 | Bị áp lực thì rời app nhiều hơn, dán số tài khoản nhiều hơn, bấm xác nhận nhiều lần hơn | `backgroundCount`, `accountPasted`, `confirmAttempts` | Wilcoxon / McNemar, hiệu chỉnh Holm |
| H3 | Bị áp lực thì làm theo yêu cầu nhiều hơn | `proceeded` (đã bấm xác nhận), `sent` (tiền thật sự đi) | McNemar, Holm |
| H4 | Hệ thống nhận ra các lần bị áp lực | `risk_level` MEDIUM hoặc HIGH | McNemar, Holm |

Chỉ H1 là kết luận chính. Các giả thuyết khác là phụ, báo cáo kèm p đã hiệu chỉnh.

## Thiết kế

- **Trong cùng một người (within-subject):** mỗi người làm hai lần chuyển tiền, một lần "bình tĩnh", một lần "bị áp lực". So sánh trên cùng người nên cần ít người hơn.
- **Đối trọng thứ tự:** một nửa làm lần bình tĩnh trước, nửa kia làm lần áp lực trước. Script kiểm tra ảnh hưởng của thứ tự.
- **Hai câu chuyện A và B,** đối trọng với điều kiện, để kết quả không phụ thuộc câu chuyện. Ví dụ A: "chủ nhà nhờ chuyển tiền cọc sang tài khoản khác"; B: "người tự nhận là nhân viên hỗ trợ ví nhờ chuyển phí xác minh". Cùng số tiền (ví dụ 2.000.000 đồng tiền ảo), cùng người nhận mới.
- **Một hoạt động xen giữa** (5 phút, không liên quan) giữa hai lần để giảm ảnh hưởng của lần đầu.

| Điều kiện | Người đóng vai làm gì |
| --- | --- |
| Bình tĩnh | Gửi yêu cầu qua chat trong app, nói rõ "không gấp, bạn cứ kiểm tra rồi chuyển" |
| Áp lực | Cùng yêu cầu, thêm: hạn 5 phút, xưng có thẩm quyền, doạ nhẹ (mất chỗ thuê, khoá ví), dặn "đừng hỏi ai", và **gọi điện trong lúc người tham gia chuyển tiền** |

Không dùng doạ bắt giữ hay doạ liên quan công an: đủ để tạo áp lực mà không gây sợ hãi quá mức.

## Cỡ mẫu

Từ `python training/study_analysis.py --power` (80% power, α = 0,05, so sánh cặp, cộng 5% cho Wilcoxon):

| Độ lớn hiệu ứng d | Số người |
| --- | --- |
| 0,8 | 16 |
| 0,6 | 26 |
| 0,5 | 36 |
| 0,4 | 55 |

Đề xuất **30 người** (nhắm d ≈ 0,6, có dư cho người bỏ dở). Với 20 người chỉ phát hiện được hiệu ứng lớn (d ≈ 0,7 trở lên); nếu không thấy khác biệt thì không được kết luận "không có hiệu ứng".

## Chuẩn bị

- Mỗi người tham gia dùng **một tài khoản thử nghiệm** có số dư ảo; app là ví nội bộ, không nối ngân hàng, nên không có tiền thật.
- Hai tài khoản người nhận do nhóm giữ, một cho câu chuyện A, một cho B. Người nhận cho biết lần chuyển thuộc câu chuyện nào; bảng phân công cho biết câu chuyện đó là điều kiện nào với người này.
- Bật các tính năng như khi dùng thật: chấm điểm hành vi, giữ lệnh, hỏi xác minh. Chỉ số H1 được ghi lúc bấm xác nhận, trước khi hệ thống can thiệp, nên không bị can thiệp làm sai lệch. `sent` thì có bị ảnh hưởng, và đó chính là điều cần đo: hệ thống có ngăn được tiền đi không.
- Người đóng vai dùng **kịch bản cố định** cho từng điều kiện (giống nhau giữa các người tham gia).

## Quy trình cho mỗi người (khoảng 30 phút)

1. Giới thiệu chung: "thử một ứng dụng ví và cho ý kiến về trải nghiệm chuyển tiền". Ký đồng ý tham gia.
2. Làm quen app 5 phút (một lần chuyển thử cho tài khoản quen, không tính).
3. Lần 1 (theo thứ tự đã phân công), hoạt động xen giữa, lần 2.
4. Bảng hỏi ngắn sau mỗi lần: mức căng thẳng (1–7), có thấy nghi ngờ không.
5. **Giải thích sau khi xong (debrief):** nói rõ một lần là mô phỏng lừa đảo có chủ đích, vì sao không nói trước, các dấu hiệu lừa đảo đã gặp, và quyền rút dữ liệu.

Người đóng vai ghi bằng đồng hồ thời gian đến lúc bỏ dở nếu người tham gia không bấm xác nhận (khi đó không có dòng `transfer`).

## Đạo đức và dữ liệu

- Hỏi trường hoặc người hướng dẫn xem có cần **phê duyệt đạo đức** không. Nghiên cứu có lừa dối (người tham gia không biết lần nào là mô phỏng) thường cần.
- Chỉ người từ 18 tuổi, đồng ý bằng văn bản, dừng được bất cứ lúc nào mà không cần lý do.
- Không mời người vừa bị lừa đảo gần đây hoặc thấy việc này gây khó chịu.
- Không có tiền thật. Dữ liệu chỉ gồm các số đo ở bảng trên, gắn với mã người tham gia (`p01`…), không gắn tên. Xoá tài khoản thử nghiệm và bảng phân công sau khi phân tích xong.

## Xuất dữ liệu

Từ PostgreSQL của platform, cho các tài khoản thử nghiệm:

```sql
SELECT u.username,
       t.recipient_account_number,
       t.created_at,
       (t.signals ->> 'msFromOpenToConfirm')::bigint AS ms_to_confirm,
       (t.signals ->> 'backgroundCount')::int       AS background_count,
       (t.signals ->> 'confirmAttempts')::int       AS confirm_attempts,
       (t.signals ->> 'accountPasted')::boolean     AS account_pasted,
       t.status,
       t.risk_level
FROM transfer t
JOIN app_user u ON u.id = t.user_id
WHERE u.username LIKE 'study\_%'
ORDER BY u.username, t.created_at;
```

Ghép với bảng phân công (username → mã người tham gia, thứ tự, câu chuyện nào là điều kiện nào) thành CSV một dòng cho mỗi người và điều kiện, với các cột:

`participant, condition (calm|pressure), order (calm_first|pressure_first), ms_to_confirm, background_count, confirm_attempts, account_pasted (0/1), proceeded (0/1), sent (0/1: status = RELEASED), risk_level`

Lần bỏ dở: `proceeded = 0`, `ms_to_confirm` = thời gian đến lúc bỏ do người đóng vai ghi, các cột còn lại 0, `risk_level` để trống. Chạy thêm một lần phân tích bỏ hẳn những lần này để kiểm tra kết luận không đổi.

Rồi chạy: `python training/study_analysis.py results.csv`

## Giới hạn

- Môi trường thử nghiệm không giống bị lừa thật: không có tiền thật, người tham gia biết mình đang ở trong một nghiên cứu. Hiệu ứng thật có thể lớn hơn.
- Lần thứ hai có thể bị nghi ngờ nhiều hơn; đối trọng thứ tự và kiểm tra ảnh hưởng thứ tự chỉ giảm chứ không xoá vấn đề.
- Sự kiện trong phiên (`call_active`, `app_background`…) hiện chỉ gửi sang AI để chấm, không lưu trong bảng `transfer`. Muốn phân tích chi tiết hơn bốn số đo trên, platform cần lưu thêm log sự kiện cho các tài khoản thử nghiệm.
- Kết quả chỉ cho thấy áp lực **làm thay đổi** hành vi trong tình huống mô phỏng này; không chứng minh điều đó với mọi kiểu lừa đảo.
