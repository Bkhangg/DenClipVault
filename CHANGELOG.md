# Changelog

## 1.0.0 — 2026-12-08

Bản phát hành đầu tiên của **DenClipVault** (`com.bkggds.denclipvault`).

### Tính năng

- Kho clipboard tự động: lớp foreground, foreground service và accessibility service
  (Android 10+ chặn đọc clipboard ngầm, cần đủ ba lớp để ổn định trên MIUI/HyperOS).
- Thẻ nội dung có badge + sọc màu theo loại: văn bản, liên kết, email, điện thoại, OTP, mã code.
- Tìm kiếm tức thời, lọc theo thư mục và theo loại, sắp xếp mới nhất / cũ nhất / A→Z.
- Ghim lên đầu: mục ghim luôn đứng trên, danh sách tự cuộn mượt về đầu khi ghim.
- Thư mục tự đặt tên: chọn thư mục có sẵn hoặc gõ tên mới ngay khi lưu; để trống thì mục
  không thuộc thư mục nào. Quản lý thư mục: đổi tên, đặt mặc định, xóa; xong thao tác tự
  quay về danh sách thư mục.
- Sửa, chuyển thư mục, sao chép, xóa kèm Hoàn tác (20 giây).
- Giao diện tiếng Anh mặc định, chuyển tiếng Việt trong Settings; sáng/tối; layout gọn cho
  cửa sổ nổi, ẩn bớt thanh lọc khi mở bàn phím.
- Icon thích ứng (adaptive icon) theo bảng màu indigo của app, hỗ trợ themed icon Android 13+.

### Kỹ thuật

- Java thuần trên framework Android, không AndroidX/Gradle; build bằng `aapt2 + javac + d8`.
- `minSdk 26` (Android 8.0) · `targetSdk 36`.
- SQLite (`denclipvault.db`), giới hạn 1.000 mục, khử trùng lặp nội dung.
