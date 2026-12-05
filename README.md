# BirdNET-Go for Android

A bird-sound identification **server that runs on the phone itself**. It listens through the phone's
microphone, identifies birds on-device with the BirdNET v2.4 model, keeps a log with audio clips and
spectrograms, and serves a BirdNET-Go style dashboard and API that any browser on your network can open.

[BirdNET-Go](https://github.com/tphakala/birdnet-go) is a Go program for Linux, Windows and macOS (it
needs a TensorFlow Lite C library and a sound card). This app is not a port of that binary: it is a native
Android implementation of the same pipeline, using the **same model files and labels**.

## How it works

```
microphone (48 kHz) -> 9 s ring buffer -> 3 s windows -> BirdNET v2.4 (LiteRT)
   -> confidence + location/week filter -> SQLite log + AAC clip + spectrogram
                                         -> web dashboard + /api/v2 on port 8080
```

* Runs as a foreground service (microphone type), so it keeps listening with the screen off.
* **Location filter**: BirdNET's range model drops species that don't occur at your coordinates in the
  current week. Set your location in Settings (type it, or use the phone's last known location).
* A detection is the 3-second window that crossed the confidence threshold. Each gets a 9-second clip
  (3 s before, the window, 3 s after). The same species is not logged again for 15 seconds by default.
* Clips are AAC (about 12 KB/s) with a PNG spectrogram next to them. Old clips are cleaned up by age and by
  a storage limit; the detection stays in the list.
* The app does not analyse audio while it plays a clip through the speaker.

## Using it

1. Install the APK from the latest release, open the app and tap **Start listening**
   (allow the microphone and notifications).
2. Settings: set your location, and allow background running so Android doesn't stop the app.
3. Open the address shown on the Live tab (for example `http://192.168.1.23:8080`) from any device on the
   same Wi-Fi. Optionally set a password in Settings. The login name can be anything.

Leave the phone plugged in: continuous analysis keeps the processor busy.

## API

Read-only, JSON shapes follow BirdNET-Go's `/api/v2`:

| Endpoint | |
| --- | --- |
| `GET /api/v2/detections` | paginated; `numResults`, `offset`, `date`, `start_date`, `end_date`, `species`, `search`, `queryType=hourly&hour=&duration=` |
| `GET /api/v2/detections/recent?limit=` | newest first |
| `GET /api/v2/detections/{id}` | |
| `GET /api/v2/analytics/species/daily?date=` | per species: count, hourly counts, first/last heard |
| `GET /api/v2/analytics/species/summary` | per species over a date range |
| `GET /api/v2/analytics/time/hourly?date=` and `/time/daily` | |
| `GET /api/v2/audio/{id}`, `/api/v2/spectrogram/{id}` | clip (supports `Range`) and spectrogram PNG |
| `GET /api/v2/media/species-image?name=` | Wikipedia thumbnail, cached |
| `GET /api/v2/health`, `/api/v2/ping`, `/api/app/status` | |

## Build and update

* Every push to `main` runs GitHub Actions: unit tests, release build, and a GitHub Release
  (`v1.0.<run number>`) with the APK attached.
* The app checks this repository's latest release when it is opened and offers the update itself
  (**the repository has to stay public** for that). Settings -> App updates has a manual check.
* The signing key is committed on purpose (`keystore/birdnetgo.jks`): this is a sideloaded app and Android
  only accepts an update signed with the same key as the installed version.
* The model files (about 66 MB) are not in the repository: `scripts/fetch-models.sh` downloads them from
  BirdNET-Go at a pinned commit and verifies their checksums. CI runs it; run it once before a local build.

```
bash scripts/fetch-models.sh
./gradlew assembleDebug
```

## Credits and license

BirdNET is developed by the K. Lisa Yang Center for Conservation Bioacoustics at the Cornell Lab of
Ornithology and Chemnitz University of Technology. The model files and label translations come from
[BirdNET-Go](https://github.com/tphakala/birdnet-go) by Tomi P. Hakala. Both are licensed
**CC BY-NC-SA 4.0**, so this app is for personal, non-commercial use. Bird pictures come from Wikipedia.
