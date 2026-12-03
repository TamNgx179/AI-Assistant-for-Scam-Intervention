# Tích hợp iOS — phạm vi và nghiệm thu

Nhánh: `feat/ios-integration`. Phạm vi này tiếp nối [bàn giao iOS](ios-handoff.md), dùng API và AI stub hiện có. Không đổi contract, nghiệp vụ tiền hay triển khai AI service.

## Phương án

1. Giữ Expo Continuous Native Generation, khai báo signing/APNs trong config, sửa module Swift cục bộ và logic TypeScript. Prebuild tạo lại project trên từng máy. **Chọn phương án này** vì repo đã dùng cách này cho Android/iOS và không commit project native.
2. Commit project Xcode rồi sửa trực tiếp native app. Có thể kiểm soát từng build setting nhưng tăng phần phải đồng bộ với Expo; không chọn cho phạm vi hiện tại.

## Quy tắc và trường hợp biên

- EC-1: App rời foreground hoặc màn chuyển tiền mất focus thì trạng thái cuộc gọi là `unknown`; kết quả native đang chờ không được đổi lại thành `active`.
- EC-2: Quay lại foreground phải khởi động quan sát và đọc trạng thái mới. Callback, snapshot lỗi hoặc module thiếu không được coi là an toàn.
- EC-3: iOS nhận sự kiện CallKit và vẫn đọc snapshot định kỳ; Android tiếp tục dùng snapshot. Không thu âm hoặc truyền định danh cuộc gọi.
- EC-4: iOS chưa đăng ký remote messages phải hoàn tất đăng ký APNs trước khi lấy FCM token. Nếu đăng ký lỗi, không gửi token lên backend.
- EC-5: Quyền thông báo provisional trên iOS vẫn cho phép đăng ký; từ chối quyền không lấy token và không chặn dùng app.
- EC-6: Google giữ nguyên nonce một lần do backend cấp, Web client ID và iOS client ID; phiên Google phải được dọn xong trước khi cho bắt đầu lần đăng nhập tiếp theo.
- EC-7: APNs mặc định `development`; build dùng profile distribution phải cấu hình `production`. Giá trị khác bị từ chối khi đọc config. Team ID là cấu hình công khai, không lưu khoá ký trong repo.

## Tiêu chí nghiệm thu

| Mã | When / then | Kiểm chứng |
| --- | --- | --- |
| AC-1 | Khi CallKit báo đổi trạng thái lúc app active, hook cập nhật và chỉ báo mỗi thay đổi một lần | Jest + iPhone thật |
| AC-2 | Khi native trả kết quả cũ sau background, blur hoặc một lần đọc mới, hook bỏ kết quả đó | Jest |
| AC-3 | Khi trở lại app hoặc native bị lỗi, trạng thái lần lượt được đọc mới hoặc là `unknown` | Jest + iPhone thật |
| AC-4 | Khi đăng ký push iOS, APNs hoàn tất trước FCM/backend; provisional được hỗ trợ; lỗi không đăng ký backend | Jest + APNs thật |
| AC-5 | Khi đăng nhập Google iOS, nonce và hai client ID đến native; hủy không gọi API login; dọn phiên xong mới hết trạng thái đang xử lý | Jest + Google thật |
| AC-6 | Khi đọc config/prebuild, Team/APNs được áp dụng, bundle ID và static frameworks giữ đúng bàn giao | Expo config/prebuild |
| AC-7 | Khi chạy các kiểm tra mobile, typecheck và toàn bộ test qua | `npm run typecheck`, `npm test -- --watchman=false --forceExit` |

## Nghiệm thu thiết bị

Chạy các ca tại [ios-handoff.md mục 4](ios-handoff.md#4-kịch-bản-thử-trên-iphone), thêm Google, QR/camera/ảnh và push foreground/background/cold start. Ghi model, iOS version, ảnh/video và mã giao dịch; không ghi PIN, token hoặc khoá.

Xcode đầy đủ, CocoaPods, Apple Developer Team, cấu hình Firebase/APNs và iPhone thật là điều kiện nghiệm thu native. Jest hoặc Expo prebuild không chứng minh các tích hợp này chạy trên thiết bị.

## Kết quả

- Trước thay đổi: `npm run typecheck` qua; 23 suite / 161 test qua. Jest còn handle mở ở baseline, CI hiện dùng `--forceExit`.
- Sau thay đổi, dùng Node **22.23.5** cài riêng trong `/private/tmp/secure-shark-node22` (không đổi Node hệ thống):

| Kiểm tra | Lệnh thực tế (chạy trong `apps/mobile`, trừ khi ghi khác) | Kết quả |
| --- | --- | --- |
| AC-7 TypeScript | `/private/tmp/secure-shark-node22/node_modules/node/bin/node node_modules/typescript/bin/tsc --noEmit` | Qua, exit 0 |
| AC-1 đến AC-7, phần tự động | `/private/tmp/secure-shark-node22/node_modules/node/bin/node node_modules/jest/bin/jest.js --runInBand --watchman=false --forceExit` | **25 suite / 179 test qua**, exit 0 |
| AC-6 Expo config | `EXPO_NO_TELEMETRY=1 EXPO_NO_DOTENV=1 EXPO_OFFLINE=1 /private/tmp/secure-shark-node22/node_modules/node/bin/node node_modules/expo/bin/cli config --type prebuild --json` | Qua; bundle, entitlement, remote-notification, iOS 16.4 và static frameworks đúng |
| Native autolinking | `node node_modules/expo-modules-autolinking/bin/expo-modules-autolinking.js resolve --platform apple --json` | Có pod `SecureSharkCallObserver` và class `CallObserverModule` |
| Cú pháp Swift (từ gốc repo) | `swiftc -frontend -parse apps/mobile/modules/call-observer/ios/CallObserverModule.swift` | Qua; **chỉ parse, chưa typecheck/link với iOS SDK** |
| Bundle iOS | `EXPO_NO_TELEMETRY=1 EXPO_NO_DOTENV=1 EXPO_OFFLINE=1 EXPO_PUBLIC_API_URL=https://18-136-182-249.sslip.io /private/tmp/secure-shark-node22/node_modules/node/bin/node node_modules/expo/bin/cli export --platform ios --output-dir /private/tmp/secure-shark-ios-export --max-workers 2` | Qua; 4.258 module, 42 asset, 1 Hermes bundle (~8,2 MB); chưa cài/chạy trên thiết bị |
| Khoảng trắng (từ gốc repo) | `git diff --check` | Qua |

Trên máy dùng nvm, có thể chạy `nvm use`, `npm ci`, `npm run typecheck`, `npm test -- --watchman=false --forceExit` để kiểm tra lại. Các lệnh Expo kiểm chứng trên tắt dotenv và telemetry, không dùng file cấu hình Firebase hay khoá ký thật.

**Chưa nghiệm thu:** Xcode native build/signing, cài iPhone, cuộc gọi/FaceTime/VoIP thật, Google OAuth thật, APNs/FCM thật, camera/ảnh và bố cục/bàn phím trên thiết bị. Máy hiện chỉ chọn CommandLineTools và không có Xcode trong `/Applications`; CocoaPods chưa có trong PATH. Cần cấu hình Team/Firebase và iPhone để chạy các ca thiết bị ở trên. Chưa kiểm tra trạng thái backend đang triển khai.

## Tham chiếu API

- [Apple CXCallObserverDelegate](https://developer.apple.com/documentation/callkit/cxcallobserverdelegate): callback khi trạng thái cuộc gọi thay đổi.
- [Expo Modules API](https://docs.expo.dev/modules/module-api/): native events và main queue.
- [React Native Firebase Messaging](https://rnfirebase.io/messaging/usage): đăng ký remote messages/APNs trước khi lấy token FCM.
- [React Native Nitro Google Sign-In](https://github.com/react-native-nitro-google-sign-in/google-signin): nonce, client IDs và API theo nền tảng; đã đối chiếu source của gói 2.3.0 cài từ lockfile.
