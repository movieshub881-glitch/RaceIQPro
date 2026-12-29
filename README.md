# RaceIQ Pro

Android (Jetpack Compose + Material 3) racing analytics and Monte Carlo prediction engine for **Chamet Race**, featuring offline Screenshot OCR auto-reading and online self-learning.

## Features

- **Offline Screenshot AI Reader (`ChametScreenshotParser` + ML Kit):**
  - Pick any Chamet Race pre-race screenshot from the gallery or share directly from Chamet (`Share → RaceIQ Pro`).
  - Automatically extracts the revealed track (`Expressway`, `Highway`, `Dirt`, `Bumpy`, `Desert`, `Potholes`), slot position (`Left / Middle / Right`), all 3 vehicles, live/base odds (`live/base`), and diamond pool amounts, then runs prediction immediately.
- **Chamet 3-Slot Monte Carlo Engine (`RaceIQEngine`):**
  - Calibrated from real Chamet Race gameplay: models **1 known segment (10%–30%) + 2 independent `???` segments (70%–90%)** using verified **Harmonic distance-time physics** and the 6×9 vehicle speed matrix.
  - Calculates Win Probability %, Market Edge %, and Expected Value (`EV = WinProb × LiveOdds`) with `HIGH_CONFIDENCE`, `UPSET_ALERT`, and `SKIP` verdicts.
- **Online Self-Learning & Persistence:**
  - Records both hidden segments and race outcomes after each round to learn hidden-track transitions and tune `speedWeight` / `oddsWeight` via Jetpack DataStore (`EnginePreferencesRepository`).
- **3-Tab Material 3 Compose UI:**
  - **Predict:** Screenshot AI picker, Chamet 3-slot & Custom % modes, vehicle/odds/pool inputs, EV callouts, and 1-tap post-race training.
  - **Speed Matrix:** Full 6×9 vehicle speed reference across all track types.
  - **Learning:** Adaptive weight balance, accuracy stats, learned hidden-track patterns, and race history.

## Build & Test

```bash
./gradlew testDebugUnitTest assembleDebug
```
