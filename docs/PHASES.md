# Phased plan

Contract: [Picasso project brief](https://app.notion.com/p/44663b19bdaf81cab116c3085bebfc8f), revision 1. Progress and sign-off are in Linear.

## Phase 1: MVP (OFF-185)

**Contains** import, layers, all 8 blend modes, mask brush, Gaussian and box blur, blur brush, 36 filters, 11 adjustments, text, crop, straighten, layer crop, export, undo and redo, and GitHub Actions.

**Acceptance criteria**

- The app opens and imports an image.
- An image overlay can be added, then erased and restored with a brush.
- Gaussian blur has a slider and a live preview.
- At least 10 categorised filters have an intensity slider.
- Text has a font, colour, stroke, shadow and opacity.
- Crop supports ratios, rotation, flips and straightening.
- PNG and JPEG export at high resolution without a watermark.
- Undo and redo work for mask strokes, transforms, filters and text.
- There are no ads, and core editing needs no network.

**Not yet implemented:** everything in Phases 2 and 3, and saving projects.

## Phase 2: advanced tools (OFF-186)

**Contains** motion, radial, lens and tilt-shift blur; `.cube` LUT import; `.ttf` and `.otf` import; shape crop; four-point perspective correction.

**Acceptance criteria**

- Motion blur has angle and distance. Radial blur has centre and strength. Lens blur has focus and falloff. Tilt-shift has an adjustable band. Each has a live preview, Apply and Cancel.
- A valid `.cube` file becomes a filter with intensity; an invalid one shows a clear message.
- An imported font can be chosen and exported, and is still there after a restart.
- A canvas or layer can be cropped to a circle, a rounded rectangle or a custom mask, with transparency kept in PNG.
- Dragging four corners straightens a photographed page.

**Not yet implemented after this phase:** Phase 3, and saving projects unless it is added to this phase.

## Phase 3: precision and performance (OFF-187)

**Contains** curves, HSL, curved text, tiled export, a sharp preview when zoomed in, and wider device tests.

**Acceptance criteria**

- Curves work for RGB and for each channel. HSL works per colour range.
- Text can follow an adjustable arc and stays editable.
- Frame time and peak memory are measured on at least one low-end and one recent phone, and recorded.
- A 5000 x 5000 export with five layers succeeds on a phone with 4 GB of memory.
- UI tests cover each acceptance criterion of Phase 1.

**Not planned:** automatic background removal, cloud features, iOS.
