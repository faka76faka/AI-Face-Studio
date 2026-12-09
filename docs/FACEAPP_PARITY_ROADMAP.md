# FaceApp-style parity roadmap

This roadmap is based on the user-provided FaceApp demonstration video and the current AI Face Studio source.

## Confirmed from the supplied video

Visible editor categories:
- Presets / Impression
- Hair Styles
- Sizes
- Makeup
- Skin
- Smiles
- Hair Colors
- Age
- Gender
- Glasses

Visible editing actions:
- Paint and Erase for local correction
- Undo and Redo
- Cancel and Apply
- Save
- Before/after comparison
- Processing state while a photo effect is rendered

Visible examples include Impression presets Original, Hollywood 2, Kiss, Movie; Hair Styles examples Volume, Long, Straight, Wavy, Wavy 2, Bob Cut; Sizes examples Small Nose, Big Lips, Cheekbones; Skin examples Matte, Glowing, No Eyebags, Unwrinkled; and Glasses examples Thick, Sunglasses, Thin, Thick Oval.

## Existing implementation found in the repository

- Jetpack Compose editor with a large photo preview and horizontal tool/category rows.
- ML Kit face detection and per-face settings/selection.
- Hair segmentation and local hair color/finish tools.
- Local portrait segmentation for background protection/blur.
- Retouch brush, liquify brush, undo/redo history, and save to gallery.
- Press-and-hold original comparison is already present in the top app bar.
- Current brush/liquify processing is committed on drag end; it does not yet provide a continuously warped image during the drag. This is a key interaction gap.

## Implementation priorities

### P0 — Editor interaction and stability
1. Preserve the existing photo picker, face detection, segmentation, brush tools, undo/redo, save, and press-and-hold original comparison.
2. Add a proper edit session model so Cancel discards pending changes and Apply commits them.
3. Keep a low-resolution interactive preview separate from the full-resolution export bitmap.
4. Ensure all expensive image processing runs off the UI thread.

### P1 — Live geometry
1. Cache face landmarks and masks once per source photo.
2. Render a live warp preview while the pointer moves, without rerunning face detection or segmentation per pointer event.
3. Use GPU-backed rendering (OpenGL ES or an equivalent supported Android rendering path) for the interactive preview.
4. Bake the final full-resolution warp asynchronously on release.
5. Preserve the background using the existing portrait/person mask where available.
6. Keep each face's edit region isolated when a face is selected.

### P2 — Video-matched category structure
Organize the editor around the demonstrated categories: Impression, Hair Styles, Sizes, Makeup, Skin, Smiles, Hair Colors, Age, Gender, Glasses. Keep the large photo preview and horizontally scrolling effect tiles.

### P3 — Real effect implementations
Implement each category as a real image operation with preview, selection state, cancel/apply, and undo/redo. Do not expose decorative tiles that do not perform an edit. Where a feature needs a model or asset that is not bundled, mark it unavailable rather than silently faking it.

## Acceptance checks
- Selecting a category does not reset the source photo or unrelated edits.
- Before/after is shown by holding the comparison control and reverts on release.
- A geometry stroke visibly responds during the drag, not only after release.
- Full-resolution export does not block the UI.
- Undo/redo and Cancel restore the correct edit-session state.
- Face selection scopes supported face effects to the selected face; "All faces" remains available.
- The UI remains usable on an 8 GB Android tablet and handles large photos without avoidable full-frame temporary arrays.
