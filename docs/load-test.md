# Load test (Part 22, docs/spec.md AC-22)

Mục tiêu AC-22: 1.000 người dùng gửi tín hiệu hành vi mỗi 2 giây ở màn chuyển tiền, 200 lệnh đang giữ, trên một EC2 t4g.small với AI stub; p95 phía server của `POST /v1/transfers` < 150 ms (làn xanh, làn xám có điểm sẵn), < 300 ms (làn đỏ), < 1 s khi gọi `Assess`; p95 lô tín hiệu < 30 ms; 5xx < 1 %; không container nào bị OOM-kill.

**Kết luận: t4g.small không đạt AC-22.** Hệ thống chạy ổn (không lỗi, không OOM) tới khoảng **200 người dùng đồng thời**, nhưng p95 đã vượt mục tiêu từ mức đó; ở 400 người dùng api chạm trần RAM và độ trễ tăng gấp 5–10 lần; ở ~250 người dùng trong lần chạy đầu (đăng nhập dồn, Caddy 64 MB) hệ thống quá tải và Caddy bị OOM-kill.

## Cách đo

- Server: EC2 t4g.small (2 vCPU arm64, 2 GB RAM + 2 GB swap), revision `b35e6a8`, AI stub, giới hạn RAM như `deploy/compose.prod.yaml`.
- Máy tạo tải: một laptop ở Việt Nam qua Internet tới Singapore (RTT trung vị ~35–43 ms), k6 v2.4.0 (`deploy/loadtest/ac22.js`).
- 1.000 tài khoản thử `lt0001..lt1000@loadtest.invalid` tạo thẳng trong DB (`seed.sql`), xoá hết sau mỗi lần chạy (`cleanup.sql`: 0 tài khoản và 0 giao dịch còn lại sau cả 4 lần).
- Trong lúc chạy (`compose.loadtest.yaml`, gỡ ra ngay sau đó): giới hạn đăng nhập theo IP nâng lên 5.000/phút (mọi tài khoản đăng nhập từ một IP), access log Tomcat ghi thời gian xử lý phía server (`%{ms}T`) và làn của lệnh chuyển (header `X-Load-Lane`), Caddy 128 MB.
- Mỗi bậc: tăng tải 2 phút, giữ 3 phút; lệnh chuyển chỉ chạy trong 3 phút giữ tải. Số liệu phía server lấy từ access log, **bỏ 30 giây đầu** của giai đoạn giữ tải (lệnh đầu tiên sau khi api khởi động lại còn "lạnh", ~1,5 s). Làn đỏ chỉ ~1 lệnh/giây ở 1.000 người, nên ở các bậc nhỏ chỉ có 15–60 mẫu mỗi làn: p95 của lệnh chuyển có độ tin cậy thấp hơn p95 của lô tín hiệu (hàng chục nghìn mẫu).

## Kết quả (p95 phía server, ms; số mẫu trong ngoặc)

| Bậc | Lô tín hiệu | Làn xanh | Làn đỏ (giữ) | Gọi Assess | 5xx | RAM api | Ghi chú |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Mục tiêu | < 30 | < 150 | < 300 | < 1.000 | < 1 % | 448 MB | |
| 100 người | 97 (9.130) | 1.510* (19) | 1.835* (20) | 1.605* (18) | 0 | ~380 MB | *chưa bỏ 30 s đầu, làn đỏ tạo dồn: chỉ để tham khảo |
| 200 người | **142** (15.344) | **522** (31) | **446** (31) | **1.225** (15) | 0 | 410 MB, CPU tới 166 % | ổn định, không lỗi, nhưng mọi p95 vượt mục tiêu |
| 400 người | **754** (26.549) | **1.282** (60) | **1.415** (61) | **1.441** (31) | 0 (k6 thấy 0,6 % timeout tín hiệu) | **448/448 MB**, swap +210 MB | điểm gãy: RAM api chạm trần, độ trễ tăng mạnh |
| ~250 (lần đầu, 1.000 người tăng dần) | — | — | — | — | — | 448/448 MB, CPU 180 % | đăng nhập dồn + Caddy 64 MB bị OOM-kill; timeout 60 s; đã khôi phục |

Trung vị phía server ở 200 người vẫn thấp (lô tín hiệu 14 ms, làn xanh 235 ms): độ trễ đuôi (p95) là do CPU 2 nhân bị chiếm theo đợt (đăng nhập BCrypt, bắt tay TLS, GC khi heap gần đầy).

## Nguyên nhân và đề xuất

1. **RAM của api** (`mem_limit` 448 MB, `-Xmx256m`): chạm trần ở ~250–400 người, phải dùng swap. Máy 2 GB không còn chỗ để nâng thêm.
2. **CPU 2 nhân t4g (burstable)**: BCrypt đăng nhập và TLS chiếm phần lớn; t4g.small chỉ có 20 % mỗi nhân làm nền khi hết credit.
3. **Caddy**: 64 MB không đủ khi giữ vài trăm kết nối TLS → đã nâng lên **128 MB** trong `deploy/compose.prod.yaml` (đo được 83 MB ở 400 người).
4. Đề xuất cho 1.000 người: **t4g.medium (4 GB)** để api có 768 MB–1 GB và chạy 2 bản api sau Caddy (kiến trúc đã stateless, docs/architecture.md mục mở rộng); hoặc giữ t4g.small cho demo và ghi nhận sức chứa ~200 người đồng thời.

## Chạy lại

Cần SSH tới server (IP của bạn nằm trong security group) và k6 (bản chính thức, kiểm SHA-256 với file checksums của release):

```bash
bash deploy/loadtest/run-loadtest.sh ubuntu@18.136.182.249 -i ~/.ssh/secure-shark.pem --k6 /path/to/k6 \
     --users 200 --ramp 2m --steady 3m --out loadtest-results/users-200
```

Script luôn khôi phục (kể cả khi dừng giữa chừng): tạo lại api và caddy không có cấu hình tạm (báo WARNING nếu vẫn còn), xoá dữ liệu thử, đếm restart/OOM, chạy smoke. Kết quả nằm trong thư mục `--out`: `k6-summary.json`, `server-latency.json`, `server-after.txt` (docker stats mỗi 15 s), `cleanup.txt`, `smoke-after.txt`. Không chạy khi đang demo: server chịu tải ~8 phút mỗi bậc.
