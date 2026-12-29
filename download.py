import csv, json, os, re, shutil, subprocess, sys, tempfile, time, unicodedata

CHANNEL = "nocopyrightsounds"

def norm(s):
    s = unicodedata.normalize("NFKD", s.lower().replace("ø", "o"))
    return "".join(c for c in s if c.isalnum() and not unicodedata.combining(c))

def base(t):
    """Bỏ (…), […], feat. để so tên bài."""
    t = re.sub(r"\(.*?\)|\[.*?\]", "", t)
    return norm(re.split(r"\s(?:feat|ft)\.?\s", t, flags=re.I)[0])

def matches(artist, title, video_title):
    head = video_title.split("|")[0]
    parts = re.split(r"\s[-–—]\s", head, maxsplit=1)
    if len(parts) != 2 or base(parts[1]) != base(title):
        return False
    words = [norm(w) for w in artist.split() if len(norm(w)) > 1]
    if words and not any(w in norm(parts[0]) for w in words):
        return False
    want = "remix" in title.lower()
    if want != ("remix" in head.lower()):
        return False
    if want:
        inner = re.search(r"\((.*?)remix\)", title, re.I)
        return not inner or norm(inner.group(1)) in norm(head)
    return True

def find(artist, title):
    q = f"ytsearch15:{artist} {title} NCS"
    r = subprocess.run(["yt-dlp", "--flat-playlist", "-J", *COOKIES, q],
                       capture_output=True, text=True, check=True)
    for e in json.loads(r.stdout)["entries"]:
        ch = norm(e.get("channel") or e.get("uploader") or "")
        if ch == CHANNEL and matches(artist, title, e.get("title") or ""):
            return f"https://www.youtube.com/watch?v={e['id']}"
    raise RuntimeError("không thấy video khớp trên kênh NCS")

def download(url, artist, title, out):
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(["yt-dlp", *COOKIES, "--no-playlist", "-f", "bestaudio/best",
                        "--write-thumbnail", "--convert-thumbnails", "jpg",
                        "-o", f"{tmp}/src.%(ext)s", url], check=True)
        cover = f"{tmp}/src.jpg"
        src = next(f"{tmp}/{f}" for f in os.listdir(tmp)
                   if f.startswith("src.") and not f.endswith((".jpg", ".webp", ".part")))
        cmd = ["ffmpeg", "-v", "error", "-y", "-i", src]
        if os.path.exists(cover):
            cmd += ["-i", cover, "-map", "0:a:0", "-map", "1:v:0", "-c:v", "copy",
                    "-disposition:v", "attached_pic"]
        else:
            cmd += ["-map", "0:a:0"]
        cmd += ["-c:a", "libmp3lame", "-b:a", "128k", "-id3v2_version", "3",
                "-metadata", f"title={title}", "-metadata", f"artist={artist}",
                f"{tmp}/out.mp3"]
        subprocess.run(cmd, check=True)
        shutil.move(f"{tmp}/out.mp3", out)

COOKIES = ["--cookies", os.environ["COOKIES_FILE"]] if os.environ.get("COOKIES_FILE") else []

def main():
    songs = json.load(open(sys.argv[1] if len(sys.argv) > 1 else "songs.json", encoding="utf-8"))
    os.makedirs("music", exist_ok=True)
    failed = []
    for i, s in enumerate(songs, 1):
        artist, title = s["name"].split(" - ", 1)
        name = re.sub(r'[\\/:*?"<>|]', "", s["name"]).strip()
        for attempt in range(3):
            try:
                if not s.get("url"):
                    s["url"] = find(artist, title)
                download(s["url"], artist, title, f"music/{name}.mp3")
                print(f"[{i}/{len(songs)}] OK {name} <- {s['url']}", flush=True)
                break
            except Exception as e:
                print(f"[{i}/{len(songs)}] lần {attempt + 1} lỗi {name}: {e}", flush=True)
                time.sleep(5 * (attempt + 1))
        else:
            failed.append(f"{i}. {s['name']} | {s.get('url') or 'chưa có link'}")
        time.sleep(3)

    with open("music/_links.csv", "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["stt", "ten", "url"])
        w.writerows([i, s["name"], s.get("url", "")] for i, s in enumerate(songs, 1))
    with open("music/songs.json", "w", encoding="utf-8") as f:
        json.dump(songs, f, ensure_ascii=False, indent=1)
    if failed:
        with open("music/_loi.txt", "w", encoding="utf-8") as f:
            f.write("\n".join(failed) + "\n")
    print(f"Xong {len(songs) - len(failed)}/{len(songs)}")
    sys.exit(1 if len(failed) == len(songs) else 0)

if __name__ == "__main__":
    main()
