# NCS MP3 128k (tải từ YouTube)

Actions → "Tai nhac NCS" → Run workflow → tải artifact `ncs-mp3-128k` (zip).

- File nhạc: `Tác giả - Tên nhạc.mp3`, 128 kbps.
- `_links.csv`: link YouTube của từng bài (theo thứ tự trong danh sách).
- `_loi.txt`: bài lỗi. Dán link YouTube đúng vào `url` trong `songs.json` rồi chạy lại.
- `url` để trống = tự tìm trên kênh NoCopyrightSounds.

## Lỗi "Sign in to confirm you're not a bot"
YouTube hay chặn IP của GitHub. Xuất cookies (định dạng Netscape) và lưu vào
Settings → Secrets and variables → Actions → `YT_COOKIES`.
Nên dùng tài khoản phụ vì tài khoản có thể bị khoá.

Khi dùng nhạc trong video, ghi công theo hướng dẫn của NCS.
