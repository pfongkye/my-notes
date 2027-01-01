# Skill tree renderer: how to measure the Galaxy S23 acceptance check

Status: not measured. Only a real device can answer R36.3 (smooth scrolling and rotation with 200 nodes on a Galaxy S23). No frame rate figure exists yet.

## Setup
1. Install a debug build that shows `LearnTreeDemoScreen` (package `dev.pfongkye.ideas.learn.tree.ui`). The default sample is `SampleTrees.generate(200)`, exactly 200 nodes. The screen is not wired into the app yet, so use a temporary debug entry.
2. Make sure the system animation scale is not 0 (reduced motion skips the fly-in and would hide the cost).
3. Keep the phone on the charger at normal temperature, battery saver off, and run a release-like build (`isMinifyEnabled` as in release) if possible. Debug builds are slower and only give an upper bound.

## Measurements
- Frame timing: `adb shell dumpsys gfxinfo dev.pfongkye.ideas reset`, perform the gesture, then `adb shell dumpsys gfxinfo dev.pfongkye.ideas framestats`. Report the 50th, 90th and 99th percentile frame time and the share of janky frames.
- Or use Android Studio Profiler (System Trace) or Perfetto with the "frametimeline" data source, and look at the Compose draw slice of `DomainMapView`.
- Developer options > "Profile HWUI rendering" as a quick visual check.

## Scenarios (each 20 s, 3 repetitions)
1. Map view: continuous one-finger drag rotating the map in circles.
2. Map view: two-finger pinch zoom in and out, and two-finger pan.
3. Map view: tap a domain, watch the fly-in (700 ms) and the wheel appearing.
4. Wheel view: tap a sector with children repeatedly, then back, on the 3 ring wheel.
5. List view: fast fling scroll through the 200 rows.

## Pass criteria (proposal, to confirm with the owner)
- 90th percentile frame time under 11 ms on a 90 Hz setting (or under 16.6 ms at 60 Hz) and fewer than 5 percent janky frames in scenarios 1 to 3.
- If the check fails, open the Filament or SceneView task (learn.md section 2). The tree data and `TreeNavState` stay the same.

## What the code does to keep the draw loop cheap
- `MapLayout` (world positions) and `SunburstLayout` (angles, radii) are computed once per tree.
- `ProjectedScene` reuses float arrays each frame. The depth order is kept between frames and re-sorted by insertion sort (near linear for small camera moves).
- Orb shading uses one cached radial gradient per palette colour, drawn through a canvas translate and scale. The XP ring strokes are cached.
- Wheel sector paths, strokes and labels are built once per (layout, size) and only drawn per frame. Animation runs in `graphicsLayer`, so it does not recompose.
- Camera state is read only in the draw phase, so dragging redraws without recomposing.
