[![Nviime Walls](nviime-walls-github-banner-preview.jpg)](https://github.com/Nviime/nviime-walls/releases/latest)

[**Download the latest APK**](https://github.com/Nviime/nviime-walls/releases/latest) | [Share on Telegram](https://t.me/share/url?url=https%3A%2F%2Fgithub.com%2FNviime%2Fnviime-walls%2Freleases%2Flatest)

# Nviime Walls

![Nviime Walls emblem](logo-emblem.png)

An Android wallpaper app for HD and 4K wallpapers that can be uploaded and
shared online. Current version: **v1.53** (versionCode 80).

Package: `com.nviime.walls` · minSdk 26 · targetSdk 34 · Kotlin, no AndroidX,
no Gradle (manual kotlinc pipeline, see below).

## Features

- Online gallery feed, fetched on launch/refresh and merged with local items
- Liquid-glass interface: backdrop-blur dock, glass chips and cards,
  full-bleed detail view with glass action card
- Sections: **Live, Blossom, Anime, Cars, Birds, Cartoons, Cute, Nature,
  Space, Architecture, City, Abstract, Other**
- All / Trending / Popular sorting, search by title, per-section grids
- Favorites (persisted), heart on cards and in detail
- Apply wallpaper: Set Home / Set Lock / Set Both
- Export original file to `Pictures/Nviime Walls`, share, import from link
- Upload images and videos from the document picker — original bytes are
  copied untouched (no recompression); title + category picker on upload
- HD badge at max dimension ≥ 1920, 4K badge at ≥ 3840
- Bundled seed wallpapers in `app/src/main/assets/`

## Live wallpapers

The **Live** section holds looping video wallpapers (MP4/WebM):

- LIVE badge and poster-frame thumbnail on cards
- Detail view plays the video muted and looping, center-cropped
- Apply opens the system live-wallpaper preview/apply flow
  (`LiveWallpaperService` plays the selected video on the wallpaper surface,
  muted, looping, pausing when not visible)
- Live uploads are playable/applyable offline and share online like images

Live wallpapers use more battery than static ones while visible.

## Backend (Cloudflare)

The online gallery runs on Cloudflare: a **Worker** for the API, **KV** for
image/video files, and **D1** for metadata. Code and setup notes are in
[`backend/`](backend/README.md).

API:

- `GET /api/wallpapers` — newest approved first (max 100), JSON with
  `id, title, category, width, height, size, created, url, type`
  (`type` is `"image"` or `"video"`)
- `POST /api/upload` — multipart `file`, `title`, `category`, optional
  `width`/`height`; optional header `X-Upload-Token`
- `GET /img/<id>` — approved image/video bytes
- `POST /api/app-ping` — anonymous install/active ping (random UUID + app version only)
- `GET /api/app-stats` — owner-only install/active/version totals
- `POST /api/moderate` — JSON `{id, action: "approve"|"reject"}`,
  requires the owner token

Moderation: uploads carrying the owner token are approved instantly;
uploads without it stay `pending`, hidden from the feed, until approved.
Accepted uploads: JPEG/PNG/WebP and MP4/WebM up to 25 MB.

### Owner token placeholder

`Backend.kt` ships in this repo with `OWNER_TOKEN = "YOUR_OWNER_TOKEN"`.
Set your real token locally before building if you want your uploads to
approve instantly — and never commit it. With the placeholder (or no token),
uploads simply stay pending moderation, which is the safe default.
Note that a token embedded in an APK can be extracted from it, so real user
accounts, rate limiting, and a report/remove flow are required before any
public or Play Store release.

## Building

No Gradle. The build is a manual pipeline:
**kotlinc → aapt2 → d8 → zipalign → apksigner**, driven by
[`build.sh`](build.sh).

You need: JDK 17+, Kotlin compiler, Android build-tools 34, `android.jar`
(API 34), and your own release keystore. Point the script at them:

```bash
export JAVA_HOME=/path/to/jdk
export ANDROID_BT=/path/to/android-sdk/build-tools/34.0.0
export ANDROID_JAR=/path/to/android-sdk/platforms/android-34/android.jar
export KOTLINC=/path/to/kotlinc/bin/kotlinc
export KOTLIN_STDLIB=/path/to/kotlinc/lib/kotlin-stdlib.jar
export KEYSTORE=/path/to/your-release.keystore
export KS_PASS='your keystore password'
./build.sh
```

This produces `NviimeWalls-v1.76.apk`, verified with `apksigner verify`.
Keep the same signing key for every release so new builds install over the
previous one and preserve uploads and favorites. The keystore and its
password are gitignored and must never be committed.

## Layout

```
app/src/main/java/com/nviime/walls/   Kotlin source (MainActivity, Backend,
                                      Icons, LiveWallpaperService, ShareProvider)
app/src/main/res/                     launcher icons, strings, live-wallpaper XML
app/src/main/assets/                  bundled seed wallpapers
app/src/main/AndroidManifest.xml
backend/                              Cloudflare Worker + deploy script + notes
build.sh                              manual build pipeline
logo-emblem.png                       app emblem master (1024×1024)
```
