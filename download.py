import json, os, re, shutil, subprocess, sys, tempfile, time, urllib.request

songs = json.load(open(sys.argv[1] if len(sys.argv) > 1 else "songs.json", encoding="utf-8"))
os.makedirs("music", exist_ok=True)
failed = []

for i, s in enumerate(songs, 1):
    name = re.sub(r'[\\/:*?"<>|]', "", s["name"]).strip()
    artist, title = s["name"].split(" - ", 1)
    out = f"music/{name}.mp3"
    for attempt in range(3):
        try:
            with tempfile.TemporaryDirectory() as tmp:
                src, dst = f"{tmp}/in", f"{tmp}/out.mp3"
                req = urllib.request.Request(s["url"], headers={"User-Agent": "Mozilla/5.0"})
                with urllib.request.urlopen(req, timeout=120) as r, open(src, "wb") as f:
                    f.write(r.read())
                # Không đặt -ar: giữ nguyên tần số lấy mẫu
                subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", src,
                    "-map", "0:a:0", "-map", "0:v?", "-c:v", "copy",
                    "-c:a", "libmp3lame", "-b:a", "128k",
                    "-map_metadata", "0", "-id3v2_version", "3",
                    "-metadata", f"title={title}", "-metadata", f"artist={artist}",
                    dst], check=True)
                shutil.move(dst, out)
            print(f"[{i}/{len(songs)}] OK {name}", flush=True)
            break
        except Exception as e:
            print(f"[{i}/{len(songs)}] lần {attempt + 1} lỗi {name}: {e}", flush=True)
            time.sleep(5 * (attempt + 1))
    else:
        failed.append(f'{s["name"]} | {s["url"]}')
    time.sleep(1)

if failed:
    open("music/_loi.txt", "w", encoding="utf-8").write("\n".join(failed) + "\n")
print(f"Xong {len(songs) - len(failed)}/{len(songs)}")
sys.exit(1 if len(failed) == len(songs) else 0)
