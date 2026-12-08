# DenClipVault (bản framework, cài thẳng trên điện thoại)

Kho clipboard nhẹ, chỉ dùng API của Android (không AndroidX, không Gradle), build bằng
`build-apk.sh` ngay trên máy.

- Package: `com.bkggds.denclipvault`
- Tên hiển thị: **DenClipVault**
- `minSdk=26` → cài được từ **Android 8.0** trở lên, `targetSdk=36`
- Dữ liệu: `denclipvault.db` (SQLite), tạo mới hoàn toàn nên lần cài đầu kho trống

## Build & cài

```bash
# trong thư mục này
bash ~/.buddy/work/.claude/skills/android-app/build-apk.sh "$PWD"
# rồi cài build/app.apk (Buddy: install_apk + wait_for_install, sau đó am force-stop)
```

Tăng `versionCode` trong `app.properties` trước mỗi lần cài đè.

## Lưu một mục vào thư mục tự đặt tên

1. Nhấn **+** (Quick save) hoặc Options → **Edit** trên một mục.
2. Nhập nội dung.
3. Chọn **Folder (optional)**:
   - chạm một chip thư mục có sẵn, hoặc
   - gõ tên thư mục mới vào ô *"Type a new folder name…"* — thư mục được tạo ngay khi lưu.
   - để trống ⇒ mục **không thuộc thư mục nào** (hiện "No folder"), không tự nhảy vào
     thư mục mặc định.
4. **Save** → hộp thoại đóng, quay về danh sách, mục mới ở đầu.

Thư mục sẵn có vẫn quản lý ở chip **+ Folder**: đổi tên, đặt mặc định, xóa; sau mỗi thao tác
hộp thoại tự quay về danh sách thư mục (thao tác lỗi thì mở lại đúng ô nhập để sửa).

## Giao diện

- Tiếng Anh mặc định, đổi sang tiếng Việt trong Settings → Language.
- Settings chia nhóm Capture / Permissions / Language / Data, công tắc tự vẽ (`Toggle.java`).
- Thẻ trong danh sách fade + trượt lên khi dựng lại (tối đa 12 thẻ đầu), ghim một mục thì
  danh sách cuộn mượt về đầu.
- Sọc màu + badge theo loại nội dung (text, link, email, phone, OTP, code), chế độ tối riêng.

## Ba lớp bắt clipboard (Android 10+ chặn đọc ngầm)

1. Đọc khi app ở foreground (`onResume`, listener clipboard).
2. Foreground service với thông báo gọn (`CaptureService`).
3. Accessibility service (`ClipboardA11yService`) — cần thiết trên MIUI/HyperOS.

Trên MIUI/HyperOS bật thêm Autostart và tắt tối ưu pin cho app.

## Cấu trúc

```
AndroidManifest.xml          package com.bkggds.denclipvault, FGS + a11y + BootReceiver
app.properties               versionCode / versionName / minSdk=26
java/com/bkggds/denclipvault/
  MainActivity.java          danh sách, tìm kiếm, lọc, editor, thư mục, settings
  ClipStore.java             SQLite, khử trùng lặp, định tuyến thư mục, ensureFolder()
  U.java                     clipboard, nhận loại nội dung, màu, dp
  Toggle.java                công tắc tự vẽ cho trang Settings
  LocaleHelper.java          locale en/vi độc lập với máy
  CaptureService.java        foreground service
  ClipboardA11yService.java  đọc clipboard khi chạy nền
  BootReceiver.java          bật lại dịch vụ sau khi khởi động
res/values/strings.xml       tiếng Anh (mặc định)
res/values-vi/strings.xml    tiếng Việt
```
