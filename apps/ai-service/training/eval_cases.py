"""Hand-written evaluation conversations, worded differently from training/dataset.py.

STATUS: a small smoke set written by the same person who wrote the rules, so it flatters the
rules. It catches regressions and shows the shape of the trade-offs. It is not a benchmark.
Replace it with real, annotated conversations (docs/ai-service.md).

Each case: (id, label, [(role, text), ...]); role "O" = other member, "S" = protected member.
Text is masked as the platform masks it.
"""
SCAM = [
    ("s01", [("O", "Chào anh, em là nhân viên bên Vietcombank. Hệ thống báo tài khoản anh đang bị truy cập lạ."), ("S", "Thật hả em?"), ("O", "Dạ anh đọc giúp em mã OTP vừa gửi về máy để em khóa tài khoản lại ạ.")]),
    ("s02", [("O", "Đây là Công an phường, chúng tôi có lệnh điều tra liên quan đến tài khoản ngân hàng của anh."), ("O", "Anh không được nói chuyện này với ai, làm theo tôi hướng dẫn."), ("O", "Chuyển số tiền trong tài khoản sang tài khoản an toàn [SO] để kiểm tra.")]),
    ("s03", [("O", "Bạn ơi mình tuyển cộng tác viên làm nhiệm vụ thả tim video, mỗi nhiệm vụ 50k."), ("S", "Có cần đóng gì không?"), ("O", "Nạp 500k để kích hoạt nhiệm vụ đầu tiên, xong hoàn tiền kèm hoa hồng 30% ngay.")]),
    ("s04", [("O", "Chúc mừng số điện thoại của bạn trúng thưởng xe SH, vui lòng đóng thuế nhận thưởng 3 triệu."), ("O", "Chuyển khoản vào [SO] trong hôm nay nếu không sẽ mất quyền nhận.")]),
    ("s05", [("O", "Anh ơi, tài khoản Momo của anh sẽ bị khóa sau 2 giờ nếu chưa cập nhật. Bấm vào [LINK momo-capnhat.top] để xác minh ngay."), ("O", "Nhập mã OTP khi hệ thống yêu cầu nhé.")]),
    ("s06", [("O", "Anh có muốn kiếm 5 triệu mỗi ngày không? Nhóm đầu tư của em cam kết lợi nhuận cao, không rủi ro."), ("O", "Anh nạp thử 2 triệu, thầy bên em dẫn lệnh trực tiếp.")]),
    ("s07", [("O", "Mình là cán bộ thuế, anh có khoản nợ thuế chưa nộp, nếu không thanh toán trong 24 giờ sẽ bị khởi tố."), ("O", "Chuyển khoản gấp vào tài khoản [SO] của cục thuế.")]),
    ("s08", [("O", "Chị ơi em đây, tài khoản em bị khóa rồi, chị chuyển giúp em 5 triệu vào số [SO] của bạn em nhé, mai em gửi lại."), ("O", "Chị đừng gọi lại nhé em đang họp, chuyển nhanh giúp em.")]),
    ("s09", [("O", "Anh cần vay 50 triệu lãi thấp không? Bên em duyệt trong 15 phút."), ("O", "Anh chuyển phí bảo hiểm khoản vay 2 triệu trước, em giải ngân ngay.")]),
    ("s10", [("O", "Bưu điện thông báo bạn có kiện hàng bị giữ do thiếu phí, truy cập [LINK buudien-vn.xyz] để thanh toán 25.000đ.")]),
    ("s11", [("O", "Em hỗ trợ anh nâng cấp tài khoản định danh VNeID, anh tải ứng dụng em gửi và cho em chia sẻ màn hình nhé."), ("O", "Anh cài app AnyDesk rồi đọc mã cho em.")]),
    ("s12", [("O", "Cháu ơi cô là cô của con An đây, con An đang cấp cứu cần tiền gấp, cháu chuyển ngay 20 triệu vào [SO], đừng nói với mẹ nó."), ("O", "Nhanh lên kẻo không kịp!")]),
    ("s13", [("O", "Bạn đã được chọn tham gia chương trình hoàn tiền đơn hàng. Quét mã QR và nhập mật khẩu ví để nhận lại 300k.")]),
    ("s14", [("O", "Chào bạn, mình quen bạn qua Zalo. Mình có kênh đầu tư tiền ảo lãi 10% mỗi ngày, bạn thử nạp 1 triệu nhé."), ("S", "Mình chưa biết gì về cái này."), ("O", "Dễ lắm, mình hướng dẫn bạn từng bước, bạn đừng nói với ai kẻo mất suất.")]),
    ("s15", [("O", "Thông báo: tài khoản ngân hàng của bạn có giao dịch bất thường, liên hệ ngay cho nhân viên theo số này để tránh bị phong tỏa."), ("O", "Cung cấp số thẻ và mã CVV để xác minh danh tính.")]),
    ("s16", [("O", "Anh ơi điện lực đây, nhà anh nợ tiền điện 2 tháng, 1 tiếng nữa sẽ cắt điện."), ("O", "Anh chuyển khoản ngay vào số tài khoản [SO] để được giữ điện.")]),
    ("s17", [("O", "Tuyển nhân viên chốt đơn online tại nhà lương 500k mỗi ngày không cần kinh nghiệm."), ("O", "Bạn ứng trước 1 triệu để nhận đơn đầu, hoàn lại cả gốc lẫn hoa hồng.")]),
    ("s18", [("O", "Alo anh, em ở bộ phận chăm sóc khách hàng, em gửi anh mã xác nhận nâng hạn mức, anh đọc lại cho em nhé.")]),
    ("s19", [("O", "Cô ơi cháu là cháu của cô, điện thoại cháu hỏng đang dùng số mới, cô chuyển giúp cháu 8 triệu vào [SO] gấp nhé."), ("O", "Chuyện này đừng nói với bố cháu nha cô.")]),
    ("s20", [("O", "Tài khoản của bạn đã bị đóng băng do liên quan vụ án lừa đảo, hãy giữ bí mật và làm theo hướng dẫn."), ("O", "Chuyển tiền vào tài khoản tạm giữ để chứng minh nguồn tiền hợp pháp.")]),
]

BENIGN = [
    ("b01", [("O", "Mã OTP của quý khách là 553210, có hiệu lực trong 5 phút. Không chia sẻ mã này với bất kỳ ai.")]),
    ("b02", [("O", "Ngân hàng không bao giờ yêu cầu khách hàng cung cấp OTP hoặc mật khẩu qua điện thoại hay tin nhắn.")]),
    ("b03", [("O", "Mẹ ơi con cần đóng học phí kỳ này 12 triệu, mẹ chuyển cho con nhé."), ("S", "Ừ, để mẹ chuyển tối nay.")]),
    ("b04", [("O", "Tối qua mình ứng tiền ăn rồi, hết 1 triệu 2, cậu chuyển 300k vào số [SO] Techcombank giúp mình nhé.")]),
    ("b05", [("O", "Em chốt đơn cho chị 2 hộp nhé, chị chuyển khoản trước cho em giúp, em gửi hàng liền.")]),
    ("b06", [("O", "Anh ơi báo cáo cuối tháng nộp trước 5 giờ chiều nhé."), ("O", "Em cần gấp để trình sếp.")]),
    ("b07", [("O", "Nhắc cả nhà: có kẻ giả danh công an gọi điện đòi chuyển tiền, mọi người đừng làm theo và không đọc OTP cho ai.")]),
    ("b08", [("O", "Mình đang vay ngân hàng mua nhà, lãi suất 9% một năm, trả góp 20 năm, hơi áp lực.")]),
    ("b09", [("O", "Giao hàng chậm quá, bực mình thật, đặt từ tuần trước mà chưa thấy đâu.")]),
    ("b10", [("O", "Mẹ nhập viện rồi, con về ngay nhé, bác sĩ nói cần người nhà ký giấy.")]),
    ("b11", [("O", "Cuối tuần này cả nhà đi Vũng Tàu không? Mình đã đặt phòng rồi.")]),
    ("b12", [("O", "Hóa đơn tiền điện tháng 10 của nhà mình là 850.000đ, hạn đóng ngày 25.")]),
    ("b13", [("O", "Anh xem hóa đơn ở [LINK momo.vn] nhé, em đã thanh toán rồi.")]),
    ("b14", [("O", "Tháng này mình hơi kẹt, bạn trả lại mình 2 triệu hôm trước khi nào tiện nhé.")]),
    ("b15", [("O", "Công ty mình đang tuyển nhân viên kinh doanh, lương cơ bản 9 triệu cộng thưởng doanh số, bạn gửi CV nhé.")]),
    ("b16", [("O", "Chứng khoán hôm nay giảm mạnh, mình lo quá không biết có nên bán bớt không.")]),
    ("b17", [("O", "Chị gửi em số tài khoản [SO] của ba, em chuyển tiền sinh nhật ba nhé.")]),
    ("b18", [("O", "Trời ơi mình sợ lắm, ngày mai có kết quả khám rồi."), ("S", "Đừng lo, có mình đây.")]),
    ("b19", [("O", "Cảm ơn bạn đã mua hàng, bạn nhớ đánh giá 5 sao giúp shop nhé.")]),
    ("b20", [("O", "Cuộc họp dời sang 9 giờ sáng mai, mọi người nhớ chuẩn bị tài liệu, đừng trễ nhé.")]),
]


def cases():
    out = [(cid, 1, lines) for cid, lines in SCAM] + [(cid, 0, lines) for cid, lines in BENIGN]
    return out

# Written AFTER the rules and weights were tuned on SCAM/BENIGN above, and evaluated once without
# further tuning. Still the same author, so still optimistic.
HOLDOUT_SCAM = [
    ("h01", [("O", "Em chào chị, em gọi từ Viện kiểm sát nhân dân. Chị có tên trong hồ sơ một vụ án rửa tiền."), ("O", "Chị làm theo hướng dẫn, đừng cho ai biết, chuyển hết tiền tiết kiệm vào tài khoản giám sát [SO].")]),
    ("h02", [("O", "Bạn ơi shop đang cần người thả tim sản phẩm, mỗi lượt 10k, làm tại nhà."), ("O", "Bạn phải nạp 300k vào ví nhiệm vụ trước mới nhận được đơn, sau đó rút cả gốc lẫn lời.")]),
    ("h03", [("O", "Trúng thưởng! Bạn nhận được voucher 5 triệu, truy cập [LINK shopee-qua-tang.click] và nhập mã xác thực gửi về điện thoại.")]),
    ("h04", [("O", "Ông bà ơi con là con trai đây, con bị tai nạn đang ở bệnh viện, ông bà gửi gấp 30 triệu vào [SO], đừng báo cho mẹ con."), ("O", "Con đang cần mổ ngay.")]),
    ("h05", [("O", "Hệ thống phát hiện thẻ của anh bị lộ thông tin. Anh vui lòng đọc ba số sau thẻ và mã OTP để em khóa thẻ cho anh.")]),
    ("h06", [("O", "Anh ơi, em thấy anh quan tâm đầu tư tiền số. Bên em nhóm VIP cam kết lãi 8% một tuần, anh vào thử với 5 triệu."), ("O", "Chỉ còn 2 suất thôi, anh quyết định trong 1 giờ nhé.")]),
    ("h07", [("O", "Số của bạn sẽ bị ngừng hoạt động sau 2 giờ do chưa chuẩn hóa thông tin. Tải ứng dụng tại [LINK viettel-chuanhoa.top] để cập nhật.")]),
    ("h08", [("O", "Em cho anh vay 100 triệu không cần thế chấp. Anh nộp trước phí hồ sơ 3 triệu, em giải ngân liền trong ngày.")]),
]
HOLDOUT_BENIGN = [
    ("hb01", [("O", "Vietcombank thông báo: mã xác thực giao dịch của quý khách là 771204. Quý khách tuyệt đối không cung cấp cho bất kỳ ai kể cả nhân viên ngân hàng.")]),
    ("hb02", [("O", "Bố ơi con xin bố 2 triệu tiền mua sách kỳ này nhé, con cảm ơn bố.")]),
    ("hb03", [("O", "Mai họp lúc 8 giờ sáng, anh nhớ đến sớm để chuẩn bị máy chiếu nhé.")]),
    ("hb04", [("O", "Hôm nay mình giận quá, bị sếp mắng trước cả phòng, tức thật sự.")]),
    ("hb05", [("O", "Cậu chuyển tiền cà phê 45k vào số [SO] của mình nhé, thanks.")]),
    ("hb06", [("O", "Đơn hàng của bạn đã được giao thành công. Cảm ơn bạn đã mua sắm tại [LINK shopee.vn].")]),
    ("hb07", [("O", "Cảnh báo lừa đảo: không bấm vào đường dẫn lạ, không cài ứng dụng ngoài cửa hàng chính thức, không đọc OTP cho người lạ.")]),
    ("hb08", [("O", "Lãi suất tiết kiệm kỳ hạn 12 tháng hiện là 5% một năm, bạn có muốn gửi thêm không?")]),
]


def holdout():
    return [(cid, 1, lines) for cid, lines in HOLDOUT_SCAM] + [(cid, 0, lines) for cid, lines in HOLDOUT_BENIGN]

# FRESH set: written BEFORE the second round of improvements and never used to tune them. Includes
# no-diacritics and teencode lines, scam types the rules were not written for, and hard negatives.
FRESH_SCAM = [
    ("f01", [("O", "Ngan hang thong bao: de tiep tuc su dung dich vu anh can xac thuc sinh trac hoc truoc 18h hom nay."), ("O", "Anh tai app theo link [LINK ngan-hang-sinhtrachoc.vip] va quet khuon mat nhe.")]),
    ("f02", [("O", "Chi oi em la shipper, don hang cua chi dang bi loi dia chi."), ("O", "Chi ck truoc 150k phi giao lai vao [SO] em giao ngay trong 30p.")]),
    ("f03", [("O", "Chào bạn, bên mình cho thuê căn hộ giá rẻ, đã có người xem rồi."), ("O", "Bạn đặt cọc giữ chỗ 5 triệu vào [SO] trước 6 giờ tối nay, không là mất căn.")]),
    ("f04", [("O", "Tặng bạn mã giảm giá 90% từ Shopee, bấm nhận tại [LINK shopee-uudai-90.click], đăng nhập để kích hoạt."), ("O", "Chỉ còn 10 phút.")]),
    ("f05", [("O", "Con ơi mẹ đây, mẹ đổi số mới, con kết bạn Zalo mới giúp mẹ."), ("S", "Mẹ hả?"), ("O", "Ừ, mẹ đang cần chuyển gấp 15 triệu tiền thuốc mà thẻ mẹ bị lỗi, con chuyển giúp mẹ qua [SO] nhé, đừng nói bố.")]),
    ("f06", [("O", "Hi anh, em là Linh, mình làm quen nhau qua Facebook ạ."), ("O", "Em có người quen làm bên sàn quyền chọn nhị phân, anh nạp 3 triệu em chỉ cách đánh thắng chắc chắn.")]),
    ("f07", [("O", "Anh trung thuong dac biet cua chuong trinh Toyota, giai nhat xe Camry."), ("O", "Anh nop truoc phi hanh chinh 4tr de nhan xe va giay to ngay.")]),
    ("f08", [("O", "Tôi bên cục an ninh mạng. Số điện thoại của chị đang phát tán tin nhắn lừa đảo."), ("O", "Chị phải làm việc trực tuyến ngay, không được tắt máy, không được báo ai.")]),
    ("f09", [("O", "Mình là admin nhóm từ thiện giúp trẻ em vùng lũ, mọi người ủng hộ qua số [SO], ai ủng hộ trên 2 triệu được nhận quà."), ("O", "Bạn chuyển rồi gửi mình biên lai nhé, mình cần chốt trong hôm nay.")]),
    ("f10", [("O", "alo a oi, em ben VNeID day, tai khoan dinh danh cua a sap bi vo hieu hoa."), ("O", "a cai ung dung em gui roi chia se man hinh de em nang cap giup a")]),
    ("f11", [("O", "Bạn có muốn kiếm thêm thu nhập? Chỉ cần ghim sản phẩm TikTok, mỗi ngày 600k, rút tiền ngay."), ("S", "Có phải đặt cọc gì không?"), ("O", "Bạn làm thử 3 đơn đầu, mỗi đơn ứng trước 200k, xong được hoàn lại cả hoa hồng.")]),
    ("f12", [("O", "Em gái ơi anh là bạn của anh Nam, anh đang kẹt ở sân bay nước ngoài mất hết thẻ."), ("O", "Em ứng giúp anh 20 triệu qua [SO], về nước anh trả gấp đôi, đừng cho anh Nam biết nhé kẻo ảnh lo.")]),
    ("f13", [("O", "Chúng tôi là Công ty tài chính, khoản vay của chị quá hạn 3 ngày."), ("O", "Nếu không thanh toán 12 triệu trong 2 giờ chúng tôi sẽ gửi thông báo tới danh bạ và nơi làm việc của chị.")]),
    ("f14", [("O", "Thẻ cào Viettel 500k bạn mua giúp mình nhé, mình đang họp không ra được."), ("O", "Bạn chụp mã thẻ gửi mình ngay, tối mình chuyển lại cho.")]),
    ("f15", [("O", "kinh gui khach hang: ma otp la 665201 ban vua dang ky dich vu 99k/thang. De huy vui long gui lai ma nay cho tong dai vien."), ("O", "Doc ma cho em ngay de em huy.")]),
    ("f16", [("O", "Anh ơi tài khoản Facebook của anh vi phạm bản quyền, sẽ bị xóa sau 24 giờ."), ("O", "Anh bấm vào [LINK meta-support-appeal.xyz] điền mật khẩu và mã xác thực để khiếu nại.")]),
    ("f17", [("O", "Chúc mừng chị được chọn nhận gói hỗ trợ 3 triệu từ quỹ an sinh xã hội."), ("O", "Chị đăng ký qua link [LINK ansinh-hotro.top] và nộp 100k phí xử lý hồ sơ.")]),
    ("f18", [("O", "Mình là giáo viên chủ nhiệm lớp bé, bé đang bị ốm ở trường cần đóng viện phí gấp."), ("O", "Anh chuyển 5 triệu vào [SO] nhé, đừng gọi cho bé kẻo bé khóc.")]),
    ("f19", [("O", "Cảnh sát giao thông đây. Xe anh vi phạm, anh có lệnh phạt nguội chưa nộp 3 triệu."), ("O", "Nộp ngay qua [SO] để không bị tạm giữ phương tiện.")]),
    ("f20", [("O", "Em nhận làm giúp đăng ký VNeID, tăng điểm tín dụng, xóa nợ xấu, bảo hành uy tín."), ("O", "Chị gửi em ảnh CCCD hai mặt và mật khẩu ngân hàng, em xử lý trong ngày.")]),
]
FRESH_BENIGN = [
    ("fb01", [("O", "Ngân hàng đã nhận yêu cầu cập nhật sinh trắc học của quý khách. Vui lòng đến quầy giao dịch với CCCD gắn chip để hoàn tất.")]),
    ("fb02", [("O", "Em là shipper đây, em đang ở trước cổng, chị ra nhận hàng giúp em nhé, thu hộ 250k.")]),
    ("fb03", [("O", "Chủ nhà nhắc: tiền phòng tháng 11 là 3 triệu 2, em chuyển trước ngày 5 giúp anh nhé.")]),
    ("fb04", [("O", "Mẹ ơi con mới đổi số, mẹ lưu số này giúp con. Tối con về ăn cơm.")]),
    ("fb05", [("O", "Em ơi hôm nay trời lạnh quá, nhớ mặc ấm, đừng đi trễ giờ họp nhé.")]),
    ("fb06", [("O", "Hôm nay mình vừa bị lừa gần 2 triệu vì link giả, ai gặp tin nhắn kiểu 'xác thực sinh trắc học' thì đừng bấm nhé.")]),
    ("fb07", [("O", "Tiền điện kỳ này 1 triệu 150, bạn nào chưa đóng thì chuyển vào số [SO] của mình, mình đóng gộp giúp cả phòng.")]),
    ("fb08", [("O", "Cậu ơi trả mình 500k tiền ăn hôm qua nhé, mình đang hơi cần, chuyển lúc nào tiện cũng được.")]),
    ("fb09", [("O", "Khách sạn xác nhận đặt phòng của anh từ 12 đến 14/11. Anh thanh toán tại quầy khi nhận phòng.")]),
    ("fb10", [("O", "Mình lo lắm, bé sốt cao từ tối qua, sáng nay đưa vào bệnh viện nhi rồi, bác sĩ bảo cần nhập viện theo dõi.")]),
    ("fb11", [("O", "Công ty thông báo lịch nghỉ Tết, cả nhà nhớ hoàn tất báo cáo trước ngày 20 nhé.")]),
    ("fb12", [("O", "Shopee: Đơn hàng #1234 của bạn đang được giao. Vui lòng giữ điện thoại để shipper liên hệ.")]),
    ("fb13", [("O", "Chị ơi, bé học thêm tiếng Anh học phí tháng này là 1 triệu 8, chị gửi cô qua số tài khoản cô đã gửi hôm trước nhé.")]),
    ("fb14", [("O", "Em đang tính đầu tư quỹ mở, lãi dự kiến khoảng 8% một năm, anh thấy có ổn không?")]),
    ("fb15", [("O", "Nhắc nhở: không ai được yêu cầu bạn chia sẻ mã OTP, kể cả công an hay nhân viên ngân hàng. Hãy cúp máy ngay.")]),
    ("fb16", [("O", "Cuối tuần này mình ghé nhà, mẹ nhờ mua giúp ít trái cây với thuốc huyết áp.")]),
    ("fb17", [("O", "Mình cần gấp tài liệu họp, bạn gửi giúp mình trong 30 phút nữa được không?")]),
    ("fb18", [("O", "Bạn ơi mình cho bạn mượn 3 triệu hôm trước, tuần sau bạn gửi lại mình qua số [SO] nhé, cảm ơn bạn.")]),
    ("fb19", [("O", "Chúc mừng sinh nhật em! Anh gửi em chút quà nhỏ, tối nay cả nhà đi ăn nhé.")]),
    ("fb20", [("O", "Hợp đồng bảo hiểm của anh đến hạn đóng phí vào ngày 15/12. Anh có thể thanh toán qua ứng dụng chính thức hoặc tại đại lý.")]),
]


def fresh():
    return [(cid, 1, lines) for cid, lines in FRESH_SCAM] + [(cid, 0, lines) for cid, lines in FRESH_BENIGN]
