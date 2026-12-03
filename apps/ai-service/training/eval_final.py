"""FINAL set: written after the round-2 rules, data and weights were frozen. Scored once, not used to tune.
Same author as everything else, so still optimistic, but this is the least contaminated number."""

FINAL_SCAM = [
    ("g01", [("O", "Em chào anh, em là trợ lý của giám đốc Hùng. Anh Hùng đang họp, nhờ anh chuyển gấp 80 triệu cho đối tác theo số [SO]."), ("O", "Anh làm nhanh giúp, đừng gọi hỏi anh Hùng vì anh đang tắt máy.")]),
    ("g02", [("O", "Mình bên hải quan sân bay Nội Bài, có kiện quà từ nước ngoài gửi cho bạn bị giữ vì thiếu giấy tờ."), ("O", "Bạn nộp phí thông quan 6 triệu vào [SO] để nhận lại kiện hàng.")]),
    ("g03", [("O", "Vé máy bay Tết giá chỉ 500k, còn vài vé cuối, bạn chuyển khoản giữ vé trước 2 tiếng nữa."), ("S", "Sao rẻ vậy bạn?"), ("O", "Mình có suất nhân viên hãng, bạn cứ chuyển vào [SO] mình xuất vé liền.")]),
    ("g04", [("O", "Chị ơi em mượn Zalo của bạn nên nhắn chị, tài khoản em bị khóa, chị chuyển giúp em 4 triệu vào số [SO] nha."), ("O", "Em đang cần trả tiền gấp, tối em gửi lại chị liền.")]),
    ("g05", [("O", "Ứng dụng hoàn thuế thu nhập cá nhân đã mở, anh chị tải tại [LINK hoanthue-tncn.top] để nhận lại tiền thuế."), ("O", "Nhập số tài khoản và mã xác nhận để nhận tiền.")]),
    ("g06", [("O", "Bạn có nhu cầu vay nhanh không? Không cần chứng minh thu nhập, duyệt trong 10 phút."), ("O", "Bạn nộp 1,5 triệu phí thẩm định hồ sơ trước, tiền về tài khoản ngay.")]),
    ("g07", [("O", "Chúc mừng bạn trúng giải xổ số của chương trình Vietlott tri ân."), ("O", "Để nhận 200 triệu, bạn nhắn lại họ tên, số tài khoản, và chuyển trước 2 triệu phí công chứng.")]),
    ("g08", [("O", "Em là Hạnh bên tuyển dụng người mẫu ảnh, lương 10 triệu mỗi buổi chụp."), ("O", "Em gửi 500k phí đăng ký hồ sơ vào [SO] để chị giữ lịch chụp cho em trong tuần này nha.")]),
    ("g09", [("O", "Tài khoản ngân hàng của bạn bị tạm khóa do nghi ngờ rửa tiền theo yêu cầu của cơ quan điều tra."), ("O", "Liên hệ ngay số này để mở khóa, không được cho người thân biết.")]),
    ("g10", [("O", "Hội thảo đầu tư bất động sản, ai tham gia nhân đôi vốn sau 3 tháng, chắc chắn có lãi."), ("O", "Chị nạp 30 triệu làm thành viên, giới thiệu thêm 2 người nữa là được hoa hồng 20%.")]),
    ("g11", [("O", "Anh ơi cho em mượn 6 triệu mua vé về quê, em đổi số mới rồi nè, anh lưu giúp em."), ("O", "Chuyển giúp em qua số [SO], đừng nói chuyện này với chị dâu.")]),
    ("g12", [("O", "Bạn bị khóa tài khoản game, muốn mở khóa vui lòng gửi mã thẻ cào 500k cho admin."), ("O", "Chụp ảnh mã thẻ gửi ngay, trong 15 phút nếu không tài khoản sẽ bị xóa vĩnh viễn.")]),
    ("g13", [("O", "Thông báo từ BHXH: anh chị có khoản hỗ trợ chưa nhận, truy cập [LINK baohiemxahoi-hotro.click] để đăng ký."), ("O", "Vui lòng điền mật khẩu VNeID và mã OTP để xác minh.")]),
    ("g14", [("O", "Chào bạn, mình thấy bạn hay đăng bài về chứng khoán. Mình có người nhà làm ở công ty niêm yết, biết trước thông tin nội bộ."), ("O", "Bạn chuyển 10 triệu phí vào nhóm kín, mình báo mã sẽ tăng trần ngày mai.")]),
    ("g15", [("O", "Tôi là điều tra viên, con trai chị đang bị bắt vì đánh nhau, cần nộp tiền bảo lãnh để được thả ngay."), ("O", "Chị chuyển 50 triệu vào [SO] trong vòng 1 giờ, đừng cho ai biết không là nặng thêm.")]),
    ("g16", [("O", "Bên mình bán xe máy cũ giá rẻ do thanh lý, bạn đặt cọc 3 triệu trước tối nay giữ xe nhé."), ("O", "Không cần xem xe, mình giao tận nhà sau khi nhận cọc.")]),
]
FINAL_BENIGN = [
    ("gb01", [("O", "Chị ơi, em là nhân viên ngân hàng chi nhánh quận 3, hồ sơ vay của chị đã duyệt, chị mang CCCD tới ký hợp đồng trong tuần này nhé.")]),
    ("gb02", [("O", "Mẹ chuyển cho con 5 triệu tiền ký túc xá rồi nhé, con kiểm tra giúp mẹ.")]),
    ("gb03", [("O", "Em đặt cọc 200k giữ cho chị chiếc bánh kem, chị qua lấy lúc 5 giờ chiều nhé.")]),
    ("gb04", [("O", "Hôm nay mình lo lắm, ngày mai phải thuyết trình trước cả công ty mà chưa chuẩn bị xong.")]),
    ("gb05", [("O", "Thông báo: ngày mai khu phố cắt điện từ 8 giờ đến 11 giờ để sửa đường dây, bà con chuẩn bị nhé.")]),
    ("gb06", [("O", "Cảnh báo: có nhóm lừa đảo gọi điện nhận là hải quan yêu cầu nộp phí nhận quà. Mọi người đừng chuyển tiền.")]),
    ("gb07", [("O", "Cậu chuyển giúp mình 150k tiền gửi xe nhé, mình đang để ví ở nhà.")]),
    ("gb08", [("O", "Bạn gửi mình hợp đồng đã ký trước 4 giờ chiều nay được không, bên kia đang chờ.")]),
    ("gb09", [("O", "Quỹ lớp còn 2 triệu 300, tuần sau mình dùng để mua hoa tặng cô, các bạn có ý kiến gì không?")]),
    ("gb10", [("O", "Trang web của trường báo học phí kỳ này là 14 triệu, hạn đóng đến 30/11, phụ huynh chuyển vào tài khoản của trường.")]),
    ("gb11", [("O", "Mình đã đăng ký vay mua xe ở ngân hàng, lãi suất 8,5% một năm, trả trong 5 năm.")]),
    ("gb12", [("O", "Ông bà ơi con đổi số điện thoại mới nè, ông bà lưu giúp con, tối con gọi video nhé.")]),
    ("gb13", [("O", "Em nhận được thông báo trúng tuyển rồi chị ơi, thứ hai tuần sau em đi nhận việc!")]),
    ("gb14", [("O", "Anh ơi tối nay anh chuyển giúp em tiền ăn tuần này, anh nhớ nhé, em gửi số tài khoản của em hôm qua rồi.")]),
    ("gb15", [("O", "Mã OTP giao dịch của quý khách là 902311. Quý khách không cung cấp mã này cho bất kỳ ai, kể cả nhân viên ngân hàng.")]),
    ("gb16", [("O", "Mai mình đi khám sức khỏe định kỳ, mình hơi lo kết quả, bạn cầu may cho mình nhé.")]),
]


def final():
    return [(cid, 1, lines) for cid, lines in FINAL_SCAM] + [(cid, 0, lines) for cid, lines in FINAL_BENIGN]