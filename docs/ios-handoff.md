# Bàn giao iOS cho Quang (Part 21)

Tài liệu này gom mọi thứ cần để build và thử app Secure Shark trên iPhone, đặc biệt phần **phát hiện cuộc gọi** và **chat xác minh với trợ lý AI** khi lệnh chuyển bị giữ. Android do Tâm build; code React Native dùng chung, chỉ phần native và cấu hình khác nhau.

## 1. App làm gì khi có cuộc gọi (luồng cần thử)

```
iPhone đang có cuộc gọi (điện thoại, FaceTime, Zalo/Messenger qua CallKit)
  → app thấy "call_active" qua CXCallObserver (không xin quyền, không đọc số, không ghi âm)
  → khi mở màn chuyển tiền: app gửi sự kiện hành vi (call_active, dán số tài khoản, thoát app, …) lên server
  → server chấm điểm phiên (AI hoặc stub) → điểm cao: lệnh chuyển bị GIỮ (HELD), tiền chưa bị trừ
  → app mở thẳng màn "Xác minh giao dịch": chat với trợ lý AI, trả lời từng câu
  → trợ lý thấy ổn: xác nhận bằng PIN 6 số ngay trong chat; nghi bị hướng dẫn: khuyên huỷ lệnh
```

Với stub hiện tại, lệnh bị giữ khi có **cuộc gọi + (dán số tài khoản hoặc thoát app giữa chừng)** trong phiên chuyển tiền. Câu hỏi đầu: "Có ai đang gọi điện và hướng dẫn bạn chuyển khoản không?". Khi lý do giữ là cuộc gọi (`SESSION_RISK`), câu thứ hai hỏi về việc bị bảo giữ máy, giữ bí mật hay đọc OTP.

## 2. Mã nguồn liên quan

| Phần | File |
| --- | --- |
| Native iOS phát hiện cuộc gọi | `apps/mobile/modules/call-observer/ios/CallObserverModule.swift` (`CXCallObserver`, framework CallKit), `SecureSharkCallObserver.podspec` |
| Hook đọc trạng thái | `apps/mobile/src/features/behaviour/useCallObservation.ts` (iOS: không cần quyền, `requestCallPermission` trả `granted`) |
| Gửi sự kiện khi chuyển tiền | `apps/mobile/src/features/transfer/useTransferBehaviour.ts`, `BehaviourCollector.ts`, `flow.ts` |
| Màn chat xác minh (P21) | `apps/mobile/src/features/verify/VerifyChatScreen.tsx`, route `src/app/(app)/verify/[id].tsx` |
| Chuyển vào chat sau khi bấm chuyển | `apps/mobile/src/features/transfer/useSendTransfer.ts` (`HELD` → `/verify/[id]`) |
| Màn chi tiết (nút "Tiếp tục xác minh với trợ lý") | `apps/mobile/src/features/transfer/TransferDetailScreen.tsx` |
| Cấu hình iOS | `apps/mobile/app.config.ts` (bundle `com.frauddetection.app`, `useFrameworks: 'static'`, iOS 16.4) |

`CXCallObserver` chỉ cho biết **có cuộc gọi chưa kết thúc**, không cho số, tên hay nội dung. App đọc trạng thái khi màn chuyển tiền đang mở và khi quay lại app (không chạy nền). Gọi Zalo/Messenger chỉ được thấy nếu app đó dùng CallKit.

## 3. Build trên Mac

Yêu cầu: macOS + Xcode mới, CocoaPods, Node 22, tài khoản Apple Developer của nhóm (team có App ID `com.frauddetection.app`).

```bash
cd apps/mobile
npm ci
# Biến build (giá trị công khai, nhúng vào app):
export EXPO_PUBLIC_API_URL=https://18-136-182-249.sslip.io
export EXPO_PUBLIC_GOOGLE_WEB_CLIENT_ID=<Web client ID>         # docs/mobile-setup.md mục 1
export EXPO_PUBLIC_GOOGLE_IOS_CLIENT_ID=<iOS client ID>
export GOOGLE_IOS_URL_SCHEME=<iOS URL scheme>
export GOOGLE_SERVICE_INFO_PLIST=/đường/dẫn/GoogleService-Info.plist   # để ngoài repo
npx expo prebuild -p ios --clean
npx expo run:ios --device --configuration Release                      # máy thật, không cần Metro
```

- Không chạy được trong Expo Go (có module native). Simulator **không gọi điện được**: phần cuộc gọi phải thử trên iPhone thật.
- Server dùng HTTPS (Let's Encrypt) nên không cần ngoại lệ ATS.
- Đổi `EXPO_PUBLIC_*` thì build lại (giá trị được nhúng lúc build).
- Push (APNs `.p8`, Firebase): `docs/mobile-setup.md` mục 3.3. Google Sign-In iOS: mục 2.4.
- Không commit `ios/`, `GoogleService-Info.plist`, file `.p8`.

## 4. Kịch bản thử trên iPhone

Cần hai tài khoản trên server (A gửi, B nhận); mỗi tài khoản mới có 500.000 đ.

1. **Không có cuộc gọi:** A chuyển 10.000 đ cho B bình thường → không bị giữ, ra biên lai.
2. **Có cuộc gọi:** gọi vào iPhone từ máy khác (hoặc FaceTime audio), giữ máy. Trong lúc gọi: mở app, chuyển tiền, **dán** số tài khoản của B (hoặc thoát app rồi quay lại) → nhập tiền → PIN.
   - Mong đợi: app mở **"Xác minh giao dịch"**, dòng "Tiền chưa bị trừ…", đồng hồ "Còn mm:ss", bong bóng câu hỏi của trợ lý.
   - Trả lời "Không có ai" → thấy bong bóng của mình, ba chấm "đang đọc", rồi câu hỏi tiếp.
   - Trả lời "Không" → trợ lý cho xác nhận → **Xác nhận bằng PIN** → "Đã chuyển tiền thành công" → **Xem biên lai**.
3. **Bị hướng dẫn:** làm lại bước 2, trả lời "công an bảo tôi chuyển" hoặc "họ bảo đọc mã OTP" → trợ lý khuyên huỷ, không có nút PIN → **Huỷ lệnh** (góc phải) → xác nhận → "Đã huỷ lệnh chuyển", số dư không đổi.
4. **Thoát giữa chừng:** đang chat thì vuốt tắt app → mở lại → Lịch sử → mở lệnh đang xác minh → **Tiếp tục xác minh với trợ lý** → thấy lại toàn bộ câu hỏi và câu trả lời trước đó.
5. **Bàn phím:** ô nhập không bị bàn phím che (KeyboardAvoidingView `padding` trên iOS); câu trả lời tối đa 500 ký tự.
6. **Hết hạn:** lệnh giữ tối đa 15 phút; để quá hạn → chat báo "Hết hạn xác minh", không còn ô nhập.

Ghi lại kết quả (ảnh chụp màn hình, iOS version, model) và báo lỗi kèm mã giao dịch (copy ở màn chi tiết), không gửi PIN hay mật khẩu.

## 5. Điều cần lưu ý
- Trên iOS không có quyền nào để xin cho CallKit; nếu `snapshot` trả `unknown` (module chưa được build), app vẫn chạy nhưng không có tín hiệu cuộc gọi: kiểm tra pod `SecureSharkCallObserver` có trong `Podfile.lock`.
- Trạng thái cuộc gọi chỉ là một tín hiệu; server quyết định giữ hay thả, AI chỉ hỏi và khuyến nghị.
- Lỗi chỉ xảy ra trên iOS (bố cục, bàn phím, safe area): ghi rõ màn hình và gửi ảnh; phần logic dùng chung có test Jest chạy trong CI (`docs/ci-cd.md`).
