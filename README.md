# Picasso

A free photo editor for Android. No ads, no subscription, no account, no watermark and no telemetry. The app does not request internet permission, so Android itself keeps it offline.

- Android 8.0 (API 26) or later, with OpenGL ES 3.0
- Kotlin, Jetpack Compose, Material 3
- Application ID `com.example.picassoeditor`

This is **Phase 1**, the MVP. [docs/PHASES.md](docs/PHASES.md) lists what each phase contains and what is missing.

## What it does

| Area | Included now |
| --- | --- |
| Projects | Open from the gallery or camera, or share a picture to the app; undo, redo, reset, hold to compare |
| Layers | Photos, text and adjustment layers; reorder, duplicate, hide, lock, delete, opacity, 8 blend modes |
| Erase and restore | Mask brush with size, hardness, opacity and flow; invert, hide all, show all |
| Blur | Gaussian and box, for a whole layer or painted on with a brush |
| Filters | 36 filters in 9 categories, with thumbnails, search, favorites and intensity |
| Adjustments | Exposure, contrast, saturation, highlights, shadows, temperature, tint, sharpness, fade, vignette, grain |
| Text | System fonts, bold, italic, colour, stroke, shadow, background, alignment, letter and line spacing |
| Crop | Free, 7 preset ratios or a custom ratio; rotate, flip, straighten; crop single photo layers |
| Export | PNG, JPEG or WebP; original size, 1080p, 4K or custom, up to 5000 x 5000 pixels; share |

## Build

You need JDK 21 (17 or later works) and the Android SDK. Android Studio provides both. Set `ANDROID_HOME`, or let Android Studio write `local.properties`. Gradle downloads the SDK platform it needs if you have accepted the SDK licences.

```bash
./gradlew assembleDebug                 # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug                  # onto a connected phone
./gradlew test lint                     # JVM tests and lint
./gradlew connectedDebugAndroidTest     # GPU and app tests, on a phone or emulator
```

### GitHub Actions

| Workflow | Runs on | Result |
| --- | --- | --- |
| `build.yml` | Pull requests, pushes to branches | Debug and release APKs, as the `picasso-apk` artifact. Fails if the APK requests internet access |
| `test.yml` | Pull requests, pushes to branches | JVM tests, lint, and emulator tests on API 26 and 34 |
| `release.yml` | Pushes to `main` | Build, test, then a GitHub release with that APK |
| `pr-checks.yml` | Pull requests | Conventional Commit title and a linked issue |

Android installs an update only if it has the same signing key as the installed version. To sign releases with your own key, add these repository secrets: `PICASSO_KEYSTORE_BASE64`, `PICASSO_KEYSTORE_PASSWORD`, `PICASSO_KEY_ALIAS` and `PICASSO_KEY_PASSWORD`. Without them, each release gets a temporary key, is marked as a pre-release, and cannot update an earlier version.

There is no store deployment workflow. Google Play rejects application IDs that start with `com.example`, so the ID must change before a store release.

## Architecture

```
app              Activity, theme, icon; connects the editor to export
feature-editor   Editor screen, tools, gestures, EditorViewModel, photo import
feature-export   Export sheet, sizes and formats, saving to the gallery
core-render      OpenGL ES 3.0 engine, shaders, text drawing
core-model       Document, layers, masks, brush, undo, crop maths, filter recipes (plain Kotlin, no Android)
```

**Document.** A `Document` is an immutable canvas size and list of layers. A layer has content (image, text or adjustment), a transform, opacity, a blend mode, a mask, effects, and visible and locked flags. An overlay is an image layer that is not the background. Crops, flips and rotations only move layers, so no pixels are lost.

**Masks.** A mask holds ARGB_8888 pixels and is the only mutable part of a document. The brush saves each 256 x 256 tile before it first changes it. Those tiles, compressed, are the undo step.

**Undo.** `History` holds commands and drops the oldest ones when they pass a memory limit (a tenth of the phone's memory, at most 512 MB) or 200 steps. The newest edit can always be undone.

**Rendering.** `RenderEngine` runs all OpenGL calls on one thread. `Compositor` draws one full-canvas pass per layer in a shader, which gives every blend mode access to the picture below. Preview and export use the same code: the preview at up to 1600 pixels, the export at full size in an off-screen framebuffer. Blur radius and grain are relative to the image size, so both look alike.

| Shader | Purpose |
| --- | --- |
| `effects.frag` | Blur mix, adjustments and filter in one pass |
| `blur.frag` | One direction of a separable Gaussian or box blur |
| `composite.frag` | Transform, crop, mask, opacity and blend mode for one layer |
| `copy.frag` | Halves an image before a large blur |
| `present.frag` | Pans, zooms and turns the finished picture on screen |

Text is drawn with the Android canvas and then treated as an image. There is no software renderer for phones without OpenGL ES 3.0; the manifest excludes them.

## Known limitations

- Projects are not saved. If Android closes the app in the background, unexported edits are lost.
- The preview is at most 1600 pixels on its longer side, so it looks soft when you zoom in a lot. The export is not affected.
- Pictures larger than 5000 pixels on a side are reduced on import. Added photos are reduced to the canvas size.
- Masks are stored at up to 2048 pixels and enlarged smoothly, so a very fine edge is slightly softer on a 5000-pixel export.
- Very large exports need a lot of graphics memory. A phone that cannot do it shows a message and suggests a smaller size.
- Layers scale evenly in both directions; stretching is not supported.
- Editing a text layer after erasing parts of it stretches the mask to the new text size.
- Exported pictures contain no EXIF data, which includes the location.

## Licences

All libraries are free and open source.

| Component | Licence |
| --- | --- |
| AndroidX (Core, Activity, Lifecycle, ExifInterface), Jetpack Compose, Material 3 | Apache-2.0 |
| Kotlin and kotlinx.coroutines | Apache-2.0 |
| Material Symbols icons (Google), in `feature-editor/src/main/res/drawable` | Apache-2.0 |
| JUnit 4 (tests only) | EPL-1.0 |

The filters, shaders and launcher icon were made for this project. The project itself has no licence file yet, so all rights stay with the owner until one is added. "Picasso" is also the name of a well-known artist whose estate protects it, and of an unrelated Android library; check the name before a public release.
