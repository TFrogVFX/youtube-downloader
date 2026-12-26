#!/bin/sh
# Loads the newest yt-dlp into the app (checked against its checksum list), so it works right after installing.
# Without this step the app starts with the old yt-dlp of the library and updates itself.
set -eu
cd "$(dirname "$0")/../app/src/main/res"
mkdir -p raw
site=https://github.com/yt-dlp/yt-dlp/releases/latest/download
curl -fsSL --retry 3 -o raw/ytdlp "$site/yt-dlp"
want=$(curl -fsSL --retry 3 "$site/SHA2-256SUMS" | awk '$2 == "yt-dlp" { print $1 }')
echo "$want  raw/ytdlp" | sha256sum -c -
