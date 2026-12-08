# Đưa DenClipVault lên GitHub và tạo Release

Repo đã được `git init` và commit sẵn (`DenClipVault 1.0.0`). `build/` và `*.apk` đã nằm trong
`.gitignore`, nên APK chỉ đính kèm vào Release chứ không vào mã nguồn.

## 1. Tạo repo và push

```bash
cd DenClipVault
gh repo create denclipvault --public --source=. --remote=origin --push
```

Nếu muốn dùng repo đã tạo tay:

```bash
git remote add origin https://github.com/<tài-khoản>/denclipvault.git
git branch -M main
git push -u origin main
```

Kiểm tra trước khi push: `git status` phải không còn file trong `build/`.

## 2. Build APK phát hành

```bash
bash ~/.buddy/work/.claude/skills/android-app/build-apk.sh "$PWD"
cp build/app.apk build/DenClipVault-1.0.0.apk
```

APK được ký bằng keystore của Buddy (`~/.buddy/keys`) nên cài trực tiếp được, nhưng nếu phát
hành lâu dài nên tạo keystore riêng và ký lại — nếu đổi khoá, người dùng phải gỡ app cũ trước
khi cài bản mới.

## 3. Tạo Release

```bash
gh release create v1.0.0 \
  build/DenClipVault-1.0.0.apk \
  --title "DenClipVault 1.0.0" \
  --notes-file CHANGELOG.md
```

Thêm ghi chú cài đặt vào phần mô tả Release (Android 8.0+, bật trợ năng cho Android 10+,
Autostart trên MIUI/HyperOS), hoặc sửa trực tiếp trên trang Release sau khi tạo.

## 4. Mỗi lần ra bản mới

1. Sửa code, tăng `versionCode` và `versionName` trong `app.properties`.
2. Thêm mục vào `CHANGELOG.md`.
3. `git commit -am "..." && git push`
4. Build, đổi tên APK theo version, `gh release create v<version> ...`.

## Ghi chú

- Chưa có file LICENSE. Nếu muốn người khác dùng lại, thêm MIT/Apache-2.0 trước khi push.
- Ảnh/icon: `res/drawable/ic_launcher_foreground.xml` (vector, có thể sửa bằng tay) +
  `res/drawable/ic_launcher_background.xml` (gradient indigo) + `res/mipmap-anydpi-v26/`.
- Muốn đổi tên app hiển thị: `res/values/strings.xml` → `app_name`.
