# Camera for Android

Camera takes photos and videos. It is made for everyday use with [Escale](https://github.com/CommanderSouza/escale), the launcher,
has its look, and is tuned for the Nothing Phone (2), though it runs on any phone with Android 14 or newer. In Portuguese it is
called *Câmera*.

<img src="docs/screenshot.png" alt="Camera: taking a photo, a photo with HDR, and one with settings by hand" width="720">

## Features

- **Photo, video and night**, with a swipe between them. All lenses are one zoom: 0.6×, 1× and 2× on the Nothing Phone (2).
- **HDR** merges three exposures, and **Night** up to fifteen, for less noise and more light. Both are worked out in the phone, with
  the methods of [Open Camera](https://opencamera.org.uk/).
- **Touch to focus**, drag up or down for a brighter or darker picture, hold to lock both.
- **By hand**: sensitivity, exposure time up to what the camera allows, focus and white balance.
- **Also** flash and a light for videos, the screen as a flash for selfies, a timer, RAW beside the JPEG, 4:3 or 16:9, videos up to
  4K and 60 pictures a second, steadying, a grid, a level, mirrored selfies, and the volume keys as shutter or zoom.
- **Opens from anywhere**: the icon's shortcuts, Escale's *Camera* widget, and the power button pressed twice, over the lock screen too.
- Photos and videos are ordinary files in `DCIM/Camera`. The last one opens in Gallery, Escale's companion, or in any other app.
- **Colours and corners** from Escale when it is there, else from the phone. English and Portuguese.

No network, no account and no trackers: the app does not even have the permission for the internet. Where a photo was taken is
saved only if you turn that on.

## What a phone has to offer

Each phone tells apps something else about its cameras, and buttons for what it lacks are not shown. *Settings, What the cameras
offer* lists all of it, to read or to send along with a report of something that doesn't work. It holds nothing about you.

What the Nothing Phone (2) does without telling, such as 60 pictures a second, is in `Phones.kt`.

## Build

```sh
mise exec -- gradle testDebugUnitTest assembleDebug
```

`gradle :app:recordRoborazziDebug` draws the screens into `app/src/test/screenshots`. `fish tools/release.fish` publishes the
version in `app/build.gradle.kts`, signed with the key in `~/.secrets/`.

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).

## Credits

Thanks to these open source projects:

- [Open Camera](https://opencamera.org.uk/) by Mark Harman (GPL-3.0-or-later): the model for this app, and the merging of HDR and
  night photos in `local/camera/merge`, taken from it and cut down to what is used here.
- [CameraX](https://developer.android.com/media/camera/camerax) (Apache-2.0): the way to the cameras.
- [Aperture](https://github.com/LineageOS/android_packages_apps_Aperture) and the
  [Nothing Phone (2) files](https://github.com/LineageOS/android_device_nothing_pong) of LineageOS (Apache-2.0): what that phone's
  cameras can do.
- [Jetpack Compose and Material 3](https://developer.android.com/jetpack/androidx) (Apache-2.0): the interface.
- [Material Symbols](https://github.com/google/material-design-icons) (Apache-2.0): the icons.
- [Kotlin coroutines](https://github.com/Kotlin/kotlinx.coroutines) (Apache-2.0): background work.
