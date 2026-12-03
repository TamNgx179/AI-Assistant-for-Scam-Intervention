import { StyleSheet, View } from 'react-native';

import { Card } from '@/ui/Card';
import { Screen } from '@/ui/Screen';
import { Text } from '@/ui/Text';
import { colors } from '@/ui/theme';

interface Section {
  title: string;
  points: string[];
}

const UPDATED = '29/11/2026';

/** Privacy policy and terms, in plain Vietnamese. Kept in the app so it can be read offline and before sign-up. */
const SECTIONS: Section[] = [
  {
    title: '1. Secure Shark là gì',
    points: [
      'Secure Shark là ví điện tử thử nghiệm có trợ lý AI giúp phát hiện dấu hiệu lừa đảo trước khi tiền được chuyển.',
      'Số dư trong ví là tiền demo, không phải tiền thật, và không quy đổi được ra tiền thật.',
    ],
  },
  {
    title: '2. Dữ liệu chúng tôi thu thập',
    points: [
      'Thông tin tài khoản: email, username, mật khẩu (chỉ lưu dạng mã hoá một chiều, không ai đọc được), số tài khoản do hệ thống cấp.',
      'Ảnh đại diện nếu bạn tự chọn. Ảnh được cắt, thu nhỏ và xoá thông tin vị trí (EXIF/GPS) trước khi lưu.',
      'Khi đăng nhập bằng Google: email và mã định danh tài khoản Google. Chúng tôi không lấy tên, ảnh hay danh bạ Google của bạn.',
      'Hành vi khi chuyển tiền: thời gian thao tác, số lần sửa, dán bằng nút của ứng dụng và chuyển ứng dụng. Tín hiệu chỉ gồm loại sự kiện và số đếm, không chứa nội dung bạn gõ hay mã PIN.',
      'Nếu thiết bị hỗ trợ và bạn cho phép, ứng dụng nhận biết trạng thái đang gọi điện để hỗ trợ cảnh báo. Không thu âm, không đọc số người gọi, danh bạ hay nội dung cuộc gọi. Không nhận biết được cuộc gọi không có nghĩa giao dịch an toàn.',
      'Nhận biết chia sẻ màn hình: trên iPhone và Android 15 trở lên, ứng dụng biết màn hình đang bị chia sẻ, quay hoặc chiếu để cảnh báo, che số dư, mã PIN, mã OTP, mã QR và tạm khoá chuyển tiền. Ứng dụng không xem, không lưu nội dung màn hình và không đọc danh sách ứng dụng. Trên Android cũ hơn, các màn nhạy cảm được chặn chụp và quay màn hình. Tín hiệu không đọc được không bị coi là rủi ro.',
      'Thiết bị: mã nhận thông báo đẩy (FCM) để gửi cảnh báo bảo mật và thông báo giao dịch.',
      'Giao dịch và hội thoại kiểm tra: khi một lệnh chuyển bị giữ lại, nội dung trả lời của bạn với trợ lý AI được lưu để xem xét.',
      'Nhật ký kỹ thuật (thời gian, địa chỉ IP, lỗi) để chống lạm dụng và sửa lỗi. Nhật ký không chứa mật khẩu hay mã OTP.',
    ],
  },
  {
    title: '3. Chúng tôi dùng dữ liệu để làm gì',
    points: [
      'Mở và bảo vệ tài khoản: đăng nhập, khôi phục mật khẩu bằng mã OTP qua email, chặn đoán mật khẩu.',
      'Cho phép người khác tìm và chuyển tiền cho bạn bằng username, số tài khoản hoặc mã QR. Người khác chỉ thấy username, ảnh đại diện và số tài khoản của bạn, không thấy email hay số dư.',
      'Phát hiện dấu hiệu lừa đảo: hệ thống xem xét hành vi chuyển tiền (số tiền, người nhận lạ, thời điểm…). Nếu nghi ngờ, lệnh được giữ lại và trợ lý AI hỏi vài câu xác minh. Quyết định giữ hay thả lệnh do hệ thống và người kiểm duyệt đưa ra, không chỉ dựa vào AI.',
      'Tin nhắn trong app: nội dung và ảnh chỉ hai người trong cuộc trò chuyện xem được. Thông báo đẩy không chứa nội dung tin.',
      'Quét tin nhắn lừa đảo (bật mặc định, tắt được trong Hồ sơ): khi cả hai người đã xem lời giải thích và cùng bật, khoảng 20 tin nhắn chữ gần nhất được gửi cho hệ thống AI để cảnh báo lừa đảo. Số tài khoản, số điện thoại, email được che trước khi gửi; ảnh, tên và số tài khoản của hai bạn không được gửi. Chỉ cần một người tắt là không tin nào của cuộc trò chuyện được gửi. Kết quả có thể khiến lệnh chuyển tới người đó được giữ để xác minh.',
      'Trợ lý AI (Tin nhắn → Trợ lý AI): câu hỏi của bạn và khoảng 10 tin gần nhất với trợ lý được gửi cho hệ thống AI để trả lời, sau khi che số tài khoản, số điện thoại, email và phần sau tên miền của đường dẫn. Không gửi tên, số dư, giao dịch hay tin nhắn với người khác. Lịch sử với trợ lý chỉ bạn xem được và xoá được bất cứ lúc nào trong menu của trợ lý.',
      'Trợ lý trước khi chuyển tiền: khi hệ thống thấy một lệnh có điểm rủi ro cần kiểm tra, trợ lý hỏi bạn tối đa 3 câu (câu hỏi soạn sẵn) trước khi nhập mã PIN. Nếu bạn tự gõ câu trả lời, hoặc tự gõ câu hỏi ở màn Trợ lý AI, nội dung đó được gửi tới DeepSeek (nhà cung cấp mô hình AI bên ngoài) sau khi che số tài khoản, số điện thoại, email và đường dẫn; kèm theo chỉ có mã lý do (ví dụ "đang có cuộc gọi", "người nhận mới"), không có tên, số tài khoản, email hay số tiền. Kết luận kiểm tra do hệ thống tính từ câu trả lời của bạn, không do AI quyết định. Câu trả lời đã che được lưu cùng lần kiểm tra để xem xét.',
      'Chúng tôi không bán dữ liệu và không dùng dữ liệu của bạn để quảng cáo.',
    ],
  },
  {
    title: '4. Ai có thể xem dữ liệu',
    points: [
      'Người kiểm duyệt của dự án được xem các lệnh bị giữ và hội thoại kiểm tra liên quan, chỉ để quyết định thả hay huỷ lệnh.',
      'Nhà cung cấp hạ tầng cần thiết: dịch vụ gửi email (mã OTP), Firebase Cloud Messaging (thông báo đẩy), Google (đăng nhập bằng Google). Họ chỉ nhận phần dữ liệu cần cho việc đó.',
      'Cơ quan có thẩm quyền khi pháp luật yêu cầu.',
    ],
  },
  {
    title: '5. Lưu trữ và bảo mật',
    points: [
      'Dữ liệu được truyền qua kết nối mã hoá (HTTPS) và lưu trên máy chủ của dự án.',
      'Trên điện thoại, phiên đăng nhập được giữ trong kho bảo mật của hệ điều hành (Keychain / Keystore).',
      'Đổi mật khẩu sẽ đăng xuất mọi máy khác. Hệ thống gửi thông báo khi có thay đổi bảo mật quan trọng.',
      'Không ai từ Secure Shark sẽ hỏi mật khẩu hay mã OTP của bạn. Đừng chia sẻ chúng với bất kỳ ai.',
    ],
  },
  {
    title: '6. Quyền của bạn',
    points: [
      'Xem thông tin tài khoản trong mục Hồ sơ; đổi username (1 lần mỗi 30 ngày), ảnh đại diện và mật khẩu.',
      'Tắt thông báo đẩy trong cài đặt của điện thoại.',
      'Xoá lịch sử trò chuyện với trợ lý AI trong menu của trợ lý.',
      'Xoá tài khoản bất cứ lúc nào trong Hồ sơ → Xoá tài khoản.',
    ],
  },
  {
    title: '7. Khi bạn xoá tài khoản',
    points: [
      'Tài khoản, ảnh đại diện, danh bạ người nhận, lịch sử với trợ lý AI, phiên đăng nhập và thiết bị nhận thông báo bị xoá ngay và không khôi phục được.',
      'Để không ai mạo danh bạn, số tài khoản cũ bị khoá vĩnh viễn và username cũ bị giữ 30 ngày, không cấp cho người khác.',
      'Dữ liệu giao dịch mà pháp luật hoặc việc điều tra lừa đảo yêu cầu giữ lại (nếu có) chỉ được lưu trong thời gian cần thiết.',
    ],
  },
  {
    title: '8. Điều khoản sử dụng',
    points: [
      'Bạn chịu trách nhiệm giữ bí mật mật khẩu và điện thoại của mình.',
      'Không dùng Secure Shark để lừa đảo, mạo danh người khác, gửi nội dung vi phạm pháp luật hay tấn công hệ thống. Tài khoản vi phạm có thể bị khoá.',
      'Username không được giả làm Secure Shark, ngân hàng, cơ quan nhà nước hay nhân viên hỗ trợ.',
      'Cảnh báo của trợ lý AI chỉ mang tính hỗ trợ; hãy luôn tự kiểm tra người nhận trước khi chuyển tiền.',
      'Đây là sản phẩm thử nghiệm, có thể thay đổi hoặc ngừng hoạt động.',
    ],
  },
  {
    title: '9. Trẻ em',
    points: ['Secure Shark dành cho người từ 16 tuổi trở lên. Người dưới 16 tuổi cần có sự đồng ý và hướng dẫn của cha mẹ hoặc người giám hộ.'],
  },
  {
    title: '10. Thay đổi chính sách',
    points: ['Khi chính sách thay đổi, ngày cập nhật ở đầu trang sẽ đổi và thay đổi quan trọng sẽ được thông báo trong app.'],
  },
  {
    title: '11. Liên hệ',
    points: ['Nếu có câu hỏi về dữ liệu của bạn hoặc muốn báo một trường hợp lừa đảo, hãy liên hệ nhóm phát triển dự án Secure Shark.'],
  },
];

export function PolicyScreen() {
  return (
    <Screen title="Chính sách & điều khoản" back>
      <Text variant="caption" color={colors.muted} style={{ marginBottom: 12 }}>
        Cập nhật: {UPDATED}
      </Text>
      {SECTIONS.map((section) => (
        <Card key={section.title} raised={1} style={styles.card}>
          <Text variant="bodyStrong" accessibilityRole="header" style={{ marginBottom: 6 }}>
            {section.title}
          </Text>
          {section.points.map((point) => (
            <View key={point} style={styles.point}>
              <View style={styles.dot} />
              <Text variant="label" color={colors.ink} style={{ flex: 1 }}>
                {point}
              </Text>
            </View>
          ))}
        </Card>
      ))}
    </Screen>
  );
}

const styles = StyleSheet.create({
  card: { marginBottom: 12, gap: 6 },
  point: { flexDirection: 'row', gap: 10, alignItems: 'flex-start' },
  dot: { width: 5, height: 5, borderRadius: 2.5, marginTop: 8, backgroundColor: colors.primary },
});
