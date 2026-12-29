# CLF Tunnel

App Android chạy `cloudflared` chính thức của Cloudflare, biến điện thoại thành server có thể truy cập
từ Internet qua Cloudflare Tunnel. Không cần root.

- Mỗi lần mở app: kiểm tra và tải bản `cloudflared` mới nhất từ GitHub (giãn cách 15 phút giữa hai lần kiểm tra).
- Chạy ngầm bằng foreground service, tự chạy lại khi mất kết nối, app bị kill hoặc máy khởi động lại.
- Token được mã hóa bằng Android Keystore.

## Cách dùng

1. Vào Cloudflare Zero Trust → Networks → Tunnels, tạo tunnel kiểu *Cloudflared*.
2. Ở bước cài connector, copy token (hoặc cả câu lệnh) và dán vào app. **Tunnel ID (UUID) không đủ để kết nối**
   vì không chứa khóa bí mật.
3. Bấm **Bật tunnel**, sau đó bấm **Cho phép chạy ngầm**.
4. Trong tab *Public Hostname* của tunnel, trỏ tên miền tới service trên máy, ví dụ `http://localhost:8080`.

Service có thể chạy trong bất kỳ app nào trên máy. Ví dụ với Termux: `python -m http.server 8080`.

> Public hostname là công khai. Với SSH, trang quản trị hay dữ liệu riêng, hãy đặt Cloudflare Access phía trước.

Trên Xiaomi, Oppo, Vivo, Huawei, Samsung cần bật thêm "Tự khởi chạy" / "Không hạn chế pin" cho app trong
cài đặt của hãng, nếu không hệ thống vẫn có thể tắt app.

## Build

Cần JDK 17 và Android SDK 35.

```sh
./gradlew :app:assembleDebug              # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest          # unit test
./gradlew :app:connectedDebugAndroidTest  # end-to-end, cần máy/emulator có Internet, mở một quick tunnel tạm
```

## Các quyết định kỹ thuật

- **`targetSdk = 28`, không được nâng.** Từ targetSdk 29, Android cấm chạy file nằm trong thư mục dữ liệu của app,
  tức là không thể chạy bản tải về. Hệ quả: không đăng được lên Google Play, chỉ cài bằng APK; Play Protect có thể
  cảnh báo app dành cho phiên bản Android cũ.
- **Vá DNS.** Bản Linux của `cloudflared` đọc `/etc/resolv.conf`, file này không có trên Android. Sau khi kiểm tra
  SHA-256, app thay chuỗi đó trong binary bằng một đường dẫn cùng độ dài, trỏ tới file chứa DNS của mạng hiện tại.
- **Bản mới phải chạy thử được** (`cloudflared version`) thì mới thay bản cũ. Tunnel đang chạy không bị ngắt; app
  hiện nút khởi động lại để áp dụng.
