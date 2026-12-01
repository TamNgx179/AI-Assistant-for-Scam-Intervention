# CI/CD với GitHub Actions (Part 21)

File: [`.github/workflows/ci.yml`](../.github/workflows/ci.yml). Một workflow tên **CI/CD**.

```
push lên main / feat/**, hoặc PR vào main            (máy của GitHub)
  ├─ backend     ./gradlew test (Testcontainers) + contract test với stub thật
  ├─ stub        node --test
  ├─ mobile      tsc --noEmit + jest
  └─ review-web  tsc + vitest + vite build
        │ cả 4 xanh, và là push lên main
        ▼
  bundle   (máy GitHub)  build JAR + web, đóng gói deploy/build/bundle → artifact "deploy-bundle"
        ▼
  deploy   (runner trên chính EC2)  tải artifact → apply-bundle.sh → kiểm BUNDLE_ID = commit vừa merge
        ▼
  smoke    (máy GitHub)  smoke.sh https://<SITE_HOST> từ bên ngoài
```

- **CI** chạy cho mọi push lên `main`, `feat/**` và mọi PR vào `main`. Một job đỏ thì cả run đỏ: không merge khi đỏ.
- **CD** chỉ chạy khi có commit vào `main` (merge PR) và CI xanh. PR và nhánh `feat/**` không bao giờ chạm tới server.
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

Chỉ cần một biến này (job smoke dùng). Không có Secret nào.

**Chặn merge khi CI đỏ:** repo private trên gói GitHub Free nên chưa bật được branch protection cho `main` (cần GitHub Pro hoặc repo public). Cả nhóm thống nhất chỉ bấm Merge khi PR có dấu tích xanh của **CI/CD**.

**Phút chạy:** gói Free cho repo private có 2.000 phút/tháng. Một lần CI khoảng 10–12 phút (backend nhiều nhất), bundle + smoke thêm khoảng 5 phút. Job deploy chạy trên runner của mình nên **không tính phút**. Push liên tục lên cùng nhánh tự huỷ run cũ (trừ `main`).

## 3. Mỗi ngày làm việc
- Làm trên nhánh `feat/...`, push: CI chạy (tab **Actions** hoặc dấu tích cạnh commit).
- Mở PR vào `main`: CI chạy lại trên PR. Xanh → merge (merge commit).
- Sau khi merge: **Build the deploy bundle → Deploy on EC2 → Smoke test**. Thành công khi bước "Server runs this commit" khớp SHA vừa merge và smoke qua hết. Mở `https://18-136-182-249.sslip.io`.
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

Chạy lại: tab Actions → run đỏ → **Re-run failed jobs**. Chạy tay CI: Actions → CI/CD → **Run workflow** (deploy chỉ chạy với push lên `main`).

## 6. Giới hạn đã biết
- Ai push được lên `main` thì chạy được lệnh trên server thông qua workflow: chỉ thêm người tin cậy làm collaborator, và chỉ merge sau review.
- Runner chạy bằng user `ubuntu` (thuộc nhóm `docker`), cùng quyền như deploy tay.
- Rollback tự động khi smoke lỗi chưa làm: chạy `rollback.sh` hoặc revert commit.
