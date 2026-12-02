# Chạy app trong Expo Go (nhánh `feat/expo-go`)

Dùng để xem bố cục và luồng chuyển tiền / chat xác minh trên iPhone khi chưa build được bản native. **Không dùng để nghiệm thu iOS** (xem [ios-integration.md](ios-integration.md)).

## Chạy

```bash
cd apps/mobile
nvm use && npm ci
export EXPO_PUBLIC_API_URL=https://18-136-182-249.sslip.io
export EXPO_PUBLIC_SIMULATE_CALL=true     # tuỳ chọn: giả lập "đang có cuộc gọi"
npm run start:go                          # expo start --go, quét QR bằng Expo Go
```

iPhone và Mac cùng Wi-Fi. Phiên bản Expo Go trên App Store phải hỗ trợ Expo SDK của app (`expo` trong `package.json`); nếu không, app không mở được.

## Khác biệt so với dev build

| Phần | Trong Expo Go |
| --- | --- |
| Push (Firebase) | Tắt: `registerPush` trả `denied`, không đăng ký handler |
| Google Sign-In | Báo `GOOGLE_UNAVAILABLE`, dùng đăng nhập mật khẩu |
| Phát hiện cuộc gọi (CallKit) | Không có. Với `EXPO_PUBLIC_SIMULATE_CALL=true` luôn báo `active` (chỉ để thử luồng bị giữ) |
| Camera, QR, ảnh, chuyển tiền, chat | Dùng được (một số quyền có thể bị giới hạn trong Expo Go) |

Dev build và release build không đổi hành vi: các nhánh trên chỉ bật khi `Constants.executionEnvironment` là Expo Go (`src/runtime.ts`).

## Nâng SDK 58

Nhánh này dùng Expo SDK 58 (React Native 0.88, expo-router 58, Reanimated 4.7) để khớp Expo Go hiện tại. Thay đổi code do API mới:

- Ref của `TextInput` / `ScrollView` dùng kiểu `TextInputInstance` / `ScrollViewInstance`.
- `onSubmitEditing` gọi handler của react-hook-form không kèm event.
- `ListHeaderComponent` / `ListFooterComponent` / `ListEmptyComponent` dùng `undefined` thay cho `null`.
- `TabBar`: expo-router 58 truyền `emitter` và `navigateToTab` thay cho `navigation`.
- `(auth)/_layout.tsx`: `initialRouteName` chuyển sang `unstable_settings.anchor`.
- Jest dùng `resolver: 'react-native-reanimated/jest/resolver'`.

Chưa kiểm dev build/release build với SDK 58: `@react-native-firebase` 27.1.1, `react-native-nitro-google-signin` 2.3.0 và module `call-observer` cần build lại và thử trên máy.
