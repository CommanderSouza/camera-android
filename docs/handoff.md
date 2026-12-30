# Handoff: Camera 0.1.0

For Claude Code, from a cloud session that had no phone. Branch `duet/camera`; there is no `main` yet. Escale's half is on
`duet/camera` in `escale` (`docs/handoff-camera.md` there). Delete this file once it is dealt with.

Asked for: an app like Open Camera (Mark Harman) with Escale's look, tied to Escale, a bit simpler, and made the most of on the
Nothing Phone (2). The names are proposals: *Camera* (*Câmera*), `local.camera.android`.

## Before it can be used

1. Review, make `main` from the branch.
2. **Try the release build on the phone** (below), above all HDR and Night: only test builds ran there.
3. Make the release key (`~/.secrets/camera-android.jks` with the alias `camera`, and `.pass`). Its certificate goes into
   `CompanionApp.Camera` in Escale.
4. The Disroot and Codeberg repositories, if `tools/release.fish` is to publish there. It is Recorder's, with the name changed.
5. Release Camera first, then Escale, whose release only knows it by that certificate. `local.camera.android` can't change after the first release.

| Repository | Branch | Merge |
|---|---|---|
| `camera-android` | `duet/camera` | becomes `main`, which GitHub should then show first |
| `gallery-android` | `duet/gallery-camera` | after `duet/gallery-look`, which it contains; needs nothing of the others |
| `escale` | `duet/camera` | after `duet/companions` and `duet/router`; `docs/handoff-camera.md` there says what conflicts |

After merging, delete the three handoff files; the branches only when Ricardo says so.

## The base

**His own app on CameraX 1.7.0, with Open Camera's merging.** Open Camera is about 70,800 lines of Java on Android's old views; following
Escale's colours, corners and components would have meant writing its whole interface anew, and most of its options were to go. LineageOS's
camera, Aperture, runs on CameraX on this very phone, so that way is known to work there. What CameraX doesn't have is merging several
pictures into one, and that is where Open Camera is best: its HDR and noise reduction (GPL-3.0-or-later, commit `f8e19e4` of December 16,
2026) are in `local/camera/merge`, as Java, cut down from about 5,000 lines to what is used: one tone mapping, one way to align, no
debugging, no panorama. The credit is in the README and at the top of each file.

## How it is made

| File | What it does |
|---|---|
| `core/` | No Android: `Lens` (cameras as one zoom), `Exposure` (HDR and night plans, steps for the sliders), `Yuv`, `Level`, `Names` |
| `merge/` | From Open Camera: aligning, HDR, averaging, brightening |
| `Engine` | The camera by way of CameraX: which one, with which use cases, photos, videos, what is set by hand |
| `Series` | Several pictures in a row with exposures of our own, for HDR and Night |
| `Merge`, `Darkroom` | Makes one photo of a series; keeps on when the camera is closed |
| `Cameras`, `Phones` | What a camera can do; and what a phone does without saying so |
| `Shots` | The files in `DCIM/Camera`, and the EXIF of merged photos |
| `CameraScreen`, `ByHand`, `SettingsScreen` | The interface. `Look` holds Escale's components, as in Recorder |
| `Report` | Settings > *What the cameras offer* |
| `MainActivity`, `LockedActivity` | The same camera, once over the lock screen without settings and older photos |
| `ShareWithEscale` | `recent`: the newest photos with small pictures, for the widget |

Review most carefully: `Engine.bind` and `open`, `Series`, `Merge.night` and `hdr`, `Cameras.can`, `Phones`.

## The Nothing Phone (2): what it says

From the report of the app itself on his phone (LineageOS, Android 16, 2026-12-30), and from LineageOS's device files where that is said:

- Cameras 0 (main), 1 (front) and 2 (ultrawide) are used, with the buttons 0.6, 1 and 2, and pass over at 1x. 3 and 4 are two of these put together
  by the maker, without zoom, and are left alone.
- All three: level 3, manual control, RAW, `sync.maxLatency` 0. ISO 50 to 3200 at the back, and 50 to 800 at the front, where the longest time is 0.28 s.
- YUV as large as the photos: 4096x3072 (0), 4080x3072 (2), 3280x2464 (1), at 30 a second. So HDR and Night have 12 MP at the back and 8 at the front.
- **50 MP are there** (8192x6144 at the back, 6560x4928 at the front, as JPEG, YUV and RAW), but only in the special mode
  `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION`, which CameraX 1.7 can't ask for. So "All pixels" doesn't show. It would need Camera2 without CameraX.
- **It tells of 30 pictures a second at most** in ordinary videos, and of 120 to 480 in the slow motion mode. 60 is offered all the same, by `Phones.kt`:
  LineageOS's own camera does it on this phone, 4K at the back and 1080p at the front. Whether a file really has 60 is test 5.
- No extensions, so no HDR or night from the maker. Among the maker's own request keys are `com.nothing.camera.rawhdr.enable` and
  `EnableInsensorZoom`; what they do is not written anywhere, and they are not used.
- Not known: whether 2x reads the middle of the sensor.

## Choices

- **Night and HDR use the stream, not the shutter.** `ImageAnalysis` runs beside the preview at full size, and each picture is given back at once
  until a series is taken. It is quicker than several shots, and nothing has been sharpened or smoothed yet. It costs some battery in those modes.
- **Time before sensitivity**: up to 1/10 s a picture with a stabilised lens, 1/15 s else; 4 to 15 pictures by how dark it is, fewer on a
  phone with little memory. HDR is two stops to each side.
- **Merged at full size**, which takes about 150 MB of heap for a moment (`largeHeap`). Without the memory it is done at half the size.
- **Each lens is a camera of its own here**, so passing 1× changes cameras, with a short stop of the preview. Not while a video is made.
- **When settings don't go together** (say 4K, 60 and steadying), the camera is tried with less, in the order steadying, 60, all pixels, RAW, and
  the preview says what was dropped.
- **Exposures longer than 1/8 s by hand** are shown with more sensitivity instead, so that the preview still moves; the photo gets the real one.
- **`EscaleTheme.kt` differs from the family's copies in one place**, `escale()`: a debug app follows the Escale that is the home screen, be it a
  debug one or not. As the file was, a test build beside the everyday Escale took the phone's own colours and corners. Release builds ask
  as before. Either take it into the reference copy in Escale and the other apps, or drop it here before the release.
- **Round at every roundness**: only Material's switches and progress rings, as in Escale itself. The ends of the sliders, the shutter, the
  lens buttons and the pressed shapes of the symbols follow it.
- **The shutter is a circle at every roundness.** Ricardo's own exception, since a square doesn't look like one; `docs/look.md` in Escale has it.
- **A plain photo rather than none.** When the merging fails, one picture of the series is saved; when the camera gives no series, an ordinary photo is
  taken, and so are the next ones until the mode or HDR is changed. A note says so.
- **The report ends with a journal** (`Journal`): the last twelve HDR and night photos, what was asked of the camera, what came, how long it took, the memory,
  and the error with its place in the code. It stays in the app until it is shared.
- **It stays upright** and turns the symbols, like most cameras.
- **Other apps can't get a photo from it**: since Android 11, "take a photo" from another app goes to the phone's own camera only.
- **Gallery is tied to it directly**, so it works without Escale too. The last photo opens there (`local.gallery.action.OPEN`, `path`), on top of
  the camera, so that going back comes back; without Gallery, in any app that shows pictures. Gallery's half is on `duet/gallery-camera` in
  `gallery-android` (`docs/handoff-camera.md` there): its camera button opens this app.

**Left out of Open Camera**, to ask back for: panorama, focus and exposure bracketing as separate files, bursts, slow motion and time lapse, a ghost
image, histogram, zebra and focus peaking, stamps on photos, a folder of one's own, remote and voice control, the makers' extensions,
Ultra HDR and 10-bit video (CameraX has both), QR codes (Escale has its own scanner), and the many sizes and rates (three qualities remain).

## Tested here

**On Ricardo's phone**, with test builds on 2026-12-30, by his own word: photos with all three lenses, videos, HDR, Night, the newest photo or video
beside the shutter, the round shutter, and Escale's widget with a test Escale. The branch is one line of the journal ahead of the last test build
(`Gather.told`).

**On an emulator** without hardware acceleration: the release build took a plain photo, one with HDR and one with Night from its simulated camera,
all upright and with their details; the Night photo was finished after the app had been left. How long it takes there says nothing about a phone.
A debug build is too slow there for CameraX's five seconds, and its preview stays black.

Run on 2026-12-30, with JDK and Gradle as `mise.toml` has them:

| Command | Result |
|---|---|
| `gradle :app:testDebugUnitTest --tests 'local.camera.core.*'` | 24 pass: lenses and zoom, HDR and night plans, picking a series out of the stream, level, names |
| `gradle :app:testDebugUnitTest --tests 'local.camera.merge.*'` | 5 pass, though only in a JVM with a stand-in for `Bitmap`; never with Robolectric |
| `gradle :app:connectedDebugAndroidTest` | `ShotsTest`, on that emulator and one test at a time: all pass. The newest photo or video comes first, and HDR and Night are merged and saved with their details. The fifth merges three of 12 MP and passes too, though it doesn't tell whether at full size or at half |
| `gradle :app:assembleDebug`, `:app:assembleRelease` | both build; the release has 4 MB and is unsigned |
| `gradle :app:recordRoborazziDebug` | **never ran**: Maven Central limits Robolectric's Android from here. Run it first, look at each picture, commit them |

- **The screens** were looked at on that emulator instead, with a painted view in place of the camera: every screen of `ScreensTest` but the two in
  Portuguese, light and dark, roundness 0 and 24.
- **Escale's look** came there from a stand-in for the everyday Escale (`local.escale.android`, with only the theme provider), to a debug build.
- **The merging** was tried with made-up pictures: noise goes down, a shifted series is aligned, and a bracket gets back both ends.

## Phone tests

On his Nothing Phone (2), the most important first. After each photo, look at it in Gallery at full size. He has
seen 1, 2, 3 and the widget of 13 work, a photo with each lens and a video, all with test builds. He didn't go into the details named here.

1. **HDR**, indoors with a bright window. A photo comes out at all; the window has something in it and the room is lighter, with no doubled edges.
   Then something that moves. Note how many seconds "Finishing the photo" stays (a test build is slower than a release). If only a plain photo comes
   out, the end of *Settings > What the cameras offer* has the reason.
2. **Night**, in a dark room and outside. Compare with Aperture. Is it sharp by hand? Leave the app at once after a night photo: it is still saved.
3. The picture beside the shutter: a photo after a video, and a video after a photo, each shows there at once.
4. A photo with each lens, and a selfie. Upright, turned to both sides, and upside down: each stands right in Gallery. Zoom slowly from 0.6 to 3 and
   back; the change of lens at 1× is short and doesn't jump back and forth.
5. Videos at 4K and 1080p, with and without 60 and steadying, back and front. The sound fits, the colours are right, and at 60 the file really has 60
   (`ffprobe`). Read the note on top of the preview if one appears: it says what the phone doesn't do together.
6. Pause and go on. Press the home button while it records: what there was is saved.
7. Touch to focus near and far, drag to brighten, hold to lock, and unlock with the note on top.
8. By hand: a time of 1/1000 s and of 2 s (put the phone down), a high and a low ISO, focus from near to far, each white balance. The photo is as the
   preview showed.
9. Flash off, automatic and on. A selfie with the flash on lights up the screen.
10. RAW as well: a DNG lies beside the JPEG, and opens in an editor.
11. The power button pressed twice, unlocked and locked. Locked: no settings, no older photos, and the last photo asks for the PIN first.
12. The volume keys as shutter and as zoom; a timer of 3 seconds; the level against a door frame.
13. Escale's *Camera* widget: the four buttons, and a new photo shows by itself. Change Escale's corners to 0 and to 24: all but the shutter follows.
14. Turn the camera off in the quick settings, and use it in another app at the same time: the app says so, and goes on when it is free again.
15. Gallery: the picture beside the shutter opens the photo there, back returns to the camera, and a photo deleted there is gone from that
    corner. Gallery's camera button opens this app.
16. A long evening: is the battery or the warmth worse than with Aperture? HDR and Night keep a large stream open.
