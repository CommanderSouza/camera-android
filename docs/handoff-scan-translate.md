# Handoff: Scan and Translate

For Claude Code, from a cloud session that had no phone. Branch `duet/scan-translate`, made from `duet/camera` (`6802de5`), so merge that one
first; `docs/handoff.md` is about it and is unchanged here. Nothing in Escale or Gallery changed. Delete this file once it is dealt with.

Asked for, in Ricardo's words: FairScan "builtin inside the camera, maybe another section like photo, night and video", saving "in either jpeg or
pdf"; then "something with intelligence (local) that translate text from certain languafe in another", like Japanese, Korean or Chinese into
English, but "it shouldnt be limited to these"; and "Make it possible to download language packages inside the app".

## Before it can be used

1. Set up what the library needs (README, *Build*). `gradle` calls `cargo ndk` itself. The first build takes some minutes.
2. `gradle :app:testDebugUnitTest`, then a **release build on the phone**: R8 never ran with OpenCV, LiteRT and the library on a real phone. `proguard-rules.pro`
   has the rules.
3. The phone tests below. How fast Translate is there decides whether it stays as it is.
4. Decide on the two open questions at the end.

## How it is made

| File | What it does |
|---|---|
| `org/fairscan/imageprocessing/` | FairScan's own image work (commit `c7f80aa`), unchanged: corners out of a mask, perspective, colours, paper white. Take newer versions file by file |
| `scan/Finder` | Runs FairScan's page model on LiteRT |
| `core/Steady` | The outline in the preview only shows once a page stays where it is |
| `scan/Scans` | The pages that are not saved yet, kept in `files/scan`: the photo, what to do with it (`pages.txt`), and what came of it |
| `core/Pdf` | Writes a PDF with one picture to a page. FairScan uses pdfbox-android for that, which is far larger |
| `scan/ScanScreen` | Looking through pages, corners, saving |
| `android/Teller` | The notes at the bottom: one at a time, each goes by itself, or with the section or screen it is about |
| `translate/` (Rust) | A thin layer over David Ventura's `translator-rs`, which his Offline Translator is made of: reads, translates, follows the picture, draws |
| `translate/Native`, `Live` | That library from Kotlin; `Live` is open only while the section is |
| `translate/TranslateView` | The preview with the translations, in a texture of its own; turned as the phone is held, with `core/Turned` |
| `core/Languages`, `assets/languages.txt` | What can be read and translated, and each file with its size and hash. Written by `tools/languages.py` |
| `core/Download`, `translate/Packs` | The packs. **The only use of the network** |
| `Engine` | `bind` has a case for each; `takePage`, `look` and `follow` are new |

Review most carefully: `Engine.follow`, `TranslateView` (surfaces and threads), `translate/src/android.rs` (every `unsafe` is there), `Download`, `Scans.add`.

## Choices

- **The app now has the permission for the internet.** It had none before. It is used only by `core/Download`, only after a touch on a download, for
  `storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data` (Mozilla's models for Firefox) and
  `raw.githubusercontent.com/zibo-chen/rust-paddle-ocr` (PaddleOCR's models for MNN, at one commit). They see the phone's address and which file it wants, as any
  server does. Each file must have the SHA-256 of the list, or it is thrown away.
- **One pack for each language**: what reads it, and its models into and out of English. So any two packs go together, by way of English. Japanese and Chinese
  share a reader, which is downloaded once. A download goes on where it broke off.
- **English is always there**: the reader for Latin letters is in the APK, and so is what finds text in a picture (3 MB in all).
- **Not over the lock screen**, as scanned pages would show there.
- **Scan has no flash**, which would shine back from the paper. It has the light, as Translate does.
- **A page is found again in the photo itself** and not taken from the preview. If none is found, the whole photo is kept, and a note leads to the corners.
- **4 megapixels a page**, 8 in black and white, as FairScan does: about 0.3 MB a page as a JPEG.
- **In Translate the focus follows the text**, once it is held, and doesn't search, as a search blurs the text and loses it. After Offline Translator. A touch gives
  the focus back to the camera.
- **The texts are read at up to 1000 dots on the long side** of the preview, as Offline Translator does. Small print needs the phone nearer, or 2×.

## What can't be done

- **Read** Bangla, Gujarati, Hebrew, Kannada, Malayalam (no free model for their script was within reach) and Vietnamese (the readers lack most of its letters): only
  translate into. Azerbaijani too, for want of a model that translates from it.
- **Handwriting, vertical Japanese or Chinese** and very ornate letters: not tried.
- **Tell the language by itself**: it has to be chosen.
- **Text in a PDF** that can be searched, which FairScan has with Tesseract: left out, since nobody asked. `translate/` could do it.
- Mozilla also has models that are still being trained ("nightly"); they are left out.

## Found on the phone

Ricardo tried a test app of `c81c250` on his Nothing Phone (2) on 2026-12-30. Scan and Translate open there, with Korean into English chosen.
What Translate reads, and how fast, he hasn't said yet.

- **"Page removed" with its *Undo* never went away**, not even in another section. Material keeps a note with a button until it is touched. Now each note goes
  after ten seconds, or as soon as another section or screen is open; the same for the notes about the corners and about a saved scan. The files of
  the removed page go with the note, where before they stayed until the app started anew. `TellerTest` has all of it, and it was seen in the app
  on an emulator: the note goes by itself, *Undo* brings the page back, and going back to the camera takes note and files away.

## Tested here

Run on 2026-12-30 and 31, with JDK and Gradle as `mise.toml` has them:

| Command | Result |
|---|---|
| `gradle :app:testDebugUnitTest --tests 'local.camera.core.*' --tests '*TellerTest'` | all pass: the 24 from before and 18 new ones, for the notes and what they leave, the list of languages, downloads that break off or bring the wrong file, pages, the PDF, and how the picture is turned |
| `gradle :app:recordRoborazziDebug` | runs now, 70 pictures, in light and dark, square and round. All new screens were looked at |
| `gradle :app:connectedDebugAndroidTest`, `ScanTest` | passes on an emulator, one test at a time: a page is found, straightened and made white; each look is saved as PDF and as JPEG and read back; several pages; no page at all |
| the same with three photos of real pages out of FairScan's repository | all three found; a printed page and a form came out white, a magazine page in colour |
| `gradle :app:assembleDebug`, `:app:assembleRelease` | both build |

**On that emulator, with the release build**: Translate opens, shows its preview upright and with the right corners, its list of languages, and opens a pair. The Japanese
pack was really downloaded there. It is some two hundred times slower than a computer, so it never finished reading a text there, and `TranslateTest` was never seen to pass.

**On a computer instead**, with the code that the app uses:

- `cargo run --release --example read`: photo-like pictures, askew and unevenly lit, are read and translated well in Japanese, Chinese (both), Korean, Arabic, Persian, Russian, Ukrainian,
  Greek, German, French, Portuguese and Telugu, and Bulgarian with a slip. Tamil, Thai and Hindi are good on flat pictures and lose letters on askew ones. The other
  languages use the same readers and were not tried. The build for Android gives the same out of the emulator, in 0.5 to 1.6 s a picture on this computer.
- `cargo run --release --example live`: the live view, with OpenGL in software, and a picture that shakes and comes nearer. The translation stands on it after about half a second to a second,
  and stays in its place. Tried with Japanese, Korean, Chinese, Arabic, Russian, Thai, German and Telugu into English, and Japanese into Portuguese.
- That showed a fault of `translator-gpu` that now and then kept a translation from ever showing; `draw` in `translate/src/lib.rs` goes round it (`followed`). Its author may want to know.
- Lines that stand close together are taken as one text, so two notices may run into one sentence.

**Found on the way and also in `duet/camera`**: opened right after the phone started, before its files are there, the camera closed. Fixed here, in `Shots.last`.

## Phone tests

On his Nothing Phone (2), the most important first.

1. **Translate, a pack**: Translate > *Choose a language* > Japanese. The size is shown, the progress runs, and it is chosen by itself at the end. Turn the
   network off halfway and on again: a touch goes on from there. Leave the app for some minutes: it goes on, or picks up when you are back.
2. **Translate, live**: point at Japanese on another screen or on a package. How long until the English stands there, and does it stay in its place when the phone moves? The end
   of *Settings > What the cameras offer* has the milliseconds of the last look. Then Korean, Chinese, and one that isn't Asian.
3. The focus: come slowly nearer and go back. The text stays sharp. Touch elsewhere: it focuses there.
4. Hold the phone sideways, both ways: the translation stands upright, and a touch focuses where the finger is.
5. The shutter holds the picture; the left button has the texts to copy, the right one saves the picture to `DCIM/Camera`. Again, and it goes on.
6. Japanese into Portuguese, by way of English. The arrows swap the two.
7. Airplane mode: everything that was downloaded works.
8. Ten minutes of Translate: warmth and battery. Go to Photo and back several times: no black preview.
9. **Scan**: a page on a table. The outline sits on it, the photo is straight and the paper white. Then one in the evening, one on a white table, and a receipt.
10. Three pages: move, turn, take one away and undo, take one away and wait (the note goes after ten seconds) or go to another section (it goes at once), change the corners of one, each of the four looks. Close the app in between: they are still there.
11. Save as PDF, and open it; as JPEG; and *Save and share* with several pages. PDFs are in `Documents/Scans`, JPEGs in `Pictures/Scans`.
12. Photo, HDR, Night and video once each, as `Engine` changed around them; and the light in both new sections.
13. *Settings > Languages*: remove Japanese while Chinese is there. Chinese still works.
14. Escale's roundness at 0 and at 24, in both sections.

## Open questions

- **Where the readers come from.** The PaddleOCR files are taken from one commit of somebody else's repository. Should that go, reading anything but Latin letters
  can't be downloaded any more. They are 52 MB in all and Apache-2.0, so they could be attached to a release of this repository; then change `READERS` in `tools/languages.py` and run it.
- **The licence of slimt**, the engine that runs Mozilla's models: its file is the GPL, version 2, and nowhere does it say "only" or "or later". By that
  text any version may then be chosen, so it fits the GPL-3.0-or-later here, as it does in Offline Translator. Its author could say it more plainly.
