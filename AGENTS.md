# Picasso: instructions for agents

- **Project and repository:** Picasso, `jbkassen-spec/picasso`
- **Contract:** https://app.notion.com/p/44663b19bdaf81cab116c3085bebfc8f (revision 1). Scope changes need Jay's approval.
- **Linear project:** https://linear.app/off-the-ground-running/project/P-OFF-23
- **Shared rules:** Agent Bible v3, https://app.notion.com/p/43863b19bdaf81a88c8ee413be84a535
- **Plan and acceptance criteria:** [docs/PHASES.md](docs/PHASES.md)
- **Architecture and limitations:** [README.md](README.md)

## Commands

```bash
./gradlew test lint                     # before every review
./gradlew assembleDebug assembleRelease
./gradlew connectedDebugAndroidTest     # needs a phone or emulator; required after renderer or shader changes
```

## Rules for this code

- Never add the `INTERNET` permission, ads, analytics, or a library that brings them. CI fails on the permission.
- Only add libraries under Apache-2.0, MIT or BSD licences. List them in the README.
- `core-model` stays free of Android classes, so its tests run on the JVM.
- OpenGL calls belong on the `RenderEngine` thread. Mask pixels are written only on `EditorViewModel.maskThread`.
- Every edit must be undoable. A document edit goes through `edit {}` or a tool session; a mask edit pushes a `MaskCommand`.
- Preview and export share `Compositor`. Make effect sizes relative to the image, never fixed in pixels.
- Texture row 0 is the top of the picture everywhere. Only `present.frag` drawing to the window is flipped.
- `BlendMode` order must match the `switch` in `composite.frag`.
- User-facing text uses short, plain sentences.

## Workflow

Claim the Linear issue, work on a branch, open a pull request, record evidence in Linear, and move the issue to In Review. A different agent signs off. Get Jay's approval for the exact commit first, and commit only under his verified identity. Do not add AI credits to commits or pull requests.

Releases run from `main`. Do not change signing secrets, or publish by hand, without Jay's approval.
