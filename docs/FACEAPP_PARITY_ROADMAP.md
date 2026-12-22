# FaceApp-style parity roadmap

This roadmap is based on the user-provided FaceApp demonstration video and the current AI Face Studio source.

## Hairstyle generation feasibility review (December 2026)

The hairstyle-transfer feature remains a required product goal, but no model is approved for bundling into the Android APK yet.

### Candidates reviewed

- **AIRI-Institute/HairFastGAN**: the source repository is MIT-licensed and provides high-quality reference-image hairstyle transfer. Its documented inference stack requires Linux, an NVIDIA GPU with CUDA/cuDNN, and Python 3.10. The published Hugging Face checkpoint collection is approximately 7.73 GB. This is not a viable direct one-APK/on-device deployment for the target 8 GB Android tablet. Keep it as a possible separately hosted/local-PC inference backend only; do not silently add a cloud dependency.
- **DreamLite**: the project reports a 0.39B-parameter image editing model and an iPhone 17 Pro on-device demo. However, the published model weights are CC BY-NC 4.0, the official on-device deployment reference is iOS-focused, and the published mobile pipeline includes a 4-bit vision-language model. It is not approved for redistribution inside this Android APK or assumed compatible with the target tablet. A separate Android/weight-license validation would be required before any experiment.

### Acceptance gates before implementation

1. Confirm code and checkpoint licenses independently; a permissive source-code license does not automatically clear every bundled model or dependency.
2. Confirm a reproducible Android/ARM64 inference path with no mandatory network, account, SMS, or paid API.
3. Measure peak RAM, model storage, cold-start time, and inference latency on an 8 GB Android device.
4. Test identity preservation, hairline blending, ears/neck protection, occlusion, and multiple face angles against a fixed photo set.
5. Keep the existing hair segmentation, recoloring, volume, smoothing, and flyaway tools available if generation is unavailable. Never label those adjustments as hairstyle generation.

## Confirmed from the supplied video

Visible categories in the reference video (product scope may differ):
- Presets / Impression
- Hair Styles
- Sizes
- Makeup
- Skin
- Smiles
- Hair Colors
- Age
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
- Brush/liquify now has a reduced-resolution live preview (longest side capped at 840 px) during pointer movement; live paths are downsampled to at most 48 points, while the final full-resolution operation uses the full stroke asynchronously after release.
- Live brush preview image processing now runs on a background dispatcher; newer pointer updates cancel stale preview jobs so an older result cannot overwrite the latest finger position.
- Full-resolution brush commits are protected against overlapping strokes; save/open/reset controls are disabled while image or segmentation processing is active.
- Liquify now samples only the local source patch around the brush instead of allocating two full-photo pixel arrays, and caps extreme drag displacement to keep memory use predictable.
- Shape and hair volume brushes now deform along the full finger path, using a bounded local displacement field instead of applying one warp only at the stroke's starting point.
- Face-shape deformation now uses a compact 256×256 face-region mask generated from ML Kit face bounds; brush warps are restricted to the selected face or all detected faces rather than the full person silhouette.
- Portrait and hair segmentation results are ignored if they belong to a photo that is no longer active.
- Changing the source photo resets its prior edits, face detections, masks, adjustment values, and applied-effect history. The global reset action returns the editor to the Looks tab and clears edits.
- Added per-category Apply/Cancel transaction snapshots and a compact three-step undo / five-step redo history for committed effect transactions; switching categories no longer silently resets the pending transaction baseline. Existing brush stroke undo/redo remains.
- Hair segmentation is shared between Hair Styles and Hair Colors rather than duplicated.
- The hair-segmentation model is loaded asynchronously off the UI thread, so opening the editor does not synchronously initialize the model during composition.
- Skin and makeup controls are now hidden behind a clear face-detection prerequisite message when no face is detected, avoiding sliders that appear active but cannot affect the image.
- Added local contour-based smile, nose-slimming, lip-volume, and cheekbone-lift adjustments with per-face intensity controls.
- Implemented makeup overlays: blush is feathered around cheek landmarks and lipstick is clipped to the detected lip contour polygon; both are rendered once per effect pass to avoid accidental double-strength overlays. Skin smoothing now uses edge-aware neighborhood weights and skips eye/brow detail zones to reduce waxy faces.
- Added per-face under-eye brightening guided by detected eye landmarks. This softens dark under-eye appearance with a subtle local lightening overlay; it is not a 3D eye-bag removal model. These are restrained geometric warps, not generative facial reconstruction; smile does not synthesize teeth or a fully generated open-mouth smile.

- Portrait looks now exclude the monochrome preset; black-and-white and other technical color treatments remain in the separate Filters category, keeping the main Looks row focused on photographic portrait styles.

- The retouch/healing brush reads and writes only the stroke bounding region instead of scanning every row across the full photo. Clone samples come from the immutable source image, and overlapping brush dabs are accumulated before blending, reducing order-dependent smearing and repeated blending along continuous strokes. The full-resolution output bitmap is still copied for safe undo/history.

- Hair polish now uses edge-aware, hair-mask-only neighbourhood sampling: background/skin pixels are excluded from smoothing, and shine is feathered near the segmentation boundary to reduce colour bleed around flyaways.
- Android app version is 0.9.24 (versionCode 36); retouch now has both healing and a feathered restore/erase mode that restores original pixels under the brush; live brush preview uses a single worker with a latest-only pending request, so pointer events are coalesced instead of spawning concurrent CPU bitmap jobs or dropping the newest finger position. On release, the final full-resolution stroke waits for the preview worker to finish before processing, avoiding competing bitmap operations. Added a glasses category with four face-landmark-aligned frame styles (classic, sunglasses, thin, oval), per-face selection, and removal. Oval frames now follow the eye-line angle and temple arms extend toward the correct image-side of each eye. These are geometric overlays, not a generative try-on model. The integrated build includes editor transactions, contour-based makeup and face-shape adjustments, memory optimizations, and selected-face shape brush. Keep history compact to limit full-resolution bitmap retention on 8 GB devices.

## Product scope decision — hairstyle generation and excluded features

- The reference video includes a Gender category, but we are deliberately excluding gender transformation from AI Face Studio. It is not a priority for this app and will not be implemented.

- HairFastGAN is the strongest openly released candidate found for reference-image hairstyle transfer. Its repository code is MIT, but its documented inference stack requires Linux, Python/PyTorch, NVIDIA GPU and CUDA/cuDNN, with a multi-model pretrained-weight bundle. The paper's sub-second result is on an NVIDIA V100, not a mobile SoC. It is therefore not a drop-in Android/ONNX model and is not suitable to bundle into the current 8 GB tablet APK without a separate conversion, quantisation, memory and quality-validation project. Do not label the current hair brush tools as hairstyle transfer.
- Qwen-Image-2.1 converted for Android is a real local image-editing path, but its published demo benchmarks are several minutes per edit on Snapdragon 8 Gen 2 with 16 GB RAM, and the model license is Qwen Research. It is not an acceptable default for this app's 8 GB target or a simple one-APK offline feature.
- Current Hair tab is renamed to “Укладка” to describe the actual local tools (volume brush, flyaway healing, smoothing/shine) without implying that new haircut shapes can already be generated. A dedicated “Причёски” feature should only appear once a validated on-device model or a clearly optional user-controlled cloud backend is integrated.
- Gender transformation is intentionally excluded from the product scope; no tab, control, model, or roadmap task will be added for it.

## Implementation priorities

### P0 — Editor interaction and stability
1. Preserve the existing photo picker, face detection, segmentation, brush tools, undo/redo, save, and press-and-hold original comparison.
2. Add a proper per-effect edit session model so Cancel discards pending changes and Apply commits them. (Initial transaction snapshot, Apply/Cancel controls, and compact applied-effect undo/redo history are implemented; device validation and edge-case testing remain.)
3. Keep a low-resolution interactive preview separate from the full-resolution export bitmap. (Partially implemented for brush/liquify; needs performance validation and broader effect coverage.)
4. Ensure all expensive image processing runs off the UI thread. (Brush commits, full-photo preview rendering, and export run off the UI thread; live brush previews remain reduced-resolution and CPU-rendered.)

### P1 — Live geometry
1. Cache face landmarks and masks once per source photo.
2. Render a live warp preview while the pointer moves, without rerunning face detection or segmentation per pointer event. (A CPU bitmap preview exists; GPU-backed rendering is still outstanding.)
3. Use GPU-backed rendering (OpenGL ES or an equivalent supported Android rendering path) for the interactive preview. (Not implemented; do not claim 60 FPS.)
4. Bake the final full-resolution warp asynchronously on release.
5. Preserve the background and keep shape deformation inside detected face regions using the compact face mask. (Face-region restriction implemented; device-quality tuning remains.)
6. Keep each face's edit region isolated when a face is selected.

### P2 — Video-matched category structure
Organize the editor around the demonstrated categories: Impression, Hair Styling, Sizes, Makeup, Skin, Smiles, Hair Colors, Age, Glasses. Keep the large photo preview and horizontally scrolling effect tiles.

### P3 — Real effect implementations
Implement each category as a real image operation with preview, selection state, cancel/apply, and undo/redo. Basic smile, nose slimming, lip-volume, and cheekbone-lift warps are implemented; generated hairstyle transfer still requires a suitable bundled model. Age transformation is integrated in source using the local FRAN ONNX model (MIT; 124 MB source model bundled inside the APK; Android package is restricted to arm64-v8a to avoid shipping unused x86/32-bit native libraries; version 0.9.19 builds successfully, while real-device quality and performance validation remains pending), and glasses currently use face-landmark geometric overlays; higher-fidelity 3D/perspective try-on remains outstanding. Do not expose decorative tiles that do not perform an edit. Where a feature needs a model or asset that is not bundled, mark it unavailable rather than silently faking it.

## Acceptance checks
- Selecting a category does not reset the source photo or unrelated edits.
- Before/after is shown by holding the comparison control and reverts on release.
- A geometry stroke visibly responds during the drag, not only after release.
- Full-resolution export does not block the UI.
- Undo/redo and Cancel restore the correct edit-session state, including when the user changes categories before applying.
- Face selection scopes supported face effects to the selected face; "All faces" remains available.
- The UI remains usable on an 8 GB Android tablet and handles large photos without avoidable full-frame temporary arrays.

## FRAN inference quality correction

The Android age processor now follows the reference ONNX inference geometry more closely: resize the face crop to 1024×1024, evaluate nine 512×512 windows at stride 256, and blend overlapping residual predictions with cosine weights before compositing. The reference implementation documents this 1024px sliding-window path; a single 512px pass is a lower-detail shortcut and can introduce visible seams when generalized to larger crops.

The Android implementation keeps the feathered face-region mask in the alpha channel during compositing, preserving source pixels outside the edited region instead of resampling the entire square crop. It still requires device-level visual validation. CI verifies compilation and model file hashes only; it does not execute ONNX inference or assess identity preservation, speed, or visual quality. The current feathered oval is a lightweight face-region guard, not a learned skin segmentation mask.


## High-resolution photo memory optimization

Large photo effects now process image rows instead of allocating multiple full-frame pixel arrays. Hair recoloring, hair smoothing/shine, portrait detail sharpening, and background blur use row buffers and write into a destination bitmap. Background blur samples the reduced blur image directly, avoiding a second full-resolution blurred bitmap and three full-frame color arrays. This reduces peak temporary memory for high-megapixel photos while preserving the original-resolution output bitmap.

Performance and peak memory still need measurement on the target Android tablet; this change is a structural allocation reduction, not a measured benchmark.



## Portrait background blur quality pass

- Replaced simple low-resolution enlargement with a separable 5-tap Gaussian approximation on the reduced image before bilinear sampling.
- The blur kernel runs horizontally and vertically on the downsampled buffer, preserving the row-based full-resolution compositor and bounded temporary memory.
- This reduces blocky/pixelated background blur while keeping the original foreground blend and segmentation confidence mask.
- Visual quality and processing time still require validation on target Android devices.


## UI and export guard audit

- Increased contrast of the face selector heading on the light editor surface; the previous light-gray label was difficult to read.
- The Save action now remains disabled while age-model processing is active, matching the other processing locks and preventing overlapping export work.
- These are code-level fixes; the Android workflow must still compile the updated branch before they are considered build-verified.


## Age-processing coordination

- Age-model processing now shares the editor's busy-state guard with brush, segmentation, hair processing, and export actions. The age action is disabled during other heavy operations and rechecks the guards at launch.
- The image preview now shows its processing indicator while the age model is running.
- This prevents overlapping heavyweight image/model operations from competing for bitmap memory and CPU. Runtime behavior still needs device validation.


## Cross-operation segmentation guard

- Hair and portrait segmentation now refuse to start while age processing, brush edits, export, or the other segmentation task is active.
- Both segmentation buttons reflect the same busy states, so the UI and action-level guards agree.
- This closes a remaining overlap path that could allocate additional full-photo/model buffers while FRAN is processing. Target-device memory and responsiveness still require real-device tests.


## Liquify stroke memory guard

- Removed duplicated shared endpoints when sampling adjacent finger-path segments.
- Added a hard ceiling of 2,048 sampled brush centers per stroke.
- Added a checked 64-bit bounding-region calculation and a 2.5-million-pixel cap before allocating the three displacement-field arrays.
- Oversized strokes now fail with a readable Russian message instead of risking an integer overflow or a large avoidable allocation/OOM crash. The user can split a long deformation into shorter strokes.
- This is a defensive memory bound, not a GPU optimization; preview responsiveness and full-resolution quality still need target-device testing.


## Retouch and restore stroke bounds

- Added a 4,096-sample ceiling to healing and erase/restore paths, matching the same defensive approach as liquify.
- Added a checked 64-bit area cap before allocating the restore mask and pixel buffers.
- Excessively long or broad strokes now return a localized error through the existing brush error handler rather than allocating unbounded path/region buffers.
- The limits are safeguards, not a substitute for measuring actual memory use on the target tablet.


## Bitmap undo/redo memory budget

- Replaced the fixed 12-entry bitmap undo history with a 96 MiB allocation-byte budget.
- Undo and redo histories retain the newest immutable bitmap states that fit the budget; older states are dropped when necessary.
- History transitions reuse already immutable bitmap instances rather than making another full-resolution copy at every undo/redo click.
- This makes the number of available undo steps depend on the source photo dimensions instead of silently retaining up to twelve full-resolution images. The UI should remain functional, but very large photos may expose fewer undo steps.
- Device memory profiling is still required; the 96 MiB cap applies to each local brush history list, not the original photo, active working bitmap, ML models, or applied-effect snapshots.


## Applied-effect snapshot history memory budget

- Applied-effect undo and redo now use a conservative 96 MiB budget per history instead of fixed entry counts.
- Snapshot size estimates include retained manual-edit bitmap allocation, portrait confidence-mask storage, and hair category-mask storage.
- Histories preserve only a contiguous newest tail: when the next older state would exceed the budget, pruning stops rather than skipping a state and creating a misleading undo timeline.
- The bitmap brush history uses the same contiguous-tail rule after this audit.
- Estimates are intentionally conservative and may count shared masks/bitmaps more than once; they do not account for all Compose references, original/current images, or ML model memory. Real device profiling remains required.


## Gallery decode and export memory safeguards

- Gallery import now performs a bounds-only decode first, then reopens the URI and decodes with a power-of-two sample size.
- Editing input is capped at approximately 16 megapixels and an 8192-pixel maximum edge to limit the initial ARGB bitmap allocation on memory-constrained Android devices.
- The editor preserves the best sampled resolution within those limits; this is a memory-safety tradeoff and may reduce resolution for very large originals.
- JPEG export now checks the Boolean result from Bitmap.compress. If insertion or writing fails, the partially created MediaStore item is deleted rather than leaving a broken image behind.
- Gallery import now reads EXIF orientation and applies the standard rotate/flip transforms, including mirrored orientations, before editing. Device-side memory/performance profiling remains to be validated separately.


## Export intermediate bitmap lifetime

- The export pipeline now advances through preset, adjustments, face effects, background blur, hair color/finish, and detail enhancement while retaining only the current generated bitmap.
- Each previous intermediate is recycled as soon as the next distinct bitmap is produced; the original editor source is never recycled by the pipeline.
- The final generated bitmap is recycled after the MediaStore write completes or fails.
- If a processing stage throws, the current generated intermediate is released before the error propagates.
- This reduces peak memory from several simultaneously retained full-resolution intermediates. It does not reduce the memory required by each individual processing stage or the original image.


## Gallery import failure handling

- Gallery decoding is now wrapped in try/catch/finally so the global busy lock is always released after a failed or successful import.
- A failed decode reports a localized error and leaves the previously opened photo intact instead of stranding the editor in a busy state.


## CI build queue reliability

- Android workflow concurrency no longer cancels an active build whenever another commit is pushed to the same branch.
- Newer commits can queue behind the current validation run, reducing wasted SDK/model downloads and allowing each active build to finish.


## Atomic photo replacement and stale-result invalidation

- When a newly decoded photo is ready, face detections, per-face settings, portrait/hair masks, manual brush edits, preview state, and undo/redo snapshots are cleared synchronously before the new bitmap is published to Compose state.
- Photo-scoped controls (background blur, hair tool/finish, detail, and original-preview mode) are reset in the same transition, avoiding a frame where controls or masks from the previous image can affect the new image.
- The empty-state photo picker now respects the same busy locks as the main picker, preventing overlapping gallery imports during segmentation, age processing, brush edits, or export.
- The existing LaunchedEffect reset remains as a second defensive initialization path. ML callbacks still verify the source bitmap identity before publishing asynchronous masks.


## Live preview bitmap lifetime

- The live preview now uses the same staged bitmap pipeline as export, releasing each generated intermediate as soon as the next distinct stage is available.
- When a new preview replaces an older generated preview, the old bitmap is recycled from the disposed Compose effect rather than retained after it is no longer displayed.
- If a preview coroutine is cancelled after rendering has produced a bitmap but before it can publish the result, the unpublished bitmap is released in a finally block.
- The source bitmap (original photo, manual edit baseline, or active brush preview) is never recycled by preview cleanup.
- Visual and lifecycle validation on real Android hardware remains required, especially while rapidly changing sliders and switching photos.


## Brush preview and face-selector allocation cleanup

- Brush preview work now keeps a reference to its generated bitmap until the UI coroutine has either published it as the latest valid preview or rejected it as stale.
- If a newer pointer update supersedes an in-flight render, the obsolete generated preview is recycled instead of being silently abandoned.
- If the preview coroutine is cancelled after CPU rendering has allocated its bitmap, a finally block releases the unpublished result.
- Face-selector thumbnails are now disposed and recycled when their face/photo composition leaves the UI, preventing one crop bitmap per detected face from accumulating across photo changes.
- The active source bitmap is protected from preview cleanup. Real-device stress testing during rapid drags and face/photo changes remains necessary.

## Beauty preset thumbnail bitmap lifecycle

- Preset-card previews now release temporary downscaled thumbnails and intermediate preset bitmaps after the final preview is rendered.
- The final per-card preview bitmap is recycled when that card's composition is disposed or its source/preset changes.
- This prevents repeated photo changes and preset recompositions from retaining a set of small generated bitmaps for every card. The source photo is never recycled by thumbnail cleanup.
- This is a lifecycle cleanup; visual output is unchanged and target-device memory profiling remains required.

## Android CI dependency retry

- The Android build job retries the Gradle assemble step up to three times with increasing short delays. This specifically handles transient dependency-repository throttling such as HTTP 429 from Maven Central; persistent compiler or dependency errors still fail the job.
- The retry does not mask a successful-build requirement: the APK artifact is uploaded only after Gradle exits successfully.


## Face-effect peak-memory reduction

- The face-effects pipeline now releases its immutable full-frame source pixel array immediately after the smoothing and eye-brightening pass, before allocating the output bitmap and mouth-warp patches.
- The mutable result buffer remains the working image for makeup, contour warps, smile, and glasses. The original source bitmap remains untouched.
- This shortens the lifetime of one additional full-frame `IntArray` on high-resolution photos; it does not eliminate the working result buffer or the output bitmap, and actual peak heap use still needs profiling on the 8 GB tablet.

### Age-effect feathering correction

- The FRAN residual is now applied to RGB without pre-multiplying by the face mask; the feathered mask is carried once in alpha and composited over the untouched source. This avoids unintentionally applying the edge mask twice (`mask²`), which weakened the age effect around the face boundary. Device-level visual validation is still required.


## MediaPipe hair-mask resource lifetime

- Hair segmentation now closes the input `MPImage` in a `finally` block after inference and closes the returned category-mask `MPImage` after copying its category bytes into the app-owned compact mask.
- This releases native-backed image storage promptly on repeated hair-segmentation runs instead of waiting for garbage collection. The segmenter itself remains owned by the editor composition and is closed when that composition is disposed.
- This is a lifecycle fix; repeated-run memory behavior still needs measurement on a physical Android device.

## ONNX age processor resource audit (December 2026)

- The FRAN inference result and each input tensor are closed for every tile, including error paths.
- If processor initialization fails while validating/copying the model or creating the ONNX session, session options are now closed before the exception is rethrown.
- If full-resolution age-effect compositing fails after allocating its output bitmap, that bitmap is recycled before propagating the error.
- This is a native-resource and failure-path hardening change. It does not change the age model, effect quality, or measured runtime; the latest commit still requires CI and device validation.

## Brush output failure-path cleanup (December 2026)

- Liquify stroke, erase/restore stroke, and hair-finish operations now recycle their newly allocated destination bitmap if pixel processing throws before the bitmap can be returned to the editor.
- Successful results are returned unchanged; the input/source bitmap is never recycled by these failure handlers.
- This prevents abandoned full-resolution destination bitmaps from remaining allocated after an exceptional processing path. It does not change effect appearance or replace on-device memory testing.
- The Android module currently declares version 0.9.22 (versionCode 34). The most recent verified Android CI build before this brush cleanup passed; this new commit must pass CI independently before being called build-verified.

## Scaled brush preview bitmap lifecycle (December 2026)

- The downscaled preview source and the optional downscaled original used by erase/restore are now released after a completed brush stroke, including the empty-stroke path.
- On gesture cancellation, preview rendering is cancelled and joined before its source bitmaps are recycled, avoiding a use-after-recycle race with the CPU renderer.
- Full-resolution source photos are excluded from cleanup; only temporary scaled copies are released.
- This addresses repeated-stroke memory retention on large photos. It does not claim a measured frame-rate improvement; device stress testing remains required.

## Healing brush failure-path cleanup (December 2026)

- The full-resolution healing/blemish brush now recycles its destination bitmap if row processing or pixel compositing throws before returning a result.
- The source photo remains untouched and is never recycled by this cleanup.
- Together with the existing liquify, restore/eraser, and hair-finish guards, all multi-row brush output paths now release their destination bitmap on processing failure.
- This is a memory-safety improvement, not a claim of faster brush rendering; build and real-device validation remain required.

## Liquify hot-loop optimization (December 2026)

- Replaced per-pixel capturing channel lambdas in the bilinear sampling loop with direct RGB interpolation arithmetic, avoiding repeated short-lived function objects in the hottest part of the brush renderer.
- Precomputed protection-mask X coordinates once per affected column and Y coordinates once per affected row, removing repeated floating-point coordinate division and clamping from each protected pixel.
- The displacement field, interpolation method, mask threshold, and output pixels are otherwise preserved; this is intended to reduce CPU overhead and allocation churn, not a measured FPS claim.
- Benchmarking and visual equivalence checks on Xiaomi Pad 8 and Redmi Note 14 remain outstanding.

## Facial warp sampling optimization (December 2026)

- Removed per-pixel channel-extraction lambdas from bilinear sampling used by local facial feature warps.
- RGB and alpha interpolation now uses direct scalar arithmetic, matching the existing bilinear interpolation order and clamping behavior.
- This reduces short-lived allocation pressure in smile, nose, lip, and cheek deformation paths. No device FPS or visual-equivalence benchmark is claimed; both remain validation tasks.

## Skin-retouch landmark hot-loop optimization (December 2026)

- Face landmark coordinates and availability flags are now read once per face before the per-pixel skin-retouch loop.
- Replaced per-pixel scans over temporary eye/mouth landmark lists with direct squared-distance checks against the cached coordinates.
- The eye-protection and mouth-exclusion radii and their strict comparison thresholds are unchanged. This is a CPU-work reduction only; no device benchmark or quality claim is made.

## Facial landmark aggregation allocation cleanup (December 2026)

- Replaced temporary mapped lists and collection averaging for cheek, nose, lip, smile, and glasses landmark centers with direct scalar accumulation over the existing point lists.
- The computed arithmetic mean is unchanged; the change removes short-lived intermediate collections from facial-effect setup and overlay geometry calculations.
- This is a small allocation reduction outside the per-pixel image loops, not a claim of a measured frame-rate improvement. Android CI and real-device responsiveness/visual checks remain required.

## Face-shape mask allocation cleanup (December 2026)

- Face-shape mask generation now stores face centers and radii in primitive arrays and uses an indexed loop for pixel inclusion checks.
- Removed the per-pixel collection predicate and its captured lambda, plus the mapped list of temporary per-face arrays. Mask geometry and the selected-face behavior are unchanged.
- This reduces temporary allocations during mask regeneration; no frame-rate claim is made. Device-level latency and visual checks remain outstanding.

## Facial pixel-buffer copy reduction (December 2026)

- Facial effects now allocate a separate immutable source pixel buffer only when skin smoothing or eye brightening needs to sample original neighboring pixels.
- For overlays and geometry-only effects, the working result reuses the single pixel array instead of eagerly copying the full image buffer. Output behavior is unchanged because those stages do not read the original pixel array after mutation.
- This reduces one full-resolution integer-array copy for common face-effect combinations. CI and real-device visual/performance validation are still required.

## Frame-aligned editor preview scheduling (December 2026)

- The editor preview effect now waits for the next Compose display frame before starting a full-resolution render.
- Rapid state changes arriving within the same frame cancel the previous effect before its CPU render begins, coalescing slider-driven updates instead of immediately launching redundant work for every intermediate value.
- This preserves the existing full-resolution preview pipeline and face-coordinate geometry; it does not introduce downscaled previews or change exported image quality.
- The change is intended to reduce wasted render work during fast slider movement. Actual latency and frame-time improvements must still be measured on Xiaomi Pad 8 and Redmi Note 14.



## Under-eye retouch allocation cleanup (December 2026)

- Replaced the temporary two-item landmark list and `mapNotNull` allocation with direct left-eye and right-eye landmark lookups.
- Moved the shared under-eye ellipse compositor into a small helper so each detected eye uses the same pixel math without creating a temporary collection.
- The overlay color and ellipse geometry are calculated once per eye pass; the resulting pixels and visual strength are unchanged.
- This removes short-lived collection/iterator allocations from the per-face retouch path. It is not a measured FPS claim; visual output and performance still require device validation.


## Hair protection-mask conversion cleanup (December 2026)

- Replaced the `map { ... }.toFloatArray()` conversion with a single pre-sized `FloatArray` populated directly from the compact hair categories.
- The mask is still recomputed only when the source hair mask changes; zero/nonzero category semantics are unchanged.
- This removes an intermediate boxed/list-backed conversion during segmentation updates. It is a small allocation cleanup, not a measured rendering-speed claim.


## Cheek-effect contour allocation cleanup (December 2026)

- Replaced temporary two-element contour lists and their iterator/lambda chains in blush and cheek-lift processing with direct left/right cheek helper calls.
- The helpers preserve the same contour selection, center calculation, ellipse dimensions, overlay color/strength, and cheek-warp parameters.
- This removes small temporary collection allocations from face-effect setup. It does not claim measured FPS gains; CI and real-device visual/performance validation remain required.


## Natural-look filter selection cleanup (December 2026)

- Removed the monochrome and cool-tint presets from the visible filter carousel.
- The underlying preset definitions remain available internally, but users are no longer offered the explicitly unwanted black-and-white or cold looks in the editor.
- Other photo-oriented looks and the original option remain unchanged. This UI change still requires the matching Android CI build and visual device validation.


### Cached natural-look filter list
- Moved the visible preset selection into a single file-level list so Compose recompositions reuse the same filtered collection instead of allocating it repeatedly.
- Kept the visible filter set unchanged: monochrome and cool-tint presets remain hidden.

## Image-processing hot-loop cleanup (December 2026)

- Portrait background blur now precomputes source-to-mask coordinates and reduced-image sampling coordinates once per axis, rather than repeating coordinate scaling and clamping for every full-resolution pixel.
- Hair recoloring now precomputes the source-to-hair-mask coordinate mapping and uses direct 3×3 category checks, avoiding repeated float coordinate conversions and nested loop setup in the pixel hot path.
- Portrait detail enhancement now reads the 3×3 neighborhood through explicit row-buffer accesses rather than selecting a row inside nested loops for every output pixel.
- The blur interpolation, hair vote threshold, tint blend, and detail-enhancement arithmetic are preserved. These are CPU-overhead reductions only; they are not measured FPS claims.
- The current CI build verifies compilation and APK packaging, not visual equivalence or runtime performance. Target-device checks on Xiaomi Pad 8 and Redmi Note 14 remain outstanding.

- The local healing brush now keeps one immutable full-image pixel buffer and writes only the affected brush rows into its output bitmap. This removes a redundant second full-resolution IntArray allocation while preserving the original-source sampling used for the clone/heal blend.


## Additional hairstyle-transfer candidate review (December 2026)

- **Xiaojiu-z/Stable-Hair** is an Apache-2.0 PyTorch implementation of a two-stage diffusion hairstyle-transfer method. The official repository describes a Stable Diffusion 1.5 / Diffusers pipeline and asks users to download separate pretrained stage-1 and stage-2 weights from Google Drive.
- The method is relevant to the product goal because it transfers a reference hairstyle while attempting to preserve identity and background. However, the published implementation is a Python/PyTorch research pipeline, not an Android/ARM64 package. The README also warns that results depend strongly on the bald-conversion stage and that the released training data is limited to aligned/cropped FFHQ face images.
- **Decision:** do not bundle or expose it as an Android feature yet. The repository license alone does not establish redistribution rights for separately hosted checkpoints, and there is no verified mobile inference path, quantized model, 8 GB RAM profile, or target-device benchmark. It may be evaluated later as an optional PC/local backend, but only after checkpoint licensing and deployment requirements are independently verified.
- Source: https://github.com/Xiaojiu-z/Stable-Hair


## Additional hairstyle-transfer and mobile-runtime review (December 2026)

- **HairFusion (AAAI 2025)** is a technically relevant reference-image hairstyle-transfer method, but it is not a deployable fit for this APK as-is. Its official repository is **CC BY-NC-SA 4.0**, documents a CUDA/PyTorch 2.0 stack, requires DensePose/Detectron2 preprocessing, and lists an 8.4 GB HairFusion checkpoint plus a 3.97 GB VAE checkpoint. The documented pipeline is not an Android/ARM64 runtime. Do not bundle these weights without a separate license and deployment review.
- **Nightmare Mobile** and **Local Dream** demonstrate that Android diffusion runtimes exist for selected Snapdragon/NPU devices. They are inference runtimes, not ready-made hairstyle-transfer models; their hardware/model support does not establish that this editor can run a faithful hair-transfer pipeline on the target 8 GB devices. Treat them as runtime research only, not as an implemented feature.
- **Qwen Image 2.1 mobile ports** are not a practical baseline for this product's 8 GB target: a published Android implementation recommends 12 GB+ RAM and reports multi-minute inference on a Snapdragon 8 Gen 2 / 16 GB test device. Do not use it as the default local hairstyle engine.
- Current decision: keep the hairstyle category honest and retain existing hair tools; do not ship a fake preset carousel. Continue evaluating a genuinely deployable option: either a permissively licensed compact Android model with measured target-device performance, or an optional user-controlled inference backend. Any backend must be opt-in, clearly disclose where the photo is processed, and not require registration/SMS or a paid API.

## Explicit hair-color selection (December 2026)

- Running hair segmentation now creates and stores the hair mask without silently selecting the first color swatch.
- Hair detection is a preparation step only; the original hair color remains unchanged until the user explicitly chooses a shade.
- This prevents opening the hair tools from unexpectedly recoloring a user's hair to the default brunette swatch.
- The change does not add hairstyle replacement. Reference-based hairstyle transfer remains a separate model/runtime task and is not represented as implemented.


### Interactive brush preview workload (0.9.24)

The live brush preview uses a maximum 720 px longest edge instead of 840 px on large source images. This reduces the preview pixel workload while the finger is moving; the committed stroke is still rendered against the full-resolution source after the gesture ends. This is a preview-performance trade-off, not a GPU backend or a claim of measured device FPS. Physical-device latency and visual quality still require validation on the target phones/tablets.


## Expanded FaceApp parity scope and implementation order

The user requested broad FaceApp feature parity with a familiar, easy-to-use horizontal icon carousel. This is a product roadmap, not a claim that every item is already implemented.

### Main editor navigation

The primary carousel now follows this order:
1. Impression
2. Hair
3. Sizes
4. Makeup
5. Skin
6. Smiles
7. Hair Colors
8. Age
9. Glasses

Secondary editing tools follow after the primary portrait categories:
- Retouch
- Light
- Color
- Filters
- Background
- Face diagnostics

The carousel uses compact icon tiles with a distinct selected state. Keep the photo preview dominant and keep each category's actual controls in the panel below it. Do not add non-functional tiles merely to imitate another app.

### Additional parity features to implement

Based on the supplied reference video and current official FaceApp feature descriptions, add these items to the backlog:

- Facial geometry: face width/height, jawline, chin, cheeks, forehead, eye size/position, eyebrow position, nose and lip controls, symmetry, per-face targeting.
- Skin and retouch: blemish removal, wrinkle reduction, texture-preserving smoothing, local dodge/burn, local blur and sharpening.
- Makeup and details: foundation/skin tone, blush, lipstick, eyeliner, lashes, brows, teeth whitening, eye-color lenses.
- Hair: flyaway cleanup, volume, smoothing, shine, hair color, beard/moustache styling, and later realistic hairstyle transfer.
- Photo adjustments: exposure, contrast, highlights, shadows, whites, blacks, temperature, tint, saturation, sharpness, noise reduction, clarity, vignette and light effects.
- Editing tools: object removal, crop, rotate, straighten, horizontal/vertical flip, drawing, blur brush and local adjustment brushes.
- Presets and workflow: multiselect/combine effects where supported, reusable presets, before/after comparison, per-effect cancel/apply, undo/redo, save/export.
- Body/weight transformations and reference-style transfer are later research items; they must not be exposed until a technically credible implementation exists.
- Video editing is a separate future product area, not part of the current still-photo editor milestone.

### Delivery sequence

1. Finish and visually validate current hair tools on real photos.
2. Complete face geometry controls and per-face targeting.
3. Improve skin retouch and local brushes.
4. Expand makeup, eyes, teeth and accessories.
5. Add full photo adjustment controls and light effects.
6. Add object removal and crop/transform tools.
7. Evaluate beard/moustache and hairstyle generation models for local Android feasibility, licensing, memory and quality.
8. Run a full device validation and deliver a stable APK.

### UX acceptance requirements

- The main category carousel is horizontal, icon-led, readable and touch-friendly.
- Selected category is visually obvious; labels remain legible on small screens.
- Category changes do not discard pending edits.
- Controls are grouped by task and never require hunting through unrelated tabs.
- Photo zoom/pan and brush coordinates remain aligned.
- Every visible effect must perform a real operation, have a clear processing state, and support undo/reset as appropriate.
- Keep the gender transformation feature excluded per the user's prior decision.


## Integrated release-hardening batch — December 2026

- Gallery decode checks cancellation between metadata, bounds, sampling, decode, and EXIF transform stages. A decoded candidate remains explicitly owned until the new photo is published; cancelled or failed imports recycle unpublished bitmaps.
- Face detection publishes results and clears its busy indicator only when the detected bitmap is still the active source. ML Kit tasks cannot be interrupted after submission, so stale callbacks are ignored rather than allowed to mutate the new editor session.
- Lazy FRAN session initialization retains ownership across the IO dispatcher handoff and closes an ONNX processor if composition cancellation occurs before publication.
- Age rendering is tracked as a photo-scoped job. Switching photos cancels the previous render, rejects stale output, and releases unpublished intermediate bitmaps.
- Brush finalization is tracked as a photo-scoped job. Old strokes cannot overwrite a newly selected photo, clear its preview, or release the new job's busy state. Bitmap ownership is retained across dispatcher cancellation boundaries.
- Export retains explicit ownership of the generated full-resolution bitmap across the dispatcher handoff and recycles it if saving is cancelled before completion.
- CI now verifies the APK package ID, version code/name, inclusion of the hair and FRAN models, presence of ARM64 native libraries, and absence of non-ARM64 native libraries before uploading the artifact.
- These are source-level lifecycle protections and package-integrity checks. They do not replace physical-device profiling, photo-quality review, or interaction testing.


## Canvas operation-lock audit — December 2026

- The photo canvas now keys its pointer-input lifecycle to the same global busy states used by editor actions: export, portrait segmentation, hair segmentation, brush finalization, and age inference.
- A new gesture is rejected while any of those operations is active.
- If a heavyweight operation begins during an active drag, Compose restarts the pointer-input handler; the existing cancellation path invalidates queued preview work and releases temporary preview bitmaps after their workers finish.
- This closes a UI-level path where a canvas gesture could previously start even though the corresponding action buttons were disabled. It is a concurrency/interaction guard, not a claim of measured rendering performance.

## Face preview scaling and natural teeth whitening (December 2026)

- Face-effect previews now render against a bounded 1280 px longest-edge bitmap. ML Kit face bounds, eye/mouth landmarks and supported contours are transformed into the same preview coordinate space; the final saved image continues to use the original full-resolution geometry.
- Smile deformation and glasses overlays use the same scaled geometry adapter as the other face effects, avoiding mixed source/preview coordinates.
- Added a restrained teeth-whitening control to Makeup. It uses the detected inner upper/lower lip contours and only lifts already-bright, relatively neutral pixels inside that polygon. Dark mouth areas, lips and surrounding skin are intentionally left alone.
- If inner-mouth contours are missing or the teeth are not visible, the whitening operation safely does nothing rather than painting a generic white strip.
- CI compilation and APK packaging are required before this change is build-verified. The appearance of whitening, contour stability, and preview responsiveness still require visual testing on Xiaomi Pad 8 and Redmi Note 14.

- Makeup also includes a restrained upper-eyelid eyeliner tool with five selectable colors. It follows the detected upper eye contour only; the lower contour and eye interior are excluded. Missing or incomplete eye contours safely skip the effect.
- Eyeliner intensity and color are stored in the same per-face settings as blush and lipstick, so multi-face selection, reset and snapshot history remain consistent.
- Added a soft upper-eyelid eyeshadow band with five selectable colors. It follows the detected upper eyelid arc, tapers at the corners, and fades upward; it does not fill the eye interior. Intensity and color are per-face settings and are included in normal reset/history behavior.
- Added a natural lip-gloss highlight effect. It is clipped to the detected lip polygon, fades by local brightness and does not flood-fill dark mouth pixels; intensity is stored per face.
- Added per-face eyebrow tint with five natural shades. The tint is clipped to the polygon between ML Kit's upper and lower eyebrow contours; missing/incomplete contours safely skip the operation rather than painting an estimated rectangle.


## Expanded portrait makeup batch

- Added a restrained foundation pass that reduces small chroma differences while preserving luminance and local texture.
- Added cheek contouring with a soft lower-cheek/outer-face falloff rather than a full-face dark overlay.
- Added cheekbone and nose-bridge highlight with brightness gating to avoid clipping already-bright pixels.
- Added a subtle warm tan adjustment with luminance protection.
- Added a soft under-eye concealer adjustment with a bounded eye-area falloff; eye interiors and mouth regions remain excluded by the existing facial-detail protection.
- All five controls are stored per face and use the editor's shared processing lock and cancellation path. Visual quality still needs real-photo review on target devices.


## Eye and lip finishing batch

- Added per-face eye clarity, using local micro-contrast only inside ML Kit eye contours and immutable source pixels.
- Added per-face lip saturation, clipped to the detected outer lip polygon. It enhances existing colour rather than applying another lipstick shade; dark inner-mouth pixels are skipped.
- Missing or incomplete facial contours safely skip the effect. Both controls follow normal reset and snapshot behaviour.


## Local hair shine brush

- Added a feathered shine brush that works only on pixels classified as hair by the segmentation mask.
- The brush preserves the existing strand hue, applies a restrained luminance lift, interpolates fast pointer movement, and checks cancellation during rasterization.
- Added brush strength and radius controls alongside the existing global hair shine slider.


## Nose and lip geometry batch

- Added a nose-tip lift adjustment driven by ML Kit's detected lower-nose contour; it safely skips when the contour is incomplete.
- Added independent lip-width shaping using the detected upper/lower outer lip contours. The existing lip-volume adjustment remains separate.
- Both adjustments are stored per face, sanitized before rendering, and use the existing bounded local warp with cancellation checks.
- These geometry effects require real-photo review for naturalness and contour stability.


## Facial proportion batch

- Added nose shortening using the detected nose bridge and lower-nose contours, separate from nose slimming and tip lift.
- Added eye spacing adjustment using both detected eye contours. Each eye is warped in its own bounded region with mirrored horizontal offsets.
- Extended the existing local warp with an optional horizontal offset and matching source-patch padding; existing effects retain their previous defaults.
- Both controls are per-face, normalized before processing, and safely skip when required contours are unavailable.


## Contour-aware cheek makeup refinement

- Reworked cheek contour and highlight placement to use ML Kit's left/right cheek contours rather than generic face-box coordinates.
- Effects are feathered around each detected cheek and clipped to the face oval; detected eye and lip polygons are protected.
- Missing cheek contours safely skip the effect. The same per-face controls remain in place.


## Local skin dodge and burn brushes

- Added two local skin tools: dodge (soften shadows by brightening) and burn (add subtle depth by darkening).
- Both use a feathered stroke, preserve hue by scaling RGB channels together, and taper their effect near black/white clipping limits.
- The stroke is clipped to the detected face mask, uses bounded memory and cancellation checks, and has independent brush settings.
- The skin-tool selector scrolls horizontally so the additional controls remain reachable on narrow phones.


## Local skin texture recovery brush

- Added a feathered brush that restores restrained micro-contrast after excessive smoothing.
- It sharpens luminance detail only, keeps RGB chroma aligned, and excludes neighbouring samples outside the detected face mask.
- The operation uses a bounded patch, checks cancellation during rasterization, and has independent brush strength/radius settings.


## Photo-wide tonal and finishing controls

- Added independent contrast, highlights, shadows, whites and blacks adjustments in the Light category.
- Added selective vibrance, green-magenta tint and matte fade in the Color category.
- Added a soft vignette and deterministic monochrome film grain in the Light category.
- The three processing stages are part of the shared preview/export pipeline, are included in editor snapshots, and use row-sized pixel buffers with cancellation checks.
- Neutral settings return the original bitmap from each stage, avoiding unnecessary full-frame copies.


## Edge-aware photo noise reduction

- Added an optional full-photo noise reduction stage with luminance-aware 3×3 weights, reducing noise while protecting stronger edges.
- Uses a three-row ring buffer rather than a full-frame pixel array, so working memory remains bounded as image resolution grows.
- Preserves alpha, checks cancellation during processing, and runs in both preview and full-resolution export.


## Selective colour controls

- Added independent saturation controls for warm/skin tones, greens and blues using soft hue-range masks in HSV space.
- The transitions between colour ranges are feathered, so adjustments do not create hard bands or shift unrelated colours.
- Selective colour runs in the shared preview/export pipeline and is stored as part of the photo finishing snapshot.


## Additional photo finishing tools

- Clarity and sharpness use a local luminance high-pass with a compact three-row buffer; dehaze gently expands tonal separation.
- Cinematic split toning adds a soft cool-shadow/warm-highlight palette, with a reversible slider direction.
- Soft glow blends a restrained local highlight bloom only into brighter regions.
- All three stages run in preview and full-resolution export, are included in the editor's finishing settings snapshot, and check cancellation during row processing.


## Selective hue and tonal colour balance

- Added separate hue shifts for warm, green and blue colour families, using soft circular hue masks to avoid abrupt boundaries.
- Added three-axis colour balance (cyan-red, magenta-green and yellow-blue) with luminance-dependent weighting.
- Both stages run after selective saturation and before split toning in the shared preview/export pipeline. Their values are part of the single photo finishing settings object, so reset and undo/redo remain consistent.


## Automatic photo correction

- Auto levels maps the 0.5th and 99.5th luminance percentiles to the available range, reducing sensitivity to isolated outlier pixels and preserving RGB ratios.
- Auto white balance estimates channel gains from low-chroma midtone samples, clamps the correction, and leaves images unchanged when there are too few plausible neutral samples.
- Both corrections are optional strength controls, included in editor snapshots and applied in preview and export.


## Local hair texture brush

- Added a fifth hair tool for localized strand texture recovery/enhancement.
- Uses a feathered brush, hair-segmentation mask, luminance-only high-pass and an edge gate that limits noise amplification.
- Skin and background pixels are excluded; brush radius/strength are independent and preview/final rendering use the same processor.


## Radial and linear photo gradients

- Added three independent photo-finishing controls: radial exposure around the image centre, a soft top-to-bottom linear exposure gradient, and a radial colour/saturation accent.
- The gradients preserve alpha and operate on one scanline at a time, avoiding a second full-frame pixel buffer on memory-constrained devices.
- Neutral values return the original bitmap. Processing checks cancellation every 16 rows and cleans up an incomplete output bitmap on cancellation or failure.
- The controls are stored in the shared photo-finishing settings object and therefore participate in preview, full-resolution export, reset, undo and redo.
- The radial and linear light controls are intentionally subtle; they are composition tools, not replacements for local dodge/burn retouching.


## Mask-aware background finishing

- Added independent background exposure, saturation and warmth controls, applied only outside the foreground/person confidence mask.
- Uses the existing on-device portrait segmentation; no extra model or network request is required.
- Invalid mask values are conservatively treated as foreground to avoid changing the subject. The mask transition is feathered to reduce visible cut-out edges.
- Processing uses one scanline buffer, checks cancellation during rasterization and preserves source alpha.
- Controls are part of shared photo settings and run in preview and full-resolution export; they are available after portrait segmentation alongside background blur.


## Advanced vignette and film grain

- Vignette centre can be shifted independently on horizontal and vertical axes, useful for off-centre portraits and compositions.
- Vignette shape and feathering are independent controls; a smoothstep transition avoids a hard ring.
- Film grain has independent size and chroma controls, from fine monochrome texture to larger subtle colour grain.
- Noise is deterministic by image coordinates, so slider previews do not flicker between frames.
- All controls are stored in PhotoFinishingSettings and use the shared preview/export pipeline with cancellation-safe output cleanup.


## Selective luminance and independent tonal colour grading

- Added separate luminance controls for warm/skin, green and blue hue families using soft hue masks and conservative saturation/brightness guards.
- Added four independent tonal colour controls: warmth and green-magenta tint for shadows, plus warmth and tint for highlights.
- Shadow/highlight masks use smooth transitions, so colour grading does not introduce a hard boundary between tonal ranges.
- Both tools are part of PhotoFinishingSettings and the shared preview/export pipeline. Neutral values return the source bitmap unchanged; processing uses a single scanline buffer and checks cancellation every four rows.


## Local hair density brush

- Added a dedicated density brush for visually sparse hair areas and roots, separate from volume deformation, polishing, shine and texture.
- The brush only modifies pixels inside the existing hair segmentation mask and uses a soft feathered coverage field.
- Bright strand reflections are protected, so the tool deepens darker hair regions more strongly instead of flattening the entire hairstyle.
- Brush radius and strength are independent, with bounded local allocations, cancellation checks and preview/final-render integration.
- Long paths are compacted while preserving the final pointer position; undo/redo uses the existing bitmap history.


## Expanded selective hue families

- Selective saturation and hue shift now cover six families: warm/skin, red, green, cyan, blue and purple.
- Each family uses a soft circular hue mask; near-neutral pixels remain protected from unintended colour casts.
- Red is deliberately narrower than the warm/skin range to keep skin-tone controls usable without forcing the same adjustment onto saturated reds.
- New controls share the existing settings snapshot and preview/export pipeline; no extra model or permission is required.


## Extended background colour grading

- Background-only hue shift and contrast are now available alongside exposure, saturation and warmth.
- Both controls are weighted by the existing feathered person/background confidence mask, so the subject remains protected.
- Hue rotation is applied only when enabled, using a reusable HSV buffer; contrast is applied around middle grey with conservative limits.
- All input values are sanitized, neutral settings return the source unchanged, and the shared preview/export path remains cancellation-aware.


## Chroma-only noise reduction

- Added a separate colour-noise reduction pass alongside the existing luminance/detail noise reduction.
- The new pass averages colour-difference channels with an edge-aware 3×3 neighbourhood while retaining the centre pixel's luminance.
- This targets coloured speckles without using a broad RGB blur that would soften pores, hair strands and other fine luminance detail.
- Uses three scanline buffers, preserves alpha, checks cancellation every four rows and releases incomplete output on cancellation.
- Integrated into shared preview/export settings and the existing undo/redo snapshot.


## Composition safety hardening

- Transform and frame renderers validate bitmap state and sanitize non-finite slider values before allocating output.
- Bitmap creation catches allocation failures and returns the last valid source image rather than crashing the editor.
- Rotation and frame output remain capped at 16 megapixels; cancellation still releases partially-created bitmaps.
- Crop, rotation, reflection and frame settings remain non-destructive and part of the shared preview/export settings snapshot.


## Portrait tonal curve package

- Added an independent, bounded luminance-LUT processor with shadow lift/deepening, midtone contrast, and highlight compression/recovery.
- Integrated all three controls into the Light category and the shared preview/export renderer, so preview and saved output use the same processing stage.
- The processor preserves RGB hue by applying a common luminance ratio to channels, processes one row at a time, checks cancellation between row batches, and returns the source unchanged when settings are neutral or allocation fails.
- Visual tuning and runtime measurements on target Android devices remain required; compilation alone does not establish photographic quality.


## Hair-density mask edge refinement

- The local density brush now builds an inside-only bilinear coverage map from the low-resolution hair segmentation mask.
- The nearest category still decides whether a photo pixel is hair, so the interpolation cannot extend the edit into pixels classified as skin/background. Neighbouring mask cells only soften the edge for pixels already inside the hair category.
- A smoothstep response feathers the transition and reduces blocky segmentation boundaries while preserving bright strand highlights and the existing short-stroke/cancellation limits.
- This is a mask-boundary quality improvement, not generative hair filling. It still needs visual checks on varied hair colours, curls, fine flyaways, and backlit hair on target devices.


## Skin-brush face-mask edge refinement

- Added bilinear sampling for the soft face-protection mask used by skin smoothing, local dodge/burn, and texture recovery brushes.
- Sampling is aligned to photo pixel centres, clamps confidence to [0, 1], and treats non-finite model values as zero. This reduces hard low-resolution mask steps at cheek/jaw boundaries while keeping the effect constrained by the original confidence mask.
- The three brush processors retain bounded local regions and cancellation checks. This is a boundary-quality refinement, not a change to face detection or a claim of perfect semantic segmentation.
- Visual validation is still required around hairlines, ears, lips, jaw edges, and overlapping faces.


## Hair polish and texture mask refinement

- Hair polish and hair texture brushes now share a pixel-centre-aligned bilinear hair-category sampler with a strict nearest-category inside gate.
- The interpolated coverage feathers only pixels already classified as hair; it cannot extend the edit to pixels whose nearest segmentation category is skin/background.
- Neighbour contributions are weighted by hair coverage, and the centre blend is tapered by the same coverage. This reduces abrupt binary-mask edges while keeping the luminance-only polish and high-pass texture behaviour.
- Processing remains restricted to the brush's bounded region with cancellation checks. Visual tuning is still needed for thin flyaways, curls, dark hair against dark backgrounds, and backlit strands.


## Hair shine brush boundary refinement

- The local hair-shine brush now uses the same inside-only feathered segmentation sampler as hair polish and texture recovery.
- Shine strength is tapered by hair-mask coverage at each photo pixel, reducing abrupt transitions along the silhouette while keeping skin/background pixels excluded by the nearest-category gate.
- The brush region remains bounded and checks cancellation while building its mask. Natural highlight protection and hue-preserving proportional RGB lift are unchanged.
