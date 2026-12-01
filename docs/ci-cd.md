# CI/CD với GitHub Actions (Part 21)

File: [`.github/workflows/ci.yml`](../.github/workflows/ci.yml). Một workflow tên **CI/CD** gồm 5 job.

```
push lên main / feat/**, hoặc PR vào main
  ├─ backend     ./gradlew test (Testcontainers: Postgres, Redis, RabbitMQ) + contract test với stub thật
  ├─ stub        node --test
  ├─ mobile      tsc --noEmit + jest
  └─ review-web  tsc + vitest + vite build
        │ cả 4 xanh, và là push lên main
        ▼
  deploy   build bundle → GitHub OIDC → AWS role → S3 → SSM Run Command trên EC2 → smoke https://<host>
```

- **CI** chạy cho mọi push lên `main` và `feat/**`, và mọi pull request vào `main`. Một job đỏ thì cả run đỏ: không merge khi đỏ.
- **CD** chỉ chạy khi có commit vào `main` (merge PR) và CI xanh. PR, kể cả PR từ fork, không bao giờ deploy và không nhận secret.
- Không có khoá AWS hay khoá SSH nào nằm trong GitHub. GitHub chứng minh danh tính với AWS bằng OIDC; AWS chỉ cho nhánh `main` của repo này đóng vai role deploy. Không mở cổng 22 cho Internet: lệnh deploy đi qua AWS Systems Manager.
- Mỗi lần chỉ một deploy chạy (`concurrency: deploy-production`); merge dồn thì lần sau chờ lần trước.
- Deploy tự động và deploy tay (`deploy/scripts/ship.sh`) cùng chạy `deploy/scripts/apply-bundle.sh` trên server, nên kết quả như nhau.

## 1. Việc làm một lần trên AWS Console (người có tài khoản AWS tự làm)

Vùng: **ap-southeast-1 (Singapore)**. Thay `<ACCOUNT_ID>` (12 số, góc phải trên cùng của Console), `<BUCKET>` và `<INSTANCE_ID>` bằng giá trị của bạn.

### 1.1 S3 bucket chứa bundle
S3 → Create bucket:
- Tên: `secure-shark-deploy-<chuỗi ngẫu nhiên>` (tên bucket là duy nhất toàn cầu), vùng ap-southeast-1.
- **Block all public access**: để bật (mặc định).
- Sau khi tạo: tab Management → Create lifecycle rule → tên `expire-bundles`, prefix `bundles/`, "Expire current versions of objects" sau **7** ngày. Bundle khoảng 90 MB, nên chi phí gần như bằng 0.

### 1.2 Cho EC2 nhận lệnh từ Systems Manager
1. IAM → Roles → Create role → Trusted entity **AWS service**, use case **EC2** → Next.
2. Permissions: tìm và chọn **AmazonSSMManagedInstanceCore** → Next → tên `secure-shark-ec2-ssm` → Create.
3. EC2 → Instances → chọn máy → Actions → Security → **Modify IAM role** → chọn `secure-shark-ec2-ssm` → Update.
4. Chờ 2–5 phút rồi mở **Systems Manager → Fleet Manager**: máy phải hiện **Online**. Nếu không: SSH vào máy và chạy `sudo snap services amazon-ssm-agent` (phải là `active`); nếu chưa chạy: `sudo snap start amazon-ssm-agent`.
5. Ghi lại **Instance ID** (dạng `i-0abc…`), đây là `<INSTANCE_ID>`.

Không cần mở cổng nào thêm: SSM Agent tự gọi ra ngoài bằng HTTPS (443).

### 1.3 Cho GitHub đăng nhập AWS bằng OIDC
IAM → Identity providers → **Add provider**:
- Provider type: **OpenID Connect**
- Provider URL: `https://token.actions.githubusercontent.com`
- Audience: `sts.amazonaws.com`

### 1.4 Role deploy cho GitHub Actions
IAM → Roles → Create role → Trusted entity **Web identity**:
- Identity provider: `token.actions.githubusercontent.com`, Audience: `sts.amazonaws.com`
- GitHub organization: `TamNgx179`, GitHub repository: `AI-Assistant-for-Scam-Intervention`, GitHub branch: `main`
- Next, bỏ qua bước chọn policy, tên `secure-shark-github-deploy` → Create.

Mở role vừa tạo → tab **Trust relationships** → kiểm tra điều kiện `token.actions.githubusercontent.com:sub` là
`repo:TamNgx179/AI-Assistant-for-Scam-Intervention:ref:refs/heads/main` và `:aud` là `sts.amazonaws.com`.
(Repo tạo sau 15/07/2026 có thể dùng dạng `repo:TamNgx179@…/…@…:ref:refs/heads/main`; nếu deploy báo "Not authorized to perform sts:AssumeRoleWithWebIdentity", xem mục 4.)

Tab **Permissions** → Add permissions → **Create inline policy** → JSON, dán và thay giá trị:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    { "Sid": "Bundles", "Effect": "Allow", "Action": ["s3:PutObject", "s3:GetObject"],
      "Resource": "arn:aws:s3:::<BUCKET>/bundles/*" },
    { "Sid": "RunOnTheServer", "Effect": "Allow", "Action": "ssm:SendCommand",
      "Resource": [
        "arn:aws:ssm:ap-southeast-1::document/AWS-RunShellScript",
        "arn:aws:ec2:ap-southeast-1:<ACCOUNT_ID>:instance/<INSTANCE_ID>"
      ] },
    { "Sid": "ReadCommandResults", "Effect": "Allow",
      "Action": ["ssm:GetCommandInvocation", "ssm:ListCommandInvocations"], "Resource": "*" }
  ]
}
```

Tên policy `deploy-secure-shark` → Create. Ghi lại **ARN** của role (dạng `arn:aws:iam::<ACCOUNT_ID>:role/secure-shark-github-deploy`).

Role chỉ làm được ba việc: ghi/đọc bundle trong `bundles/` của đúng bucket, gửi lệnh shell tới đúng một máy, đọc kết quả lệnh.

## 2. Việc làm một lần trên GitHub

Repo → **Settings → Secrets and variables → Actions → tab Variables** → New repository variable. Đây là **Variables**, không phải Secrets, vì không có giá trị nào là bí mật:

| Tên | Giá trị |
| --- | --- |
| `AWS_REGION` | `ap-southeast-1` |
| `AWS_DEPLOY_ROLE_ARN` | ARN role ở mục 1.4 |
| `DEPLOY_BUCKET` | tên bucket ở mục 1.1 |
| `EC2_INSTANCE_ID` | `<INSTANCE_ID>` ở mục 1.2 |
| `SITE_HOST` | `18-136-182-249.sslip.io` (giống `SITE_HOST` trong `.env.prod`) |

Thiếu biến nào thì job deploy dừng ngay ở bước "Check deploy settings" và ghi tên biến thiếu.

**Chặn merge khi CI đỏ:** repo đang private trên gói GitHub Free, nên branch protection / ruleset cho `main` chưa bật được (cần GitHub Pro hoặc repo public). Trong lúc đó cả nhóm thống nhất: chỉ bấm Merge khi PR có dấu tích xanh của **CI/CD**. Nếu chuyển repo sang public hoặc nâng Pro: Settings → Branches → Add rule cho `main` → Require status checks: `Backend (Spring Boot, Testcontainers, AI contract)`, `AI stub (node --test)`, `Mobile (tsc, jest)`, `Review web (tsc, vitest, build)`.

**Phút chạy:** gói Free cho repo private có 2.000 phút/tháng. Một lần CI khoảng 10–15 phút (backend chiếm nhiều nhất), deploy thêm khoảng 5–8 phút. Push liên tục lên cùng nhánh sẽ tự huỷ run cũ (trừ `main`).

## 3. Mỗi ngày làm việc
- Làm trên nhánh `feat/...`, push lên: CI chạy, xem tab **Actions** hoặc dấu tích cạnh commit.
- Mở PR vào `main`: CI chạy lại trên PR. Xanh → merge (merge commit).
- Sau khi merge: job **Deploy to EC2** chạy. Thành công khi smoke qua và bước "Served bundle is this commit" khớp SHA vừa merge. Mở `https://18-136-182-249.sslip.io` để xem.
- Deploy tay vẫn dùng được (máy dev có SSH): `bash deploy/scripts/ship.sh ubuntu@18.136.182.249 -i ~/.ssh/secure-shark.pem`.

## 4. Khi bị đỏ

| Job / bước | Xem gì | Xử lý |
| --- | --- | --- |
| backend | Bước "Failed tests" in tên test và lỗi; log Gradle | Chạy lại ở máy: `cd apps/platform && ./gradlew test --tests '<Tên>'` (cần Docker Desktop) |
| backend "Contract test was not skipped" | Stub không chạy được | Kiểm `stubs/ai-stub/package-lock.json` và `proto/ai/v1/risk.proto` |
| mobile / review-web | Log tsc / jest / vitest | `npx tsc --noEmit`, `npx jest <file>` ở máy |
| deploy "Check deploy settings" | Biến thiếu | Thêm ở mục 2 |
| deploy "configure-aws-credentials" | "Not authorized to perform sts:AssumeRoleWithWebIdentity" | Trust policy sai `sub` (repo, nhánh, dạng sub mới) hoặc thiếu OIDC provider (mục 1.3–1.4) |
| deploy "Upload the bundle" | AccessDenied | Inline policy sai tên bucket |
| deploy "Apply the bundle…" | Log in ra stdout/stderr của lệnh trên server; `InvalidInstanceId` | Máy chưa Online trong Fleet Manager (mục 1.2), hoặc sai Instance ID. Lỗi compose: xem `docs/deploy.md` mục 6. Server vẫn giữ bản đang chạy nếu compose dừng trước khi thay |
| deploy "Smoke test" | Dòng FAIL | Như smoke ở `docs/deploy.md` mục 4; quay lại bản trước: `bash deploy/scripts/rollback.sh ubuntu@18.136.182.249 -i ~/.ssh/secure-shark.pem` (từ máy có quyền SSH), hoặc Revert commit trên GitHub để deploy lại bản cũ |

Chạy lại: tab Actions → run đỏ → **Re-run failed jobs**. Chạy tay toàn bộ: Actions → CI/CD → **Run workflow** (deploy chỉ chạy với push lên `main`).

## 5. Giới hạn đã biết
- URL tải bundle (hết hạn sau 10 phút) nằm trong lịch sử lệnh của Systems Manager; bundle không chứa bí mật (không có `.env`, không có khoá).
- Bundle build trên runner x86, nhưng chỉ chứa JAR, mã stub và file web tĩnh; image vẫn build trên máy arm64.
- Rollback tự động khi smoke lỗi chưa làm: chạy `rollback.sh` hoặc revert commit.
