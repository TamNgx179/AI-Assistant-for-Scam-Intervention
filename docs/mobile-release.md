# Phát hành app Android: APK tải bằng link (Part 23)

Mỗi lần merge vào `main` có thay đổi trong `apps/mobile/**`, workflow **CD** tự build một APK ký bằng khoá release và đăng lên:

- **Trang tải:** `https://<SITE_HOST>/app/` (hiện tại https://18-136-182-249.sslip.io/app/), có nút **Tải về**, mã QR, hướng dẫn cài và SHA-256.
- **APK:** `https://<SITE_HOST>/app/secure-shark-<versionName>-<versionCode>.apk`. Server giữ 3 bản gần nhất.
- **`latest.json`:** `https://<SITE_HOST>/app/latest.json`. App đọc file này để biết có bản mới.

Link công khai: ai có link đều tải được. APK không chứa bí mật (URL server và Web client ID là giá trị công khai), và người dùng vẫn phải đăng nhập.

## 1. Luồng trong CD

```
changes      (máy GitHub)  apps/mobile có đổi so với lần merge trước? (hoặc Run workflow với force_android)
  ▼ có
android      (máy GitHub)  npm ci → expo prebuild → gradlew assembleRelease (ký release)
                           → kiểm bundle chứa đúng URL server → apksigner: không phải khoá debug
                           → latest.json + release.env + qr.svg → artifact "android-apk"
  ▼
publish-apk  (runner EC2)  deploy/scripts/publish-apk.sh → ~/secure-shark/downloads/
  ▼
smoke        (máy GitHub)  /app/, latest.json (no-cache), tải APK, so SHA-256
```

- Merge chỉ sửa backend: `android` và `publish-apk` bị bỏ qua, bản đang đăng giữ nguyên.
- `android` lỗi (thiếu secret, Gradle lỗi, ký sai): không đăng gì, bản cũ giữ nguyên, backend **vẫn được deploy**, nhưng run báo đỏ để người làm thấy.
- `publish-apk.sh` chép APK, kiểm SHA-256, rồi mới thay `latest.json` (ghi file tạm rồi `mv`). Bị ngắt giữa chừng thì bản cũ vẫn chạy. Không bao giờ thay bằng versionCode nhỏ hơn.
- `~/secure-shark/downloads/` nằm ngoài `site/`. `apply-bundle.sh` làm rỗng `site/` mỗi lần deploy nhưng không đụng tới thư mục này. Trang tải nằm ở `~/secure-shark/app-page/` và đi theo mỗi bundle.
- Một lần build APK tốn khoảng 15–25 phút Actions (gói Free của repo private có 2.000 phút / tháng).

## 2. Số phiên bản

| Giá trị | Lấy từ | Ghi chú |
| --- | --- | --- |
| `versionName` (hiện trên trang tải và hộp thoại) | `version` trong `apps/mobile/package.json` | Sửa tay khi muốn đổi số (bắt đầu `1.0.0`) |
| `versionCode` | `APP_BUILD_NUMBER` = số lần chạy workflow CD (`github.run_number`) | Chỉ tăng. Có khoảng trống khi một merge không build APK, không sao |
| `minSupportedVersionCode` | `apps/mobile/release.json` | Bản cài có versionCode nhỏ hơn số này bị **bắt buộc cập nhật** |
| `notes` | `apps/mobile/release.json` | Ghi chú phiên bản tiếng Việt, tối đa 500 ký tự |

Muốn ép mọi người lên bản mới (ví dụ API đổi không tương thích): đặt `minSupportedVersionCode` bằng versionCode của bản sắp phát hành, sửa `notes`, merge.

Build tay trên máy dev không đặt `APP_BUILD_NUMBER` thì versionCode là 1.

## 3. App tự báo bản mới

`apps/mobile/src/features/update/`:
- App đọc `latest.json` khi mở và mỗi lần quay lại foreground, tối đa 1 lần / 6 giờ. Riêng khi đang bị bắt buộc cập nhật thì lần nào quay lại cũng kiểm.
- Bản cài cũ hơn → hộp thoại **"Có bản mới …"** kèm ghi chú, nút **Cập nhật** (mở trình duyệt tải APK, Android hỏi cài) và **Để sau** (không hỏi lại bản đó tới lần mở app sau). Hộp thoại chờ khi người dùng đang ở màn chuyển tiền, chat xác minh, nhập PIN.
- Bản cài dưới `minSupportedVersionCode` → màn **"Cần cập nhật ứng dụng"** che toàn bộ app, nút Back không thoát được.
- Không có mạng, `latest.json` lỗi, hoặc `apkUrl` không nằm dưới `/app/` của chính server API → không hiện gì, app chạy bình thường.
- Chỉ chạy trên Android bản build thật. Không chạy trên iOS (cập nhật qua kênh của iOS, P24), trong Expo Go hay bản dev.
- Số build của bản đang cài được đọc bằng `expo-constants` (`extra.buildNumber`). `app.config.ts` đặt giá trị này và `android.versionCode` từ cùng một biến trong cùng một lần build, nên hai số luôn khớp. Nhóm chọn cách này để không phải cài thêm `expo-application`.

## 4. Thiết lập một lần (người giữ khoá làm)

### 4.1 Tạo khoá ký release

Trên máy của người giữ khoá (JDK có sẵn `keytool`):

```bash
keytool -genkeypair -v -storetype PKCS12 -keystore secure-shark-release.jks \
  -alias secure-shark -keyalg RSA -keysize 2048 -validity 10000
```

- Lệnh hỏi mật khẩu keystore và thông tin chủ khoá. Chọn mật khẩu mạnh và ghi vào trình quản lý mật khẩu.
- **Sao lưu file `.jks` và mật khẩu ở ít nhất hai nơi an toàn.** Mất khoá thì không cài đè được nữa: mọi người phải gỡ app (mất đăng nhập) để cài bản ký bằng khoá mới.
- Không bao giờ đặt file `.jks` trong repo. `apps/mobile/.gitignore` chặn `*.jks` và `*.keystore`, nhưng chỉ trong `apps/mobile`: giữ file ở ngoài thư mục repo.

### 4.2 Secrets và Variables trên GitHub

Repo → **Settings → Secrets and variables → Actions**.

Tab **Secrets** → **New repository secret**:

| Tên | Giá trị |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Nội dung file `.jks` dạng base64 một dòng: `base64 -w0 secure-shark-release.jks` (Git Bash / Linux) hoặc `[Convert]::ToBase64String([IO.File]::ReadAllBytes('secure-shark-release.jks'))` (PowerShell) |
| `ANDROID_KEYSTORE_PASSWORD` | Mật khẩu keystore |
| `ANDROID_KEY_ALIAS` | `secure-shark` (alias đã chọn ở 4.1) |
| `ANDROID_KEY_PASSWORD` | Mật khẩu của khoá (PKCS12 thì giống mật khẩu keystore) |
| `GOOGLE_SERVICES_JSON_BASE64` | File `google-services.json` của Firebase dạng base64 một dòng |

Tab **Variables** (giá trị công khai):

| Tên | Giá trị |
| --- | --- |
| `SITE_HOST` | `18-136-182-249.sslip.io` (đã có) |
| `EXPO_PUBLIC_GOOGLE_WEB_CLIENT_ID` | Web client ID ở `docs/mobile-setup.md` mục 1 |

Thiếu bất kỳ giá trị nào thì job `android` dừng ngay ở bước "Secrets and variables are set" và in **tên** biến còn thiếu.

### 4.3 SHA-1 của khoá release cho Google Sign-In

Google chỉ cho đăng nhập khi SHA-1 của khoá ký đã có trong client Android, nếu không sẽ trả `DEVELOPER_ERROR`.
1. Lấy SHA-1: `keytool -list -v -keystore secure-shark-release.jks -alias secure-shark`, hoặc xem log của job `android`, bước "Check the APK": dòng `certificate SHA-1 digest` (giá trị công khai).
2. Google Cloud Console → **APIs & Services → Credentials** → client **Android** của `com.frauddetection.app` → thêm SHA-1 đó. Giữ SHA-1 debug cho bản dev. Chi tiết ở `docs/mobile-setup.md` mục 2.3.

Firebase Cloud Messaging không cần SHA-1.

### 4.4 Lần phát hành đầu

- Gỡ các bản thử đang cài (ký bằng khoá debug) **một lần**. Android không cho cài đè khi chữ ký khác.
- Sau khi nhập secret, chạy tay: Actions → **CD** → **Run workflow** trên `main`, tích **force_android**.

## 5. Tải và cài trên điện thoại

1. Mở `https://<SITE_HOST>/app/` trên điện thoại Android, hoặc quét mã QR trên trang đó bằng máy tính.
2. Bấm **Tải về**. Chrome cảnh báo "Tệp có thể gây hại" với mọi APK tải ngoài Play: chọn **Vẫn tải xuống**.
3. Mở tệp vừa tải (thông báo tải xong, hoặc ứng dụng Tệp → Tải xuống). Nếu Android hỏi, cho phép **cài ứng dụng không rõ nguồn gốc** cho nguồn đó (Cài đặt → Ứng dụng → Truy cập đặc biệt → Cài ứng dụng không rõ nguồn gốc).
4. Chọn **Cài đặt**, hoặc **Cập nhật** nếu đã có bản trước (Android nhận ra cùng chữ ký và giữ dữ liệu).
5. Google Play Protect có thể đề nghị **Quét ứng dụng** (gửi APK cho Google kiểm tra) hoặc **Cài đặt mà không quét**. Chọn cách thứ hai thì máy có thể hỏi mật mã khoá màn hình.

Lần sau app tự báo khi có bản mới; cài đè giữ nguyên dữ liệu và đăng nhập. Hộp thoại ghi cả tên phiên bản và số bản, ví dụ "Có bản mới 1.0.0 (bản 12)", vì mỗi lần merge chỉ tăng số bản.

Kiểm phiên bản đang cài: Cài đặt → Ứng dụng → Secure Shark → phần phiên bản; hoặc so SHA-256 của file tải về với dòng SHA-256 trên trang tải.

## 6. Khi lỗi

| Hiện tượng | Cách xử lý |
| --- | --- |
| Job `android` dừng ở "Secrets and variables are set" | Nhập secret / variable có tên in trong log (mục 4.2) |
| "the APK is signed with the debug key" | Secret khoá sai hoặc rỗng; kiểm `ANDROID_KEYSTORE_BASE64` là base64 của đúng file |
| "the JS bundle does not contain https://…" | `SITE_HOST` sai, hoặc bundle dùng lại giá trị cũ (xem bẫy ở mục 7) |
| Android báo "Ứng dụng chưa được cài đặt" khi cài đè | Bản đang cài ký bằng khoá khác (bản debug cũ): gỡ một lần rồi cài lại |
| Đăng nhập Google báo `DEVELOPER_ERROR` | Thiếu SHA-1 khoá release trong client Android (mục 4.3) |
| `/app/` báo "Chưa có bản phát hành" | Chưa có lần publish nào thành công: chạy CD với `force_android` |
| Bản mới bị lỗi, muốn quay lại | Revert commit lỗi trên `main` (qua PR) và merge. CD build lại code cũ với versionCode **lớn hơn**, nên app đang cài bản lỗi được báo cập nhật và cài đè được. Android không cho cài bản có versionCode nhỏ hơn, nên không đăng lại APK cũ |

Kiểm thủ công: `bash deploy/scripts/smoke.sh https://<SITE_HOST>` (có phần `/app/`, tải APK và so SHA-256).

## 7. Build release trên máy dev (không đăng)

```bash
cd apps/mobile
# PowerShell: $env:EXPO_PUBLIC_API_URL='https://18-136-182-249.sslip.io' ...
export EXPO_PUBLIC_API_URL=https://18-136-182-249.sslip.io
export EXPO_PUBLIC_GOOGLE_WEB_CLIENT_ID=<Web client ID>
export GOOGLE_SERVICES_FILE=/đường/dẫn/google-services.json
npx expo prebuild -p android --clean
cd android
rm -rf app/build/generated/assets app/build/intermediates/assets   # không giữ bundle có URL cũ
rm -rf "${TMPDIR:-/tmp}"/metro-*        # Windows: Remove-Item -Recurse $env:TEMP\metro-cache
./gradlew assembleRelease
```

- Không đặt `ANDROID_KEYSTORE_FILE` thì APK ký bằng khoá debug (như trước P23). Đặt cả 4 biến `ANDROID_KEYSTORE_FILE`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` thì ký release (plugin `apps/mobile/plugins/with-release-signing.js`, mật khẩu chỉ đọc từ biến môi trường lúc Gradle chạy, không ghi vào file).
- **Bẫy đã gặp (hai lớp):**
  - Gradle có thể coi bundle JS cũ là `UP-TO-DATE` khi chỉ đổi `EXPO_PUBLIC_*`. Lệnh `rm` ở trên xoá bundle đã sinh.
  - **Cache của Metro** (thư mục `metro-cache` trong thư mục tạm của hệ thống) giữ các file đã transform, và giá trị `EXPO_PUBLIC_*` được nhúng ngay lúc transform. Cache này sống qua cả `prebuild --clean`. Khi kiểm P23 (bằng chứng: `.harness/tasks/p23-android-release/bundle-env-swap.txt`):
    - không đặt `CI`: bundle đổi đúng theo URL mỗi lần;
    - **đặt `CI=1` (GitHub Actions luôn đặt `CI=true`)**: bundle giữ URL của lần bundle trước, kể cả với `--reset-cache`. Một APK build sau buổi chạy dev đã trỏ tới `http://127.0.0.1:18080`;
    - xoá thư mục `metro-cache` trước mỗi lần bundle: đúng URL mỗi lần.
  - Vì vậy: luôn xoá thư mục `metro-cache` trước khi build release (lệnh ở trên). Job CD cũng xoá nó (máy GitHub mới tinh vốn không có cache), rồi `grep` URL server trong bundle và dừng nếu không thấy.
