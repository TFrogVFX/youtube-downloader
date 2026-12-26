# YouTube Downloader for Android (test version)

The phone version of the app: share a video from the YouTube app, pick a range, get an MP4 or MP3. Everything happens on the phone, no PC needed.

- Share a link from the YouTube app or paste it
- Preview with a timeline: drag the two handles, step by 0.1 s, or type the time
- MP4 (H.264, up to 1080p) or MP3 (128–320 kbps, with title, artist and cover)
- Keeps running in the background, the progress is in a notification
- Files go to *Movies/YouTube Downloader* and *Music/YouTube Downloader*
- yt-dlp updates itself once a day (**Update** at the bottom does it right away)

Needs Android 10 or newer and a 64-bit phone (arm64).

## Good to know

- Clips are cut exactly, so they are encoded again. That takes a while for long clips. Clips that start at 0:00 and whole videos keep the YouTube file as it is.
- Short pieces of big videos (over 120 MB) are read directly from YouTube, so the whole video isn't downloaded.
- There is no YouTube login yet: age-restricted, private and members-only videos don't work.
- Phones with 16 KB memory pages aren't supported yet: FFmpeg in youtubedl-android 0.18.1 can't start there.

## Build

GitHub builds the APK on every push to the `android` branch (**Actions → Android app → YouTube-Downloader-Android**).
On your PC: open this folder in Android Studio, or

```
tools/get-ytdlp.sh
./gradlew assembleRelease
```

Raise `versionCode` and `versionName` in `app/build.gradle.kts` for every new version.

## Signing

Android only installs an update if it's signed with the same key. `test.keystore` is a public test key, so test builds have their own app id (`….test`).
Don't give test builds to others for good: make a private key first, keep it safe, and never commit it.

```
keytool -genkeypair -keystore release.keystore -alias tfrog -keyalg RSA -keysize 4096 -validity 10000
```

Then build with `ANDROID_KEYSTORE_FILE`, `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_ALIAS` set.

## License

This folder is GPL-3.0 (see `LICENSE`), because it uses [youtubedl-android](https://github.com/yausername/youtubedl-android) (GPL-3.0) with Python, yt-dlp, QuickJS and FFmpeg.
