# CI/CD với GitHub Actions (Part 21–23)

Hai workflow riêng, hiện thành hai mục **CI** và **CD** trong tab Actions:

```
CI  (.github/workflows/ci.yml)    push lên feat/**, hoặc PR vào main          (máy của GitHub)
  ├─ backend     ./gradlew test (Testcontainers) + contract test với stub thật
  ├─ stub        node --test
  ├─ mobile      tsc --noEmit + jest
  └─ review-web  tsc + vitest + vite build

CD  (.github/workflows/cd.yml)    commit vào main (merge PR), hoặc bấm Run workflow
  bundle   (máy GitHub)  build JAR + web, đóng gói deploy/build/bundle → artifact "deploy-bundle"
     ▼
  deploy   (runner trên chính EC2)  tải artifact → apply-bundle.sh → kiểm BUNDLE_ID = commit vừa merge
     ▼
  smoke    (máy GitHub)  smoke.sh https://<SITE_HOST> từ bên ngoài

  changes → android → publish-apk  (P23, chỉ khi apps/mobile đổi; chạy song song với bundle/deploy)
  android      (máy GitHub)  build APK ký release → artifact "android-apk"
  publish-apk  (runner EC2)  publish-apk.sh → ~/secure-shark/downloads → https://<SITE_HOST>/app/
  smoke chờ cả deploy và publish-apk; APK lỗi không chặn deploy backend nhưng làm run đỏ
```
Chi tiết phần Android, khoá ký và các secret: [docs/mobile-release.md](mobile-release.md).

- **CI** chỉ chạy test, không bao giờ chạm tới server. Một job đỏ thì cả run đỏ.
- **CD** **không chạy lại test** (quyết định của nhóm từ P22): commit vào `main` chỉ đến từ PR đã có CI xanh, nên merge xong là deploy luôn (khoảng 5 phút thay vì 16).
- **Quy tắc bắt buộc: chỉ bấm Merge khi PR có dấu tích xanh của CI, và không push thẳng lên `main`.** Repo private trên gói GitHub Free không bật được branch protection, nên GitHub sẽ không chặn: merge một PR đỏ hoặc push thẳng lên `main` sẽ đưa code chưa test lên server ngay.
- Deploy dùng **GitHub self-hosted runner** cài trên EC2. Runner tự gọi ra GitHub qua HTTPS (443) để nhận việc: **không mở cổng nào, không có khoá SSH hay khoá AWS nào trong GitHub**, không cần quyền IAM (tài khoản AWS hackathon không có quyền này).
- Build vẫn chạy trên máy của GitHub; server chỉ nhận gói và chạy `deploy/scripts/apply-bundle.sh` (giống hệt deploy tay bằng `ship.sh`).
- Mỗi lần chỉ một deploy (`concurrency: deploy-production`); merge dồn thì lần sau chờ lần trước.
- GitHub khuyên chỉ dùng self-hosted runner với **repo private**: repo này đang private. Nếu chuyển repo sang public, gỡ runner trước (mục 4).

## 1. Cài runner trên EC2 (một lần)

1. Trên GitHub: repo → **Settings → Actions → Runners → New self-hosted runner** → chọn **Linux**, **ARM64**. Trang sẽ hiện các lệnh mẫu; chỉ cần **copy token** trong dòng `./config.sh --url … --token XXXXX` (token dùng một lần, hết hạn sau 1 giờ). Không cần chạy các lệnh mẫu.
2. Từ máy có quyền SSH (thư mục gốc repo, Git Bash):

   ```bash
   scp -i ~/.ssh/secure-shark.pem deploy/scripts/install-runner.sh ubuntu@18.136.182.249:
   ssh -t -i ~/.ssh/secure-shark.pem ubuntu@18.136.182.249 'bash ~/install-runner.sh'
   ```

   Script tải runner v2.338.2 (arm64), **kiểm SHA-256** với giá trị GitHub công bố (sai thì dừng), hỏi token (gõ không hiện ra, không lưu lại), đăng ký runner tên `secure-shark-ec2` với nhãn `secure-shark-prod`, cài thành service systemd chạy bằng user `ubuntu` (tự bật khi máy khởi động lại), và cấu hình `needrestart` không khởi động lại runner giữa chừng.
3. Kiểm tra: GitHub → Settings → Actions → Runners: `secure-shark-ec2` **Idle** (xanh). Trên server: `cd ~/actions-runner && sudo ./svc.sh status`.

## 2. Biến trên GitHub (một lần)

Repo → **Settings → Secrets and variables → Actions → tab Variables** → **New repository variable**:

| Tên | Giá trị |
| --- | --- |
| `SITE_HOST` | `18-136-182-249.sslip.io` |

`SITE_HOST` cho job smoke và địa chỉ server trong APK. Từ P23 có thêm variable `EXPO_PUBLIC_GOOGLE_WEB_CLIENT_ID` và 5 secret cho việc build APK (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`, `GOOGLE_SERVICES_JSON_BASE64`): xem [docs/mobile-release.md](mobile-release.md) mục 4.2. Thiếu chúng thì chỉ job `android` đỏ, deploy backend vẫn chạy.

**Chặn merge khi CI đỏ:** repo private trên gói GitHub Free nên chưa bật được branch protection cho `main` (cần GitHub Pro hoặc repo public). Vì CD không chạy lại test, cả nhóm **chỉ bấm Merge khi PR có dấu tích xanh của CI** (xem quy tắc ở đầu trang).

**Phút chạy:** gói Free cho repo private có 2.000 phút/tháng. Một lần CI khoảng 10–12 phút (backend nhiều nhất); CD (bundle + smoke) khoảng 2–3 phút; merge có thay đổi `apps/mobile/**` thêm khoảng 15–25 phút cho job `android`. Job deploy chạy trên runner của mình nên **không tính phút**. Push liên tục lên cùng nhánh tự huỷ run CI cũ.

## 3. Mỗi ngày làm việc
- Làm trên nhánh `feat/...`, push: CI chạy (tab **Actions** hoặc dấu tích cạnh commit).
- Mở PR vào `main`: CI chạy lại trên PR. Xanh → merge (merge commit).
- Sau khi merge: workflow **CD** chạy **Build the deploy bundle → Deploy on EC2 → Smoke test** (không chạy lại test). Thành công khi bước "Server runs this commit" khớp SHA vừa merge và smoke qua hết. Mở `https://18-136-182-249.sslip.io`.
- Deploy lại bản `main` hiện tại (ví dụ sau khi khởi động lại server): Actions → **CD** → **Run workflow** trên nhánh `main`.
- Deploy tay vẫn dùng được: `bash deploy/scripts/ship.sh ubuntu@18.136.182.249 -i ~/.ssh/secure-shark.pem`.

## 4. Quản lý runner

| Việc | Lệnh trên server (`cd ~/actions-runner`) |
| --- | --- |
| Xem trạng thái | `sudo ./svc.sh status` |
| Khởi động lại | `sudo ./svc.sh stop && sudo ./svc.sh start` |
| Xem log | `journalctl -u 'actions.runner.*' -n 100 --no-pager` |
| Cập nhật | Runner tự cập nhật khi GitHub phát hành bản mới; không cần làm gì |
| Gỡ hẳn | `sudo ./svc.sh stop && sudo ./svc.sh uninstall`, rồi lấy **remove token** ở Settings → Runners → runner → Remove, chạy `./config.sh remove --token <token>` |

Runner dùng thêm khoảng 100–200 MB RAM (đo được ghi ở `docs/deploy.md`, mục bộ nhớ). Thư mục làm việc `~/actions-runner/_work` được dọn sau mỗi lần deploy.

## 5. Khi bị đỏ

| Job / bước | Xem gì | Xử lý |
| --- | --- | --- |
| backend | Bước "Failed tests" in tên test và lỗi | Chạy lại ở máy: `cd apps/platform && ./gradlew test --tests '<Tên>'` (cần Docker Desktop) |
| backend "Contract test was not skipped" | Stub không chạy được | Kiểm `stubs/ai-stub/package-lock.json` và `proto/ai/v1/risk.proto` |
| mobile / review-web | Log tsc / jest / vitest | `npx tsc --noEmit`, `npx jest <file>` ở máy |
| bundle | Log Gradle / Vite | Build ở máy: `bash deploy/scripts/ship.sh --bundle-only` |
| deploy đứng ở "Waiting for a runner" | Runner offline | GitHub → Settings → Runners; trên server `sudo ./svc.sh status`, khởi động lại (mục 4); máy EC2 có đang chạy không |
| deploy "Apply the bundle" | Log của `apply-bundle.sh`, `docker compose ps` | Thường do container không healthy: xem `docs/deploy.md` mục 6. Server vẫn giữ JAR trước (`platform.prev.jar`) |
| deploy "Server runs this commit" | SHA khác nhau | Bundle cũ được áp dụng: chạy lại job (Re-run) |
| smoke | Dòng FAIL | Như `docs/deploy.md` mục 4; quay lại bản trước: `bash deploy/scripts/rollback.sh ubuntu@18.136.182.249 -i ~/.ssh/secure-shark.pem`, hoặc Revert commit trên GitHub để deploy lại bản cũ |
| smoke "SITE_HOST is missing" | Biến chưa tạo | Mục 2 |

Chạy lại: tab Actions → run đỏ → **Re-run failed jobs**. Chạy tay: Actions → **CI** hoặc **CD** → **Run workflow** (CD chỉ deploy khi chọn nhánh `main`).

## 6. Giới hạn đã biết
- Ai push được lên `main` thì chạy được lệnh trên server thông qua workflow: chỉ thêm người tin cậy làm collaborator, và chỉ merge sau review.
- Runner chạy bằng user `ubuntu` (thuộc nhóm `docker`), cùng quyền như deploy tay.
- Rollback tự động khi smoke lỗi chưa làm: chạy `rollback.sh` hoặc revert commit.
