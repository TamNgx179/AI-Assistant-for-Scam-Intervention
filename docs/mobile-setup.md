# Cài thông báo đẩy và đăng nhập Google cho app (Android / iOS)

Hướng dẫn cho app React Native (Expo, dev build) của Fraud Detection. Backend đã có API đăng nhập Google (P4c); phần gửi thông báo đẩy từ backend làm ở P6, code app làm ở P7. Tài liệu này ghi lại những gì cần tạo trên Firebase / Google Cloud / Apple và cách app dùng chúng.

> Không commit `google-services.json`, `GoogleService-Info.plist` hay file service account vào repo nếu chưa thống nhất. File service account và khoá APNs `.p8` là **bí mật**: không gửi qua chat, không commit.

## 1. Thông tin dự án

| Mục | Giá trị |
| --- | --- |
| Firebase project | Fraud Detection (`fraud-detection-515704`) |
| Android package | `com.frauddetection.app` |
| iOS bundle ID | `com.frauddetection.app` |
| Web client ID (OAuth) | `30459317863-spvd6nbv368aeqjm4o1e4hka6oetmqeo.apps.googleusercontent.com` |
| Android client ID | `30459317863-mfnvqt01pgp2md75se171uigp1idf76f.apps.googleusercontent.com` |
| iOS client ID | `30459317863-odd5535a9e91uivudvfvfmu69hsaubrv.apps.googleusercontent.com` |
| iOS URL scheme | `com.googleusercontent.apps.30459317863-odd5535a9e91uivudvfvfmu69hsaubrv` |
| SHA-1 debug (Android) | `5E:8F:16:06:2E:A3:CD:2C:4A:0D:54:78:76:BA:A6:F3:8C:AB:F6:25` |
| SHA-256 debug (Android) | `FA:C6:17:45:DC:09:03:78:6F:B9:ED:E6:2A:96:2B:39:9F:73:48:F0:BB:6F:89:9B:83:32:66:75:91:03:3B:9C` |

Client ID là định danh công khai, không phải bí mật. Backend cần hai biến:

```
GOOGLE_WEB_CLIENT_ID=<Web client ID>
GOOGLE_ALLOWED_CLIENT_IDS=<Android client ID>,<iOS client ID>
```

## 2. Đăng nhập Google

### 2.1 Luồng

1. App gọi `POST /v1/auth/google/start` → nhận `challengeId`, `nonce` (dùng một lần, hết hạn sau 5 phút).
2. App cấu hình thư viện Google Sign-In với `webClientId` (và `iosClientId` trên iOS) cùng `nonce` vừa nhận, rồi mở màn hình chọn tài khoản Google.
3. Google trả `idToken`. Token này có `aud` = Web client ID và mang đúng `nonce` ở bước 1.
4. App gọi `POST /v1/auth/google {challengeId, idToken}` → backend kiểm chữ ký bằng khoá công khai của Google, `iss`, `aud`, `azp`, hạn dùng, `email_verified` và nonce. Kết quả: **201** nếu vừa tạo tài khoản, **200** nếu đăng nhập vào tài khoản có sẵn, kèm cặp token như đăng nhập bằng mật khẩu.
5. Lỗi: `GOOGLE_TOKEN_INVALID` (401), `GOOGLE_CHALLENGE_INVALID` (401, gọi lại từ bước 1), `GOOGLE_ACCOUNT_CONFLICT` (409, email đã gắn với tài khoản Google khác).

App **không** dùng client secret và không gửi access token của Google lên backend.

### 2.2 Thư viện

Dùng **React Native Nitro Google Sign-In** (repo `react-native-nitro-google-sign-in/google-signin`, kiểm tên gói npm chính xác trong README trước khi cài). Thư viện này truyền được `nonce` trên cả Android (Credential Manager) và iOS. Bản miễn phí của `@react-native-google-signin/google-signin` không truyền nonce trên Android, nên backend sẽ từ chối token.

Các hàm chính (theo README của thư viện):

- `configure({ webClientId, iosClientId, nonce })`: gọi trước mỗi lần đăng nhập, với nonce mới từ backend.
- `createAccount()` / `presentExplicitSignIn()`: mở UI chọn tài khoản, trả về người dùng kèm `idToken`.
- `getTokens()`: lấy `{ idToken, accessToken }` của phiên Google hiện tại.
- `signOut()`: khi người dùng đăng xuất khỏi app.

Thư viện có Expo config plugin để ghi URL scheme iOS và đường dẫn file Google services khi build. App phải chạy bằng **dev build** (`npx expo run:android` / `run:ios` hoặc EAS Build), không chạy được trong Expo Go.

### 2.3 Android

1. Google Cloud Console → **APIs & Services → Credentials**: client **Android** (package `com.frauddetection.app` + SHA-1 debug ở trên) và client **Web** đã tạo.
2. Khi có keystore release hoặc bật Play App Signing, thêm SHA-1 của keystore đó vào client Android (hoặc tạo thêm client Android). Không có SHA-1 đúng thì Google trả lỗi `DEVELOPER_ERROR`.
   Lấy SHA-1 của keystore debug: `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android`; với EAS: `eas credentials`.
3. Trong code, `webClientId` là **Web client ID**, không phải Android client ID.

### 2.4 iOS (Quang làm)

1. Client **iOS** đã tạo với bundle ID `com.frauddetection.app`.
2. Trong `app.json` / `app.config.ts`, khai báo URL scheme đảo ngược (bảng ở mục 1) qua config plugin của thư viện, rồi `npx expo prebuild`.
3. `configure` truyền `iosClientId` (iOS client ID) và `webClientId` (Web client ID), để `aud` của token là Web client ID như backend yêu cầu.
4. Thử trên máy thật hoặc simulator có đăng nhập Google; nếu báo lỗi URL scheme thì kiểm lại `CFBundleURLSchemes` trong `Info.plist` sau prebuild.

### 2.5 Màn hình đồng ý OAuth (OAuth consent screen)

Chỉ dùng scope `openid`, `email`, `profile` (scope không nhạy cảm). Ở chế độ **Testing**, chỉ tài khoản trong danh sách test user đăng nhập được. Để mọi tài khoản Google dùng được, chọn **Publish app** (với scope không nhạy cảm thường không phải chờ Google duyệt).

## 3. Thông báo đẩy (Firebase Cloud Messaging)

### 3.1 Gói cần cài

- `@react-native-firebase/app`, `@react-native-firebase/messaging`: lấy token FCM, nhận tin.
- `expo-notifications`: kênh thông báo Android, xin quyền, hiển thị khi app đang mở.
- `expo-build-properties` (nếu cần): iOS `useFrameworks: "static"` theo yêu cầu của React Native Firebase.

Khai báo plugin `@react-native-firebase/app`, `@react-native-firebase/messaging` trong `app.json`, cùng `android.googleServicesFile: "./google-services.json"` và `ios.googleServicesFile: "./GoogleService-Info.plist"`.

### 3.2 Android

1. Firebase Console → Project settings → app Android `com.frauddetection.app` → tải `google-services.json` (đã có), đặt ở gốc app.
2. Android 13 trở lên phải xin quyền `POST_NOTIFICATIONS`. Tạo kênh trước khi lấy token, nếu không hệ điều hành không hiện hộp xin quyền:
   ```ts
   await Notifications.setNotificationChannelAsync('transfers', {
     name: 'Giao dịch',
     importance: Notifications.AndroidImportance.HIGH,
   });
   ```
3. Tin từ backend (P6) gửi kèm `android.notification.channel_id = "transfers"`.

### 3.3 iOS (Quang làm)

1. Apple Developer → **Certificates, IDs & Profiles → Keys** → tạo key có **Apple Push Notifications service (APNs)**, tải file `.p8` (chỉ tải được một lần), ghi lại **Key ID** và **Team ID**.
2. Firebase Console → Project settings → **Cloud Messaging** → app iOS → **APNs Authentication Key** → upload file `.p8` kèm Key ID, Team ID. File `.p8` giữ riêng, không gửi qua chat, không commit.
3. App ID `com.frauddetection.app` bật capability **Push Notifications**; trong Xcode / config bật **Background Modes → Remote notifications**.
4. Tải `GoogleService-Info.plist` (đã có), đặt ở gốc app.
5. Push chỉ chạy trên **máy thật** (simulator không nhận push từ APNs qua FCM một cách đáng tin cậy).

### 3.4 Trong app (P7)

1. Sau khi đăng nhập: tạo kênh (Android) → xin quyền (`Notifications.requestPermissionsAsync()` hoặc `requestPermission` của messaging) → lấy token FCM (`getToken`) → gửi lên backend (API đăng ký thiết bị làm ở P6).
2. Theo dõi đổi token (`onTokenRefresh`) và gửi lại; khi đăng xuất thì báo backend xoá token của thiết bị.
3. Tin đến khi app đang mở: `onMessage` → tự hiển thị bằng `expo-notifications`. Khi app ở nền / đã tắt: hệ điều hành tự hiện phần `notification`; xử lý dữ liệu bằng `setBackgroundMessageHandler`, đăng ký trong file entry trước `registerComponent`.

### 3.5 Backend (P6)

1. Firebase Console → Project settings → **Service accounts** → **Generate new private key** → file JSON. Trang này có đoạn code mẫu "Admin SDK" theo từng ngôn ngữ (Java, Node…); backend **không dùng** Admin SDK, chỉ cần file JSON. File JSON giống nhau dù chọn ngôn ngữ nào.
2. File này là bí mật: đặt ngoài repo, không gửi qua chat, không commit. Chỉ **worker** cần nó; api không gửi push.
3. Biến môi trường của worker (`.env` hoặc môi trường thật):

   | Biến | Giá trị |
   | --- | --- |
   | `PUSH_PROVIDER` | `log` (mặc định: chỉ ghi log, không gửi) hoặc `fcm` |
   | `FIREBASE_PROJECT_ID` | `fraud-detection-515704` |
   | `FIREBASE_SERVICE_ACCOUNT_FILE` | đường dẫn tuyệt đối tới file JSON |
   | `FCM_VALIDATE_ONLY` | `true` thì FCM chỉ kiểm request, không giao tin (dùng để smoke). Mặc định `false` |

   `PUSH_PROVIDER=fcm` mà thiếu project hoặc file không đọc được thì worker không khởi động và báo tên biến.
4. Backend gọi FCM HTTP v1 (`POST https://fcm.googleapis.com/v1/projects/fraud-detection-515704/messages:send`) bằng access token OAuth2 lấy từ file service account (scope `firebase.messaging`).
5. API cho app:

   | Route | Body | Kết quả |
   | --- | --- | --- |
   | `POST /v1/devices` | `token`, `platform` (`ANDROID` \| `IOS`) | 204. Gọi sau mỗi lần đăng nhập và khi `onTokenRefresh`. Token đang thuộc tài khoản khác thì chuyển sang tài khoản đang đăng nhập. Tối đa 10 máy / tài khoản, quá thì bỏ máy lâu không thấy nhất |
   | `DELETE /v1/devices` | `token` | 204. Gọi khi đăng xuất, **trước** khi xoá refresh token |
   | `POST /v1/devices/test` | — | 202, gửi thông báo `TEST` tới máy của chính mình; 3 lần / phút |

   Token sai dạng hoặc platform khác `ANDROID` / `IOS` → 400 `VALIDATION_FAILED`, `errors[].code` là `DEVICE_TOKEN_INVALID` / `PLATFORM_INVALID`.
6. Tin gửi tới máy có `notification.title` / `body` tiếng Việt, Android `channel_id = "transfers"` priority HIGH, iOS `apns-priority: 10`, và `data = { type, eventId }`. Loại tin hiện có: `SECURITY_PASSWORD_CHANGED`, `SECURITY_GOOGLE_LINKED`, `TEST`; tin giao dịch thêm ở phần chuyển tiền. App dùng `data.type` để mở đúng màn hình.
7. Token FCM báo đã chết (`UNREGISTERED`, hoặc `INVALID_ARGUMENT` do token) thì worker tự xoá. Lỗi tạm (429 / 5xx / timeout) thử lại 3 lần (1 s, 2 s, 4 s); vẫn lỗi thì tin vào hàng `worker.notifications.dlq` để xem lại.

## 4. Kiểm tra nhanh

| Bước | Kết quả mong đợi |
| --- | --- |
| `POST /v1/auth/google/start` | 200, có `challengeId`, `nonce` |
| Đăng nhập Google trên Android dev build | `POST /v1/auth/google` trả 201 lần đầu, 200 lần sau |
| Như trên trên iOS | như Android |
| Đăng nhập bằng email đã đăng ký bằng mật khẩu | 200, cùng `user.id` |
| Gửi tin thử từ Firebase Console → Messaging tới token của máy | Android và iOS đều hiện thông báo |
| App gọi `POST /v1/devices` rồi `POST /v1/devices/test` (worker chạy với `PUSH_PROVIDER=fcm`) | máy hiện "Thông báo thử" |
