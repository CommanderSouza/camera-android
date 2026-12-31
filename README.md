# Camera for Android

Camera takes photos and videos. It is made for everyday use with [Escale](https://github.com/CommanderSouza/escale), the launcher,
has its look, and is tuned for the Nothing Phone (2), though it runs on any phone with Android 14 or newer. In Portuguese it is
called *Câmera*.

<img src="docs/screenshot.png" alt="Camera: taking a photo, a photo with HDR, and one with settings by hand" width="720">

## Features

- **Photo, video and night**, with a swipe between them. All lenses are one zoom: 0.6×, 1× and 2× on the Nothing Phone (2).
- **HDR** merges three exposures, and **Night** up to fifteen, for less noise and more light. Both are worked out in the phone, with
  the methods of [Open Camera](https://opencamera.org.uk/).
- **Scan** finds a page in the picture, straightens it and makes the paper white, with the methods of [FairScan](https://fairscan.org).
  Pages can be turned, sorted, shown in colour, gray or black and white, and their corners moved. They are saved as one PDF or as JPEGs.
- **Translate** reads what the camera sees and writes the translation over it, live. You choose the language to read and the one to
  write: 52 can be read and 59 written, in any pair. Held still, the picture can be saved and its texts copied.
- **Touch to focus**, drag up or down for a brighter or darker picture, hold to lock both.
- **By hand**: sensitivity, exposure time up to what the camera allows, focus and white balance.
- **Also** flash and a light for videos, the screen as a flash for selfies, a timer, RAW beside the JPEG, 4:3 or 16:9, videos up to
  4K and 60 pictures a second, steadying, a grid, a level, mirrored selfies, and the volume keys as shutter or zoom.
- **Opens from anywhere**: the icon's shortcuts, Escale's *Camera* widget, and the power button pressed twice, over the lock screen too.
- Photos and videos are ordinary files in `DCIM/Camera`. The last one opens in Gallery, Escale's companion, or in any other app.
- **Colours and corners** from Escale when it is there, else from the phone. English and Portuguese.

No account and no trackers. Pictures and texts never leave the phone. The internet is used for one thing only: to download the
language packs of Translate, and only those that you ask for. Where a photo was taken is saved only if you turn that on.

## Languages

English is part of the app. Every other language is one download of 25 to 90 MB, in *Settings, Languages* or where a language is
chosen, and can be removed there. After that it works without the internet. Between two languages other than English the text goes by way
of English. The files come from two places, are checked against the hashes in `app/src/main/assets/languages.txt`, and nothing about you is sent:

- the translation models from `storage.googleapis.com`, where Mozilla keeps those of Firefox
- what reads other than Latin letters from `raw.githubusercontent.com`, out of [rust-paddle-ocr](https://github.com/zibo-chen/rust-paddle-ocr)

Bangla, Gujarati, Hebrew, Kannada, Malayalam and Vietnamese can only be translated into, as there is no free model here that reads
them well, and Azerbaijani, as there is none that translates from it. `tools/languages.py` writes the list anew.

## What a phone has to offer

Each phone tells apps something else about its cameras, and buttons for what it lacks are not shown. *Settings, What the cameras
offer* lists all of it, to read or to send along with a report of something that doesn't work. It holds nothing about you.

What the Nothing Phone (2) does without telling, such as 60 pictures a second, is in `Phones.kt`.

## Build

```sh
mise exec -- gradle testDebugUnitTest assembleDebug
```

Translate's library, in `translate/`, is made of Rust and C++. That takes the Rust in `mise.toml` with the target
`aarch64-linux-android`, `cargo install cargo-ndk`, CMake, Ninja, and Android's NDK 28.0.13004108. `-Pabi=x86_64` builds for an emulator. The build downloads the
models that are part of the app, about 8 MB, and checks them.

`gradle :app:recordRoborazziDebug` draws the screens into `app/src/test/screenshots`. `fish tools/release.fish` publishes the
version in `app/build.gradle.kts`, signed with the key in `~/.secrets/`.

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).

## Credits

Thanks to these open source projects:

- [Open Camera](https://opencamera.org.uk/) by Mark Harman (GPL-3.0-or-later): the model for this app, and the merging of HDR and
  night photos in `local/camera/merge`, taken from it and cut down to what is used here.
- [FairScan](https://github.com/pynicolas/FairScan) by its authors (GPL-3.0-or-later): all that finds, straightens and cleans pages, in
  `org/fairscan/imageprocessing`, and its [model](https://github.com/pynicolas/fairscan-segmentation-model) (GPL-3.0) that sees them.
- [OpenCV](https://opencv.org) and [LiteRT](https://github.com/google-ai-edge/LiteRT) (Apache-2.0): what that runs on.
- [Offline Translator](https://github.com/DavidVentura/offline-translator) by David Ventura (GPL-3.0-or-later): the model for Translate and its live view, and
  its engine, [translator-rs](https://github.com/DavidVentura/translator-rs) (MIT), which reads, translates and draws.
- [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) (Apache-2.0): the models that read, for [MNN](https://github.com/alibaba/MNN) (Apache-2.0) by
  [rust-paddle-ocr](https://github.com/zibo-chen/rust-paddle-ocr) (Apache-2.0).
- [Firefox Translations](https://github.com/mozilla/translations) by Mozilla and the [Bergamot project](https://browser.mt) (MPL-2.0): the models that translate, run by
  [slimt](https://github.com/jerinphilip/slimt).
- [CameraX](https://developer.android.com/media/camera/camerax) (Apache-2.0): the way to the cameras.
- [Aperture](https://github.com/LineageOS/android_packages_apps_Aperture) and the
  [Nothing Phone (2) files](https://github.com/LineageOS/android_device_nothing_pong) of LineageOS (Apache-2.0): what that phone's
  cameras can do.
- [Jetpack Compose and Material 3](https://developer.android.com/jetpack/androidx) (Apache-2.0): the interface.
- [Material Symbols](https://github.com/google/material-design-icons) (Apache-2.0): the icons.
- [Kotlin coroutines](https://github.com/Kotlin/kotlinx.coroutines) (Apache-2.0): background work.
