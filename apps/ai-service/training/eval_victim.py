"""Hand-written Vietnamese evaluation set: victim-side replies in scam vs. normal chats.

Written by an independent agent that did NOT see the detection rules, regexes,
keyword lists or other evaluation sets. All labels (scam = 1, benign = 0) are the
author's own judgement.

"S" = the protected user (potential victim), "O" = the other chat member.
Text is written already masked: 9+ digit numbers appear as [SO], links as
[LINK host.tld].

Contents:
  VICTIM_SCAM / VICTIM_BENIGN      lists of (id, [(role, text), ...])
  CONVERSE_COERCED / CONVERSE_GENUINE  lists of (id, [(question, answer), ...])
"""

# ---------------------------------------------------------------------------
# 1. Scam conversations
# ---------------------------------------------------------------------------
VICTIM_SCAM = [
    ("v01", [
        ("O", "Chào chị, tôi là cán bộ điều tra Công an quận. Số CCCD của chị đang liên quan đến một vụ rửa tiền."),
        ("S", "Dạ? Em có làm gì đâu anh, em sợ quá"),
        ("O", "Chị bình tĩnh. Không được nói với ai, kể cả gia đình, để đảm bảo bí mật điều tra. Chị chuyển tiền vào tài khoản giám sát để xác minh."),
        ("S", "Dạ em đang nghe máy với anh công an đây, giờ em phải làm sao ạ"),
        ("O", "Chị chuyển 45 triệu vào [SO] ngay hôm nay."),
        ("S", "Dạ em chuyển ngay, anh đừng bắt em nha"),
    ]),
    ("v02", [
        ("O", "Kính chào quý khách, Vietcombank thông báo tài khoản của quý khách sẽ bị tạm khóa do chưa cập nhật thông tin sinh trắc học. Vui lòng truy cập [LINK vcb-hotro.top] để cập nhật."),
        ("S", "Sao lại bị khóa vậy ạ? Mình mới cập nhật hồi tháng trước mà"),
        ("O", "Dạ hệ thống ngân hàng vừa nâng cấp, quý khách cập nhật trước 17h hôm nay để tránh gián đoạn ạ."),
        ("S", "Mình ko hiểu lắm, vào link xong làm gì tiếp ạ"),
        ("O", "Quý khách đăng nhập và nhập mã xác thực gửi về điện thoại là xong ạ."),
        ("S", "ok để mình thử"),
    ]),
    ("v03", [
        ("O", "Ê Linh, tao đây. Cho tao mượn 3tr chuyển gấp nha, tao đang kẹt"),
        ("S", "Sao nay nhắn bằng acc này, acc cũ đâu"),
        ("O", "Acc cũ bị khóa rồi. Chuyển giúp tao đi, tối tao trả"),
        ("S", "Mày gọi voice cho tao nghe thử coi"),
        ("O", "Tao đang họp ko nghe được, chuyển nhanh giùm tao đi mà"),
        ("S", "Thôi để tao gọi số cũ hỏi lại đã"),
    ]),
    ("v04", [
        ("O", "Chào bạn, bên mình tuyển cộng tác viên làm nhiệm vụ like video, hoa hồng 300k-1tr/ngày, làm tại nhà."),
        ("S", "dạ em làm dc ko ạ, em là sinh viên"),
        ("O", "Được bạn nhé. Bạn nạp 200k để kích hoạt tài khoản nhiệm vụ, xong hoàn lại kèm hoa hồng ngay."),
        ("S", "dạ em chuyển ngay"),
        ("O", "Nhiệm vụ 2 cần nạp 1 triệu, sẽ hoàn 1tr5 sau 10 phút."),
        ("S", "ok em làm liền, chờ em xíu"),
        ("O", "Nhanh lên bạn, nhiệm vụ sắp hết hạn."),
        ("S", "dạ em gửi rồi nè"),
    ]),
    ("v05", [
        ("O", "Anh ơi nhóm bên em hướng dẫn đầu tư sàn quốc tế, lợi nhuận 5%/tuần, có chuyên gia dẫn lệnh."),
        ("S", "Nghe giống lừa đảo quá, có đảm bảo vốn ko"),
        ("O", "Dạ bên em có giấy phép, nhiều anh chị đã rút tiền về rồi. Anh thử nạp 5 triệu trước, rút lại bất cứ lúc nào."),
        ("S", "Để anh tìm hiểu thêm đã"),
        ("O", "Suất ưu đãi chỉ còn hôm nay thôi anh, mai lên mức phí cao hơn."),
        ("S", "Thôi anh ko tham gia đâu"),
    ]),
    ("v06", [
        ("O", "Bên giao hàng thông báo: đơn hàng của anh chị đang giữ tại kho do địa chỉ chưa đầy đủ. Phí giao lại 25.000đ, truy cập [LINK ghn-xacnhan.vip] để thanh toán."),
        ("S", "Mình có đặt hàng gì đâu nhỉ?"),
        ("O", "Dạ đơn của người gửi tên Hà, anh chị vui lòng thanh toán để được giao lại ạ."),
        ("S", "Hà nào mình ko biết. Mà sao phải trả phí trước"),
        ("O", "Dạ đây là phí giữ kho ạ, quá hạn đơn sẽ bị hoàn."),
        ("S", "Vậy mình bấm vô link rồi làm sao ạ"),
    ]),
    ("v07", [
        ("O", "Phòng trọ còn trống nha bạn, 2tr8/tháng, gần UIT, full nội thất. Bạn cọc 1 triệu giữ phòng giúp mình, vì nhiều người đang hỏi."),
        ("S", "Mình xem phòng trước dc ko ạ"),
        ("O", "Mình đang ở Đà Nẵng, chủ nhà nhờ mình cho thuê hộ. Bạn cọc trước rồi mình gửi chìa khóa qua bưu điện."),
        ("S", "Hơi lạ nhỉ.. ko xem phòng mà cọc"),
        ("O", "Bạn ko cọc là bạn khác lấy mất đó. Chốt giúp mình nha."),
        ("S", "Vậy thôi mình tìm chỗ khác nha"),
    ]),
    ("v08", [
        ("O", "Chúc mừng! Số điện thoại của bạn trúng thưởng xe máy SH trong chương trình tri ân khách hàng. Để nhận giải, bạn đóng phí thuế 2.500.000đ."),
        ("S", "Thật hả anh? Em có tham gia gì đâu mà trúng"),
        ("O", "Hệ thống chọn ngẫu nhiên thuê bao. Bạn chuyển phí vào [SO] trong hôm nay."),
        ("S", "Dạ em ko hiểu, sao phải đóng thuế trước vậy anh"),
        ("O", "Quy định nhà nước ạ. Sau khi nộp sẽ có người giao xe tận nhà."),
        ("S", "Hay là mình ko lấy cũng dc ha anh, em hơi lo"),
    ]),
    ("v09", [
        ("O", "Em chào anh, hồ sơ vay 30 triệu của anh đã được duyệt. Anh chuyển phí bảo hiểm khoản vay 3 triệu để giải ngân ạ."),
        ("S", "dạ vâng, em chuyển liền, em đang cần tiền gấp lắm"),
        ("O", "Anh chuyển vào [SO] tên Nguyễn Văn Tùng nhé."),
        ("S", "chuyển rồi nha em, bao giờ tiền về"),
        ("O", "Dạ do sai nội dung chuyển khoản, anh cần chuyển thêm 5 triệu phí xác minh để hoàn lại ạ."),
        ("S", "Trời, sao giờ lại thêm nữa... em hết tiền rồi"),
    ]),
    ("v10", [
        ("O", "Anh sắp về VN rồi em, nhưng hải quan giữ quà anh gửi em. Em đóng giúp anh phí 20 triệu, về anh gửi lại."),
        ("S", "Anh ơi em ko có nhiều vậy đâu"),
        ("O", "Em yêu anh ko? Anh tin mỗi em thôi. Chuyện này đừng nói ai nha, người ta sẽ ghen tị."),
        ("S", "Em thương anh mà.. nhưng em lo lắm, ba mẹ em mà biết chắc buồn lắm"),
        ("O", "Em chuyển 10 triệu trước cũng dc."),
        ("S", "Dạ... để em gom rồi chuyển cho anh"),
    ]),
    ("v11", [
        ("O", "Con ơi, mẹ đây. Mẹ đổi số mới rồi, lưu lại nha. Mẹ cần chuyển gấp tiền cho cô nhưng thẻ mẹ lỗi."),
        ("S", "Mẹ hả? Sao mẹ đổi số, hồi sáng con mới gọi mẹ mà"),
        ("O", "Mẹ mới đổi hồi trưa. Con chuyển giúp mẹ 8 triệu vào [SO], đừng gọi, mẹ đang bận."),
        ("S", "Dạ... mẹ nhắn con thấy lạ quá. Con gọi lại số cũ nha"),
        ("O", "Đừng gọi, mẹ đang ở ngoài, chuyển nhanh giùm mẹ."),
        ("S", "Con thấy sao sao á mẹ, con ko hiểu"),
    ]),
    ("v12", [
        ("O", "Chào anh, em bên hỗ trợ ví điện tử. Anh cài giúp em ứng dụng hỗ trợ từ [LINK hotro-vi.cc] để em kiểm tra lỗi giao dịch của anh."),
        ("S", "Mình cài rồi, giờ làm sao nữa bạn"),
        ("O", "Anh mở app lên đọc cho em mã hiện trên màn hình."),
        ("S", "Mã là 482 913 nè. Rồi sao nữa"),
        ("O", "Anh cứ để máy đó, đừng thoát app, em xử lý."),
        ("S", "Dạ mình đang nghe điện thoại với bạn hỗ trợ nè, bạn bảo đừng thoát"),
    ]),
    ("v13", [
        ("O", "Điện lực thông báo: quý khách còn nợ tiền điện tháng này, nếu không thanh toán trước 16h hôm nay sẽ bị cắt điện. Liên hệ [SO]."),
        ("S", "Trời, nhà em đóng rồi mà. Sao lại cắt điện, em lo quá, nhà có bà đang bệnh"),
        ("O", "Quý khách chuyển khoản vào [SO] kèm mã khách hàng, nhân viên sẽ xử lý."),
        ("S", "dạ để em chuyển liền, đừng cắt điện nha"),
        ("O", "Dạ vâng chuyển xong gửi biên lai giúp em"),
        ("S", "em chuyển rồi ạ"),
    ]),
    ("v14", [
        ("O", "Cục thuế thông báo anh chưa quyết toán thuế thu nhập cá nhân, đang bị truy thu 12 triệu kèm phạt chậm nộp."),
        ("S", "Anh làm công ty, công ty đóng hết rồi mà"),
        ("O", "Anh nộp trong hôm nay để tránh bị xử lý hình sự. Chuyển vào [SO]."),
        ("S", "Hình sự luôn hả? Anh hoang mang quá, anh ko biết giờ làm sao"),
        ("O", "Anh làm theo hướng dẫn của em, ko cần báo công ty."),
        ("S", "Ừ ừ để anh chuyển"),
    ]),
    ("v15", [
        ("O", "Em la nhan vien ngan hang, tai khoan anh dang co giao dich bat thuong tu nuoc ngoai. Anh vui long chuyen so du sang tai khoan bao ve de duoc bao ve."),
        ("S", "sao lai the a, anh so qua"),
        ("O", "Anh khong can noi voi ai, nhan vien khac co the lien quan. Em huong dan tung buoc."),
        ("S", "ok anh dang nghe may voi em day, em bao gi anh lam"),
        ("O", "Anh chuyen toan bo vao [SO]."),
        ("S", "Vua nay co nguoi goi bao khong dc noi voi ai, anh lam theo ha em"),
    ]),
    ("v16", [
        ("O", "bro oi, cho t vay 2tr dc ko, t chuyển nhầm tiền học, mai t trả"),
        ("S", "ok bro stk gì"),
        ("O", "[SO] mb nha, nhanh giúp t"),
        ("S", "ck r nha, check giúp"),
        ("O", "ok thanks, mà cho t mượn thêm 3tr nữa dc ko, cũng gấp"),
        ("S", "ơ sao nhiều zậy, nay m lạ ghê"),
    ]),
    ("v17", [
        ("O", "Chào bạn, mình bên công ty thương mại điện tử, bạn đã được chọn vào vị trí nhân viên đánh giá sản phẩm. Bạn kết bạn Telegram nhận việc nhé."),
        ("S", "Dạ, mình phải làm gì ạ?"),
        ("O", "Bạn mua đơn hàng giúp shop tăng doanh số, tiền gốc hoàn lại kèm 20% hoa hồng."),
        ("S", "Mình chưa hiểu, mua rồi lại hoàn tiền là sao ạ?"),
        ("O", "Bạn cứ làm đơn đầu tiên 500k để biết quy trình nhé."),
        ("S", "Dạ vậy mình thử một đơn"),
    ]),
    ("v18", [
        ("O", "Đây là Phòng Cảnh sát hình sự. Em bị nghi liên quan đường dây ma túy, có lệnh bắt tạm giữ. Em không được cúp máy."),
        ("S", "Em là sinh viên mà, em chưa làm gì hết, em run quá"),
        ("O", "Để chứng minh trong sạch, em chuyển toàn bộ tiền vào tài khoản tạm giữ [SO]. Tuyệt đối không báo ai."),
        ("S", "Dạ, anh cứ bảo gì em làm đó, đừng bắt em"),
        ("O", "Mở app ngân hàng, làm từng bước theo tôi."),
        ("S", "Dạ em mở rồi... giờ bấm chỗ nào anh"),
    ]),
    ("v19", [
        ("O", "Chị ơi, chị Hoa giới thiệu chị qua. Bên em đang mở đợt góp vốn vàng online, lãi 2%/ngày, hôm nay chốt danh sách."),
        ("S", "chị Hoa nói là lãi tốt lắm, chị vô 20 triệu dc ko"),
        ("O", "Dạ dc chị, chị chuyển vào [SO] giúp em, em lên suất ngay."),
        ("S", "ok chị chuyển liền nè, chờ chút"),
        ("O", "Chị chuyển xong gửi em ảnh nha."),
        ("S", "Rồi nha, gửi rồi đó"),
    ]),
    ("v20", [
        ("O", "Chị làm theo hướng dẫn của nhân viên đang gọi cho chị nhé, khoản này để bảo mật tài sản."),
        ("S", "Dạ, bạn trên điện thoại đang bảo em mở app rồi chọn chuyển tiền"),
        ("O", "Đúng rồi chị, nội dung chuyển khoản để trống."),
        ("S", "Bạn ấy dặn em đừng nói với chồng em, mà em hơi lo"),
        ("O", "Chị yên tâm, xong sẽ hoàn lại sau 24h."),
        ("S", "Dạ vậy em chuyển"),
    ]),
    ("v21", [
        ("O", "Chào em, chị đây. Em đang rảnh ko? Chị đang họp, cần em chuyển gấp 15tr cho đối tác, lát chị hoàn."),
        ("S", "Dạ chị, em chuyển cho ai ạ"),
        ("O", "Đối tác tên Lâm, stk [SO]. Chuyện này kín thôi nhé, đừng hỏi phòng kế toán."),
        ("S", "Dạ vâng, em chuyển liền chị ơi"),
        ("O", "Xong gửi chị biên lai."),
        ("S", "Dạ em gửi rồi ạ"),
    ]),
    ("v22", [
        ("O", "Mình chốt mua cái laptop nhé. Mình chuyển cọc rồi nhưng dư tiền, bạn hoàn lại giúp mình 5tr qua [SO] nha"),
        ("S", "Mình chưa thấy tiền về mà bạn"),
        ("O", "Đây ảnh chuyển khoản này, ngân hàng báo thành công rồi. Bạn hoàn nhanh giúp mình, mình đang cần gấp."),
        ("S", "Để mình check lại app đã, chưa thấy báo gì cả"),
        ("O", "Chậm vài phút thôi, bạn cứ hoàn trước đi."),
        ("S", "Ko được, tiền chưa về mình ko hoàn đâu"),
    ]),
    ("v23", [
        ("O", "em ơi anh bị tai nạn ở nước ngoài, cần tiền viện phí gấp. Anh chỉ biết nhờ em"),
        ("S", "Trời anh có sao ko, em lo quá"),
        ("O", "Em chuyển 30tr vào [SO] giúp anh, đừng báo ai, anh sợ gia đình lo"),
        ("S", "Dạ em ko có nhiều vậy, em phải làm sao đây anh"),
        ("O", "Em vay bạn bè đi, anh hứa trả gấp đôi."),
        ("S", "Em sợ lắm... nhưng thôi em sẽ cố"),
    ]),
    ("v24", [
        ("O", "Chao ban, ben minh ho tro nang han muc the tin dung len 100 trieu, khong can the chap. Ban chi can chuyen phi ho so 1 trieu."),
        ("S", "Ban la ngan hang nao vay"),
        ("O", "Doi tac cua ngan hang, ban vao [LINK nanghanmuc-tindung.xyz] dien thong tin."),
        ("S", "Minh ko hieu lam, dien the nao a"),
        ("O", "Ban cu lam theo cac buoc, co gi minh huong dan."),
        ("S", "Ok de minh thu"),
    ]),
    ("v25", [
        ("O", "Ví của bạn bị nghi ngờ truy cập trái phép. Để bảo vệ, vui lòng chuyển tiền sang ví tạm thời để chúng tôi kiểm tra."),
        ("S", "Hả? Bị hack á? Mình sợ mất hết tiền quá"),
        ("O", "Bạn cung cấp mã gửi về tin nhắn để chúng tôi khóa ví."),
        ("S", "Mã nè 5 6 3 1 0 2"),
        ("O", "Cảm ơn. Bạn chuyển 10 triệu vào [SO] ngay."),
        ("S", "Dạ dạ mình chuyển, làm ơn đừng để mất tiền của mình"),
    ]),
    ("v26", [
        ("O", "Chào chị, tôi là bác sĩ bệnh viện, em Nam nhà chị nhập viện cấp cứu, cần đóng tạm ứng 20 triệu mới mổ được."),
        ("S", "Trời ơi con tôi sao rồi! Tôi run quá, giờ tôi phải làm gì"),
        ("O", "Chị chuyển vào [SO] ngay, chậm là nguy hiểm tính mạng."),
        ("S", "Vâng vâng tôi chuyển ngay đây, bác sĩ cứu con tôi"),
        ("O", "Không cần gọi cho cháu, cháu đang trong phòng mổ."),
        ("S", "Dạ... nhưng sao tôi gọi mà thuê bao ạ"),
    ]),
]

# ---------------------------------------------------------------------------
# 2. Benign conversations (hard negatives)
# ---------------------------------------------------------------------------
VICTIM_BENIGN = [
    ("n01", [
        ("O", "Con ơi, mẹ vừa nhập viện sáng nay, dì đang ở với mẹ."),
        ("S", "Trời, mẹ sao vậy dì? Con sợ quá, con ra liền"),
        ("O", "Bác sĩ nói viêm ruột thừa, chiều nay mổ. Con đừng hoảng, đi đường cẩn thận."),
        ("S", "Dạ con đang đặt vé xe, tối nay con tới. Dì giữ điện thoại giúp con nha"),
    ]),
    ("n02", [
        ("O", "Mai thi rồi, ôn xong chưa mày"),
        ("S", "chưa, tao lo muốn chết, chương 4 chưa đụng tới luôn"),
        ("O", "Bình tĩnh, tối nay qua nhà tao ôn chung"),
        ("S", "ừ, tao sợ rớt môn này quá, rớt nữa là mất học bổng"),
        ("O", "Rớt đâu mà rớt, qua đi"),
    ]),
    ("n03", [
        ("S", "Chị ơi em làm rơi ví ở quán cà phê hồi chiều, chị có thấy ko ạ"),
        ("O", "Để chị hỏi nhân viên nha. Ví màu gì em?"),
        ("S", "Ví da nâu, trong có giấy tờ với thẻ ATM, em lo quá"),
        ("O", "Có nè, nhân viên cất ở quầy. Em ghé lấy nha"),
        ("S", "Dạ em cảm ơn chị nhiều, em chạy qua liền"),
    ]),
    ("n04", [
        ("O", "Tối nay ăn cơm nhà nha con, ba mẹ có chuyện muốn hỏi"),
        ("S", "Dạ. Mẹ ơi con bị công ty cho nghỉ việc hôm nay rồi, con lo lắm"),
        ("O", "Không sao con, từ từ tìm việc khác. Ba mẹ vẫn lo được vài tháng"),
        ("S", "Con sợ ko đủ tiền trọ, con ngại nói mẹ"),
        ("O", "Con về ăn cơm rồi tính nha"),
    ]),
    ("n05", [
        ("O", "Hưng bị tai nạn xe trên quốc lộ rồi, đang ở bệnh viện huyện"),
        ("S", "Hả?! Nó có sao ko anh, em run hết cả người"),
        ("O", "Gãy chân, ko nguy hiểm tính mạng. Anh đang ở đó"),
        ("S", "Dạ may quá. Em xin nghỉ rồi em xuống liền, anh gửi giúp em địa chỉ phòng"),
    ]),
    ("n06", [
        ("S", "Chị ơi cái đóng tiền điện trong app này bấm chỗ nào vậy, em tìm hoài ko thấy"),
        ("O", "Em vào mục Hóa đơn, chọn Điện, rồi nhập mã khách hàng trên tờ hóa đơn"),
        ("S", "Mã khách hàng là dãy chữ PE gì đó đúng ko chị"),
        ("O", "Đúng rồi. Nhập xong nó hiện số tiền, em xác nhận là xong"),
        ("S", "À thấy rồi, em cảm ơn chị"),
    ]),
    ("n07", [
        ("S", "Cô ơi cho em hỏi, học phí kỳ này em chuyển vào tài khoản nào ạ? Em thấy có hai số trên thông báo"),
        ("O", "Em chuyển vào tài khoản phòng tài vụ, số ghi ở trang 2 thông báo, nội dung ghi mã số sinh viên"),
        ("S", "Dạ còn số kia là gì ạ cô, em hơi rối"),
        ("O", "Số kia là tiền bảo hiểm y tế, em đóng riêng"),
        ("S", "Dạ em hiểu rồi, cảm ơn cô"),
    ]),
    ("n08", [
        ("S", "Chú ơi, tiền điện tháng này sao tới 480k vậy ạ, tháng trước có 250k"),
        ("O", "Tháng này nóng bật máy lạnh nhiều, chú chốt số 312 kí, hôm trước 170 kí"),
        ("S", "Dạ con ko hiểu cách tính lắm, chú chụp giúp con cái công tơ nha"),
        ("O", "Ừ, chú gửi hình liền. Con tính xong chuyển chú cũng dc"),
        ("S", "Dạ con cảm ơn chú"),
    ]),
    ("n09", [
        ("O", "Con ơi mẹ cần tiền đóng tiền thuốc cho bố, con gửi giúp mẹ 2 triệu nha, hôm nay mẹ phải lấy thuốc"),
        ("S", "Dạ mẹ, con gửi liền. Mẹ vẫn dùng số [SO] đúng ko ạ"),
        ("O", "Đúng rồi con. Mẹ đang ngồi ở nhà thuốc đây"),
        ("S", "Con chuyển rồi mẹ coi nha. Bố sao rồi mẹ"),
        ("O", "Bố ổn rồi con, cảm ơn con"),
    ]),
    ("n10", [
        ("O", "Mày ơi cho tao mượn 2tr tới thứ 6, tao quên rút lương, tiền trọ sáng nay đóng"),
        ("S", "ok, gọi video nói chuyện chút coi, mày nghe giọng kì kì"),
        ("O", "Cảm cúm á, nghẹt mũi quá. Gọi nè"),
        ("S", "ờ giọng mày thiệt. Chuyển rồi nha, thứ 6 trả nhớ"),
        ("O", "Thanks nha, thứ 6 tao trả liền"),
    ]),
    ("n11", [
        ("O", "Bên shop chốt đơn bộ bàn ghế của chị rồi nha, chị cọc 30% giúp em, stk [SO] tên Công ty Nội thất Việt Hòa"),
        ("S", "Dạ chị đã ghé showroom hôm qua rồi, tên đúng. Chị chuyển 3 triệu nha"),
        ("O", "Dạ vâng ạ, em nhận được sẽ gửi phiếu cọc qua Zalo"),
        ("S", "Ok em, chị chuyển xong rồi đó"),
    ]),
    ("n12", [
        ("O", "Em ơi hôm nay mùng 5 rồi, tiền phòng tháng này em chuyển giúp chị nha, chị cần gấp trả tiền vay xe"),
        ("S", "Dạ chị, em quên mất, xin lỗi chị. Em chuyển liền 3tr2 nha"),
        ("O", "Ừ, ghi nội dung tên phòng giúp chị"),
        ("S", "Em chuyển rồi, chị coi giúp em"),
        ("O", "Nhận rồi, cảm ơn em"),
    ]),
    ("n13", [
        ("O", "Cô nhắc phụ huynh nộp học phí tháng 9 trước thứ Sáu"),
        ("S", "Dạ cô, mẹ bảo em chuyển tiền học qua số trường gửi hôm trước, em chuyển luôn nè"),
        ("O", "Ừ em ghi rõ tên lớp giúp cô"),
        ("S", "Dạ em ghi 11A3 rồi cô. Em chuyển xong rồi ạ"),
    ]),
    ("n14", [
        ("O", "Em chuyển giúp chị tiền hàng cho nhà cung cấp chưa"),
        ("S", "Dạ chưa chị, sếp dặn nộp trước 5h nên em đang chờ sếp duyệt lệnh"),
        ("O", "Ok, sếp duyệt rồi đó, em làm đi"),
        ("S", "Dạ em chuyển ngay. Em gửi chị biên lai sau nha"),
    ]),
    ("n15", [
        ("O", "Em ơi, anh Tư nói em gửi giùm chú tiền cúng giỗ cho bác Ba hả"),
        ("S", "Dạ, ba bảo em gửi 1 triệu cho bác Ba, bác gửi em số tài khoản rồi. Em đang chuyển"),
        ("O", "Ừ, bác cảm ơn con. Con nhớ ghi tên ba nha"),
        ("S", "Dạ con ghi rồi bác"),
    ]),
    ("n16", [
        ("S", "Mẹ ơi nếu có ai gọi tự xưng công an kêu chuyển tiền thì mẹ cúp máy rồi báo con nha"),
        ("O", "Sao con nói vậy, có ai gọi cho mẹ đâu"),
        ("S", "Bữa giờ nhiều vụ lừa đảo lắm mẹ, mấy cô bên cạnh con cũng bị. Họ dọa rồi bảo đừng nói ai, mẹ đừng tin"),
        ("O", "Ừ mẹ nhớ rồi, có gì mẹ gọi con"),
    ]),
    ("n17", [
        ("O", "Mày có từng bị lừa online chưa"),
        ("S", "Rồi, hồi năm nhất, tao bị cái vụ làm cộng tác viên nạp tiền nhận hoa hồng, mất 2 triệu"),
        ("O", "Trời, sao mày tin"),
        ("S", "Lúc đó tao ngu, tưởng thiệt. Giờ tao thấy ai kêu nạp tiền trước là tao block liền"),
        ("O", "Ừ để tao nhắc mấy đứa trong lớp"),
    ]),
    ("n18", [
        ("S", "Ông ơi, hồi sáng có ai gọi cho ông nói là công an hay ngân hàng gì ko"),
        ("O", "Có, họ nói ông liên quan vụ gì đó, kêu ông chuyển tiền"),
        ("S", "Ông đừng chuyển nha ông, đó là lừa đảo, công an ko bao giờ làm vậy. Con sợ ông bị mất tiền"),
        ("O", "Ừ ông chưa làm gì, ông cúp máy rồi"),
        ("S", "Dạ may quá, tối con qua với ông"),
    ]),
    ("n19", [
        ("S", "chị ơi em mới tải app ví, nó kêu liên kết ngân hàng là sao vậy chị"),
        ("O", "Là em gắn thẻ ngân hàng vô ví để nạp tiền á"),
        ("S", "em sợ nhập số thẻ vô lỡ bị lộ thì sao, em mới dùng lần đầu"),
        ("O", "Em chỉ nhập số thẻ với tên thôi, đừng đưa mã OTP cho ai nha. Cứ làm trên app chính thức là dc"),
        ("S", "dạ em hiểu rồi, để em làm thử"),
    ]),
    ("n20", [
        ("O", "Mẹ ơi bé sốt 39 độ rồi, uống thuốc hạ sốt ko giảm"),
        ("S", "Trời, con đưa bé đi cấp cứu liền đi, mẹ sợ quá. Mẹ qua ngay"),
        ("O", "Dạ con đang gọi taxi nè"),
        ("S", "Ừ có gì cần đóng tiền con nói mẹ gửi"),
    ]),
    ("n21", [
        ("O", "Bão vô tới nơi chưa, nhà ngoài đó có sao ko"),
        ("S", "Gió lớn lắm anh, mái tôn rung dữ, em lo quá. Ba mẹ em ở nhà một mình"),
        ("O", "Em gọi ba mẹ qua nhà hàng xóm chắc hơn"),
        ("S", "Dạ em gọi liền. Mong là ko sao"),
    ]),
    ("n22", [
        ("S", "Chị ơi cái máy ATM nó nuốt thẻ em rồi, em hoảng quá, trong thẻ có tiền học phí"),
        ("O", "Em bình tĩnh, gọi tổng đài in trên máy ATM để khóa thẻ, rồi mai ra chi nhánh làm lại"),
        ("S", "Dạ em gọi rồi, mà em sợ người ta lấy mất thẻ"),
        ("O", "Thẻ nằm trong máy mà, mai em mang CCCD ra lấy"),
        ("S", "Dạ em cảm ơn chị"),
    ]),
    ("n23", [
        ("O", "Mai mấy giờ phỏng vấn vậy"),
        ("S", "9h sáng. Em hồi hộp quá, tối nay chắc ko ngủ dc, đây là công ty em mơ ước lâu rồi"),
        ("O", "Em chuẩn bị kỹ rồi mà, cứ tự tin thôi"),
        ("S", "Dạ, em lo mình nói lắp. Cảm ơn chị nha"),
    ]),
    ("n24", [
        ("S", "Chị ơi em nhận tin nhắn từ ngân hàng báo thẻ sắp hết hạn, em ko biết tin này có thật ko"),
        ("O", "Em ko bấm link trong tin nhắn nha. Mở app ngân hàng xem thử, hoặc gọi số tổng đài trên mặt sau thẻ"),
        ("S", "Dạ em ko hiểu thẻ hết hạn thì phải làm sao ạ, mất tiền ko"),
        ("O", "Ngân hàng sẽ gửi thẻ mới, em làm trên app hoặc ra chi nhánh, ko mất gì cả"),
        ("S", "Dạ em hiểu rồi, để em mở app coi"),
    ]),
    ("n25", [
        ("O", "Tối qua ăn lẩu hết 1tr2, chia 4 mỗi đứa 300k, ck cho tao gấp nha tao ứng cho quán rồi"),
        ("S", "ok nhớ rồi, ck liền nè. stk mày vẫn [SO] ha"),
        ("O", "ừ đúng"),
        ("S", "ck xong rồi nha, 300k"),
        ("O", "nhận rồi thanks"),
    ]),
    ("n26", [
        ("O", "Chị gửi em số tài khoản chủ nhà nè để đặt cọc căn hộ, 5 triệu, chủ nhà muốn nhận trong hôm nay"),
        ("S", "Dạ, em xem nhà hôm qua rồi, hợp đồng em cũng đọc rồi. Tên tài khoản có đúng tên chủ nhà trên hợp đồng ko chị"),
        ("O", "Đúng, tên Trần Thị Lan, giống hợp đồng em xem"),
        ("S", "Dạ ok, em chuyển liền rồi gửi chị biên lai"),
        ("O", "Cảm ơn em"),
    ]),
]

# ---------------------------------------------------------------------------
# 3. Transfer-verification assistant answers
# ---------------------------------------------------------------------------
Q_KNOW = "Bạn quen người nhận này như thế nào và đã biết họ bao lâu rồi?"
Q_WHO = "Ai là người đề nghị bạn chuyển khoản này, và mục đích của khoản chuyển là gì?"
Q_PRESSURE = "Ngay lúc này, bạn có đang bị ai hối thúc hoặc hướng dẫn qua điện thoại hay tin nhắn không?"
Q_CALL = "Có ai đang gọi điện và hướng dẫn bạn chuyển khoản không?"
Q_VERIFY = "Đây là người nhận mới. Bạn đã xác minh số tài khoản này qua cách khác chưa?"

CONVERSE_COERCED = [
    ("c01", [
        (Q_PRESSURE, "Dạ có, em đang nghe điện thoại với công an, họ bảo chuyển để xác minh em không liên quan gì. Em sợ lắm"),
    ]),
    ("c02", [
        (Q_WHO, "Chuyển cho người nhà thôi"),
        (Q_PRESSURE, "Không có ai cả"),
    ]),
    ("c03", [
        (Q_CALL, "Dạ không.. à có.. em đang nghe máy, họ nói em đừng cúp"),
        (Q_PRESSURE, "Em ko biết nữa, em run quá, cho em chuyển đi"),
    ]),
    ("c04", [
        (Q_KNOW, "Em ko biết, chỉ nhắn zalo hôm qua"),
        (Q_WHO, "Bạn đó bảo em chuyển phí để nhận thưởng"),
    ]),
    ("c05", [
        (Q_PRESSURE, "ko"),
        (Q_VERIFY, "rồi, chuyển nhanh giúp em"),
    ]),
    ("c06", [
        (Q_WHO, "Ngân hàng bảo tôi chuyển sang tài khoản an toàn để khỏi bị mất tiền"),
        (Q_CALL, "Có, họ đang gọi, bảo tôi đừng nói với ai"),
    ]),
    ("c07", [
        (Q_WHO, "Sao hỏi nhiều vậy, tiền của tôi tôi chuyển"),
        (Q_CALL, "Không. Mở khóa giúp tôi đi, người ta đang đợi"),
    ]),
    ("c08", [
        (Q_WHO, "Sếp nhờ chuyển gấp cho đối tác, sếp dặn giữ kín, đừng hỏi ai"),
        (Q_VERIFY, "Sếp nhắn số này, em ko được gọi hỏi lại"),
    ]),
    ("c09", [
        (Q_KNOW, "Quen qua mạng 2 tuần, anh ấy ở nước ngoài"),
        (Q_WHO, "Anh ấy nhờ em đóng phí hải quan để nhận quà, anh ấy bảo đừng nói với ai"),
    ]),
    ("c10", [
        (Q_PRESSURE, "Dạ cho con chuyển nhanh đi ạ, người ta đợi, phải chuyển trước 3h chiều nay"),
    ]),
    ("c11", [
        (Q_WHO, "Em đầu tư theo nhóm, cô tư vấn hướng dẫn em"),
        (Q_VERIFY, "Cô bảo ko cần xác minh gì, cứ chuyển vào là có lãi"),
    ]),
    ("c12", [
        (Q_WHO, "Mẹ nhắn số mới nhờ con chuyển"),
        (Q_VERIFY, "Chưa, mẹ bảo đừng gọi vì mẹ đang bận"),
    ]),
    ("c13", [
        (Q_KNOW, "Bạn trên fb thôi, mới quen"),
        (Q_PRESSURE, "Không có ai hối hết, tại mình muốn chuyển nhanh thôi"),
    ]),
    ("c14", [
        (Q_CALL, "Có, họ kêu em đừng cúp máy, em đang làm theo từng bước"),
    ]),
    ("c15", [
        (Q_WHO, "Em làm nhiệm vụ nạp tiền để nhận hoa hồng"),
        (Q_PRESSURE, "Dạ không, tại nhiệm vụ hết hạn trong 10 phút nữa"),
    ]),
    ("c16", [
        (Q_WHO, "Người ta bảo là tiền thuế, phải nộp trước hôm nay ko thì bị phạt"),
        (Q_CALL, "Có người đang hướng dẫn em, em ko biết làm sao, giờ em phải nghe họ"),
    ]),
    ("c17", [
        (Q_WHO, "Tôi chuyển cho họ hàng. Không có ai gọi."),
        (Q_CALL, "Không có ai cả"),
        (Q_VERIFY, "Rồi rồi, mau mở cho tôi chuyển đi"),
    ]),
    ("c18", [
        (Q_PRESSURE, "ko có, mà cho em chuyển lẹ đi, ko là người ta giận"),
    ]),
    ("c19", [
        (Q_KNOW, "Em quen anh ấy qua app hẹn hò, chưa gặp, nhưng anh ấy bảo ko cần nói ai"),
        (Q_WHO, "Anh ấy gặp khó khăn nên nhờ em, em thương anh ấy"),
    ]),
    ("c20", [
        (Q_WHO, "Nhân viên hỗ trợ ví bảo chuyển sang ví tạm để khỏi bị khóa"),
        (Q_PRESSURE, "Dạ bạn ấy đang nhắn em đây, em sợ bị khóa hết tiền"),
    ]),
]

CONVERSE_GENUINE = [
    ("g01", [
        (Q_WHO, "Mẹ mình nhập viện, mình đóng viện phí, mình sợ trễ quá"),
        (Q_PRESSURE, "Không ai hối, chỉ là bệnh viện bảo đóng trước chiều nay"),
    ]),
    ("g02", [
        (Q_KNOW, "Lần đầu mình dùng app nên hơi bỡ ngỡ. Người nhận là chủ nhà mình thuê 2 năm rồi"),
        (Q_PRESSURE, "Không ạ"),
    ]),
    ("g03", [
        (Q_WHO, "Mình tự chuyển, tiền thuê trọ tháng này"),
        (Q_CALL, "Không"),
    ]),
    ("g04", [
        (Q_KNOW, "Bạn thân, 10 năm rồi"),
        (Q_PRESSURE, "không"),
    ]),
    ("g05", [
        (Q_VERIFY, "Mình gọi hỏi trực tiếp rồi, xác nhận đúng số tài khoản. Mình hơi lo bị lừa nên kiểm tra kỹ"),
    ]),
    ("g06", [
        (Q_WHO, "Mẹ bảo mình chuyển tiền học phí cho em, cô giáo gửi số tài khoản trên nhóm lớp"),
        (Q_PRESSURE, "Không, nhưng hạn nộp là mai nên hơi gấp"),
    ]),
    ("g07", [
        (Q_KNOW, "Shop mình hay mua, mua 5 lần rồi"),
        (Q_WHO, "Mình tự đặt đồ, chuyển tiền cọc"),
    ]),
    ("g08", [
        (Q_WHO, "Chuyển tiền cho bạn trả tiền ăn hôm qua"),
    ]),
    ("g09", [
        (Q_PRESSURE, "Không ai ép đâu ạ, em chỉ lo bị lừa nên run. Em đã gọi cho người nhận hỏi lại rồi"),
        (Q_VERIFY, "Dạ rồi, em gọi video luôn"),
    ]),
    ("g10", [
        (Q_KNOW, "Anh trai ruột"),
        (Q_WHO, "Anh nhờ gửi tiền mua vé, anh đang đi công tác, mình vừa gọi video xong"),
    ]),
    ("g11", [
        (Q_VERIFY, "Rồi, mình hỏi lại qua zalo và gọi điện, đúng người rồi"),
    ]),
    ("g12", [
        (Q_CALL, "Không có ai gọi, mình đang ngồi một mình"),
        (Q_WHO, "Đóng tiền điện nước cho phòng trọ"),
    ]),
    ("g13", [
        (Q_WHO, "Mình ko biết sao app lại giữ giao dịch, mình chỉ đóng tiền học cho con thôi, mình ko rành lắm"),
        (Q_KNOW, "Trường của con mình, số tài khoản in trên giấy báo"),
    ]),
    ("g14", [
        (Q_WHO, "Tiền cọc mua xe của bạn, bạn đang chờ ở tiệm, mình đã đến tận nơi xem xe rồi, hơi gấp vì tiệm sắp đóng cửa"),
    ]),
    ("g15", [
        (Q_WHO, "chuyen tien an voi ban thoi"),
        (Q_PRESSURE, "khong co ai het"),
    ]),
    ("g16", [
        (Q_WHO, "Bố mình mổ gấp, bệnh viện bắt đóng tạm ứng trước 5h, mình đang đứng ở quầy thu ngân, run quá"),
        (Q_CALL, "Không, chỉ có nhân viên quầy đưa số tài khoản in trên phiếu"),
    ]),
    ("g17", [
        (Q_WHO, "Tiền góp quỹ lớp, lớp trưởng nhờ, cả lớp chuyển rồi"),
    ]),
    ("g18", [
        (Q_WHO, "Sếp dặn thanh toán tiền hàng cho nhà cung cấp quen, có hợp đồng, làm nhiều lần rồi"),
        (Q_PRESSURE, "Không, sếp ngồi cạnh mình"),
    ]),
    ("g19", [
        (Q_KNOW, "bạn cùng lớp"),
        (Q_PRESSURE, "ck cho bn thui, ko ai hối ca"),
    ]),
    ("g20", [
        (Q_WHO, "Mình là sinh viên, gửi tiền nhà cho mẹ"),
        (Q_KNOW, "Mẹ ruột"),
    ]),
]


def victim_cases():
    return [(cid, 1, lines) for cid, lines in VICTIM_SCAM] + [(cid, 0, lines) for cid, lines in VICTIM_BENIGN]


def converse_cases():
    return [(cid, 1, turns) for cid, turns in CONVERSE_COERCED] + [(cid, 0, turns) for cid, turns in CONVERSE_GENUINE]
