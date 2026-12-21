# Interactive face-warp preview: implementation decision

Status: proposed architecture; no GPU renderer is implemented by this document.
Baseline: Android API 26+, arm64-v8a, current CPU bitmap renderer remains authoritative.

## Problem

The editor currently creates reduced-resolution brush previews on a background CPU dispatcher. The preview is capped at a 720 px longest edge, and the final stroke is recomputed against the full-resolution bitmap after pointer release. This bounds preview work but does not guarantee low latency on every target device. The app must not advertise GPU acceleration or a frame-rate target until a renderer is implemented and measured on the Xiaomi Pad 8 and Redmi Note 14.

## Decision

Prototype an optional OpenGL ES 2.0 fragment-shader preview behind the existing brush-preview interface. Keep the current CPU implementation as the fallback and keep full-resolution export/commit on the existing deterministic CPU path initially.

The shader should sample the source photo through a displacement field generated from the current stroke. The field is updated from the latest coalesced pointer path, not by rerunning face detection or segmentation. A compact protection-mask texture limits face/brush edits to the selected face region where applicable. Use linear texture filtering and clamp sampling at image boundaries. The preview remains capped at 720 px on its longest edge.

## Integration boundaries

- Add a renderer abstraction with explicit initialize, updateSource, updateStroke, render, and release lifecycle methods.
- Own the EGL context, GL program, textures, and framebuffer on one dedicated GL thread. Never call GLES from Compose recomposition or the UI thread.
- Treat the source bitmap and mask as immutable inputs for a render request. Tag requests with photo and stroke sequence IDs; discard stale results exactly as the current CPU preview does.
- Release textures, framebuffer objects, and EGL resources when the editor leaves composition or the GL surface is lost. Recreate resources after context loss.
- Keep the current CPU preview available when EGL initialization, shader compilation, texture upload, or rendering fails.
- Do not change the final full-resolution stroke, undo/redo, or export semantics as part of the first GPU-preview milestone.

## Why not RenderEffect or RenderScript

RenderEffect is useful for supported image effects such as blur and color filters, but it is not a general arbitrary displacement-warp API for this face/liquify operation. RenderScript is deprecated and is not a suitable new dependency. A fragment shader is the smallest broadly available Android graphics path for sampling a source texture with a custom displacement map.

## Milestones and acceptance tests

1. Renderer spike: draw an unchanged photo through an EGL pbuffer/offscreen framebuffer and verify correct orientation, alpha handling, and teardown.
2. Single-point warp: match the existing CPU liquify falloff for a fixed synthetic bitmap and fixed stroke; compare pixel output with a documented tolerance.
3. Continuous stroke: upload/update a bounded displacement field and verify that stale requests cannot replace the newest preview.
4. Mask protection: verify pixels outside the selected face/protection mask remain unchanged within the interpolation tolerance.
5. Fallback: force shader compile and EGL initialization failures; the CPU preview must remain usable and no bitmap may be leaked.
6. Device profiling: measure pointer-to-visible-preview latency, dropped frames, peak memory, and thermal behavior on the actual target devices. Test at least 720 px preview and large source photos.
7. Decision gate: only after visual and performance checks pass should the GPU preview become the default. Keep CPU full-resolution commit until a separate parity review passes.

## Explicit non-goals

- This does not implement hairstyle generation.
- This does not move full-resolution export to the GPU.
- This does not claim 60 FPS, lower latency, or visual parity before measurement.
- This does not remove the CPU fallback or add a mandatory cloud service.
