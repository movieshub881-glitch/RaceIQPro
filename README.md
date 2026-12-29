# RaceIQ Pro

Android (Jetpack Compose + Material 3) racing analytics and Monte Carlo prediction engine with online self-learning.

## Features

- **Monte Carlo Prediction Engine (`RaceIQEngine`):**
  - Simulates races across 6 known track surfaces (`Expressway`, `Highway`, `Dirt`, `Bumpy`, `Desert`, `Potholes`) and unknown (`???`) track segments using a 6×9 vehicle speed matrix.
  - Supports **Harmonic (distance-based)** and **Arithmetic** segment speed aggregation modes.
  - Blends physics simulation probabilities with market `odds` / `poolMillions` using adaptive `speedWeight` / `oddsWeight`, producing `HIGH_CONFIDENCE`, `UPSET_ALERT`, and `SKIP` verdicts plus value edge metrics.
- **Online Self-Learning & Persistence:**
  - Learns hidden-track transition frequencies and adjusts `speedWeight`/`oddsWeight` after each recorded race outcome.
  - Persists learned weights, track transitions, aggregation mode, and recent race history via Jetpack DataStore (`EnginePreferencesRepository`).
- **3-Tab Material 3 Compose UI:**
  - **Predict:** 3-car distinct selector, optional odds/pool inputs, interactive segment % builder, simulation breakdown, and 1-tap post-race outcome recording.
  - **Speed Matrix:** Full 6×9 vehicle speed reference across all track types.
  - **Learning:** Adaptive weight balance, accuracy stats, learned hidden-track patterns, and race history.

## Build & Test

```bash
./gradlew testDebugUnitTest assembleDebug
```
