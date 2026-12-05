# BirdNET-Go for Android

A bird-sound identification **server that runs on the phone itself**. It listens to the sound of your
outdoor cameras (RTSP streams), identifies birds on-device with the BirdNET v2.4 model, keeps a log with audio
clips and spectrograms, and serves a BirdNET-Go style dashboard and API that any browser on your network can open.
The phone's own microphone can be used as well.

[BirdNET-Go](https://github.com/tphakala/birdnet-go) is a Go program for Linux, Windows and macOS (it
needs a TensorFlow Lite C library and a sound card). This app is not a port of that binary: it is a native
Android implementation of the same pipeline, using the **same model files and labels**.

## How it works

```
camera RTSP audio -> decode -> 48 kHz mono -> 9 s ring buffer -> 3 s windows -> BirdNET v2.4 (LiteRT)
   -> confidence + location/week filter -> SQLite log + AAC clip + spectrogram
                                         -> web dashboard + /api/v2 on port 8080
```

* **Sources**: *Back deck* and *Front porch* are built in; enter each camera's RTSP address (and login) in
  Settings. More cameras can be added, and the phone microphone can be switched on. Every detection records which
  source heard it, and the dashboard can filter by source.
* Only the sound track is requested: the video is never downloaded. Streams run over TCP (interleaved), AAC,
  G.711 and Opus audio are decoded by the phone, and a dropped stream is reopened automatically (5 s, backing off to 1 min).
* Each source keeps its own 9 s buffer and its own 15-second "same species" memory, so a bird heard by both
  cameras at once is logged once per camera. Inference is shared: one 3-second window takes a fraction of a second.
* Runs as a foreground service (media playback type, plus microphone only while the phone microphone is on), so
  it keeps listening with the screen off.
* **Location filter**: BirdNET's range model drops species that don't occur at your coordinates in the
  current week. Set your location in Settings (type it, or use the phone's last known location).
* A detection is the 3-second window that crossed the confidence threshold. Each gets a 9-second clip
  (3 s before, the window, 3 s after). The same species is not logged again for 15 seconds by default.
* Clips are AAC (about 12 KB/s) with a PNG spectrogram next to them. Old clips are cleaned up by age and by
  a storage limit; the detection stays in the list.
* The app does not analyse audio while it plays a clip through the speaker.

## Using it

1. Install the APK from the latest release and open it.
2. Settings -> Cameras and microphone. If you run Frigate, type its address under **Find cameras in Frigate** and
   tap **Find cameras**. The phone asks Frigate (port 5000) or go2rtc (port 1984) for its camera names, and you
   tap which one is the Back deck and which is the Front porch; the address is filled in for you. Otherwise,
   enter the RTSP address of each camera yourself, and a username and password if the camera wants one. Examples:
   * straight from a Tapo camera (create a "camera account" in the Tapo app first):
     `rtsp://192.168.1.20:554/stream1` (`stream2` is the lighter sub-stream; either carries the sound)
   * through Frigate's go2rtc restream, which avoids a second connection to the camera:
     `rtsp://<frigate address>:8554/<camera name>`
3. Settings: set your location, and allow background running so Android doesn't stop the app.
4. Back on the Live tab tap **Start listening**. Each source shows live / connecting / the reason it is not live.
5. Open the address shown on the Live tab (for example `http://192.168.1.23:8080`) from any device on the
   same Wi-Fi. Optionally set a password in Settings. The login name can be anything.

Leave the phone plugged in: continuous analysis keeps the processor busy.

**About camera audio.** Camera microphones are small and often filter or compress the sound hard. Cameras that send
8 kHz audio (G.711) only carry the lower part of a bird's voice, so expect fewer and less certain detections than
from a good microphone; AAC at 16 kHz or more works much better. Make sure the camera's microphone is switched on in its
own app, and raise the per-source gain if a stream is quiet. The app converts everything to 48 kHz with a proper
low-pass filter, but it cannot add sound the camera never captured.

## API

Read-only, JSON shapes follow BirdNET-Go's `/api/v2`:

| Endpoint | |
| --- | --- |
| `GET /api/v2/detections` | paginated; `numResults`, `offset`, `date`, `start_date`, `end_date`, `species`, `search`, `source` (a source id such as `back-deck`), `queryType=hourly&hour=&duration=` |
| `GET /api/v2/detections/recent?limit=` | newest first |
| `GET /api/v2/detections/{id}` | |
| `GET /api/v2/analytics/species/daily?date=` | per species: count, hourly counts, first/last heard |
| `GET /api/v2/analytics/species/summary` | per species over a date range |
| `GET /api/v2/analytics/time/hourly?date=` and `/time/daily` | |
| `GET /api/v2/audio/{id}`, `/api/v2/spectrogram/{id}` | clip (supports `Range`) and spectrogram PNG |
| `GET /api/v2/media/species-image?name=` | Wikipedia thumbnail, cached |
| `GET /api/v2/health`, `/api/v2/ping` | |
| `GET /api/app/status` | totals plus a `sources` list: id, type, displayName, state (`live`, `connecting`, `error`, `no_audio`), levelDb, message, detail |

Each detection carries `source: {id, type, displayName}`.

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
