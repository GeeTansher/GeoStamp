# GeoStamp

**Add the place, date and time to your photos with a clean, customisable stamp, then save a new copy.**
Your original photo is never touched.

![Android 7.0+](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
![License](https://img.shields.io/badge/License-MIT-blue)

GeoStamp is an original photo-stamping app. You bring the photo (gallery or camera), choose the location and
time, style the stamp, and export. No ready-made camera-app overlays, no copied designs.

## What you can do

| Area | Highlights |
|---|---|
| **Stamp** | 8 templates, 12 colour palettes, 6 bundled fonts (or import your own), text size, opacity, optional logo and badge |
| **Placement** | Drag, scale and rotate the stamp, or snap it to a position. Stamp size follows the photo, so it looks right at any resolution |
| **Details** | Place name, multi-line address or note, manual date and time with time zone |
| **Location** | GPS or typed coordinates, address auto-fill (the phone's own geocoder), optional map tile and QR code |
| **Saved places** | Save a location with or without a title, replace or add, star favourites |
| **Presets** | Save a stamp design and apply it to any photo, with search and favourites |
| **Projects** | Work is auto-saved, so you can close the app and continue later. Missing photos can be re-selected |
| **Bulk** (Premium) | Edit many photos, apply the current details to all, export each photo or a single PDF |
| **Reports** | Before/after PDF report and sharing from Android's share sheet |
| **Edit tools** | Crop, undo and redo, Help screen for first-time users |

## How it fits together

```mermaid
flowchart LR
    U([User]) --> UI[Jetpack Compose UI]
    UI --> VM[EditorViewModel]
    VM --> ST[Stamp engine<br/>Android Canvas]
    VM --> PH[Photo pipeline<br/>decode, crop, export]
    VM --> DB[(Room: saved places)]
    VM --> FS[(Files: presets, projects)]
    VM --> MP[Static map client]
    MP -->|HTTPS| CF[Cloudflare Worker]
    CF -->|API key stays here| GA[Geoapify]
```

The map provider key never ships inside the APK. The app calls a tiny Cloudflare Worker, and the Worker
holds the key, validates the request and rate-limits it.

## Project layout

```
GeoStamp/
├── app/                      Android app (Kotlin, Compose)
│   └── src/main/java/app/geostamp/
│       ├── ui/               screens and dialogs
│       ├── editor/           state, actions, undo/redo, batch drafts
│       ├── stamp/            stamp design, layout, drawing, preset codec
│       ├── photo/            decode, crop, metadata, JPEG export
│       ├── location/         GPS, saved places (Room), static map client
│       ├── project/          project persistence
│       ├── report/           PDF output
│       └── access/           free vs Premium feature checks
└── map-worker/               Cloudflare Worker (map proxy) and its tests
```

## Privacy and storage

- Photos stay on the device. Coordinates leave it only when you use them: a map goes through the map Worker, and
  "Get address" asks the phone's own geocoder (Google's service on most phones). No photo is ever uploaded.
- Projects store **references** to your photos, not copies, so they stay tiny (a small JSON file and a thumbnail).
  Camera shots are the one exception, since they have no gallery link.
- Saved places and presets are backed up by Android Auto Backup. Projects, caches and map tiles are not.
- Map tiles are cached for up to 30 days (64 files) and the OS may clear them earlier.

## Build and run

**You need:** JDK 21, Android SDK (API 37), and optionally Node.js for the map Worker.

```powershell
# Debug build (maps are disabled unless a Worker origin is provided)
.\gradlew.bat :app:assembleDebug

# With maps enabled
.\gradlew.bat :app:assembleDebug -PGEOSTAMP_MAP_ORIGIN=https://your-worker.workers.dev

# Unit tests and lint
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
```

On macOS or Linux use `./gradlew` instead. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

`GEOSTAMP_MAP_ORIGIN` can be a Gradle property or an environment variable. It must be an HTTPS origin with no
path, credentials or query. Leave it empty to build without maps.

## Map Worker (optional)

```bash
cd map-worker
npm install
npm run set-key     # stores GEOAPIFY_API_KEY as a Worker secret
npm run deploy
npm test
```

| Rule | Value |
|---|---|
| Endpoint | `POST /v1/map`, JSON body with only `lat` and `lon` |
| Validation | Strict JSON, coordinate ranges, 256-byte body limit |
| Rate limit | 10 requests per minute per IP |
| Responses | PNG image, no-store caching, status in `X-Map-Status` on errors |

## Status

| Done | Next |
|---|---|
| Editor, stamps, presets, saved places, bulk editing, PDFs, sharing, projects, Help | Subscription and billing |
| Free vs Premium checks in code (bulk, projects, locations, presets, new maps per day, styles, branding) | Paywall, store release |

Debug builds unlock all Premium features so everything can be tested. Free-plan limits are covered by unit tests.

## Credits and licences

- App code: [MIT](LICENSE), copyright 2026 Geetansh Verma.
- Fonts: Poppins, PT Serif, Space Mono, Anton, Patrick Hand and Arvo under the SIL Open Font License (licence texts are in
  `app/src/main/assets/fonts/licenses/`).
- Map imagery: © [Geoapify](https://www.geoapify.com/) and © [OpenStreetMap](https://www.openstreetmap.org/copyright)
  contributors. If you publish this app, check and follow their current attribution and usage terms.
