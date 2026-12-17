# Convergence Cosmetics

**Snapshot:** 0.1.16-beta · Java · Paper API · Maven

A custom wardrobe for previewing and equipping cosmetic items supplied through Nexo. The project separates model fitting and rotation prediction from the interactive wardrobe code.

## Features

- Camera-based wardrobe with mouse navigation, categories and selection.
- Configurable head, chest, leg and foot cosmetics with per-entry permissions.
- Nexo item integration and player-specific outfit persistence.
- Model fitting with neck-relative pitch rotation and per-model offsets.
- Cleanup on disconnect, death, teleport and other session-ending events.

## Explore the code

- [ConvergenceCosmetics.java](src/org/convergence/cosmetics/ConvergenceCosmetics.java) — catalogue, wardrobe sessions, UI interaction and outfit state.
- [HeadEquipment.java](src/org/convergence/cosmetics/HeadEquipment.java) — cosmetic attachment, display synchronisation and preview fitting.
- [ModelFit.java](src/org/convergence/cosmetics/ModelFit.java) — local coordinate transformations and model anchor calculations.
- [TurnPrediction.java](src/org/convergence/cosmetics/TurnPrediction.java) — rotation sampling and prediction.
- [Test sources](tests/) — deterministic checks of model anchors, rotation and prediction.

## Review and build

The original Maven descriptor specifies Java 25 and Paper API 26.3.build.273-stable. Intended build: `mvn clean package`. Commands: `/cosmetics` or `/ccosmetics`. The sample catalogue contains disabled entries; configure your own licensed Nexo models and required resource pack before enabling them. No third-party model assets are included.

With an installed JDK, run the existing pure-Java tests independently of Paper:

```sh
mkdir -p target/test-classes
javac -d target/test-classes src/org/convergence/cosmetics/{ModelFit,TurnPrediction}.java tests/*.java
java -cp target/test-classes org.convergence.cosmetics.ModelFitTest
java -cp target/test-classes org.convergence.cosmetics.TurnTest
```

Those test sources are included from the archive; they have not been rerun for this portfolio because the preparation environment has no Java compiler. The original snapshot was compiled with API fixtures, not independently tested against a live Paper/Nexo server. Visual positioning may need calibration.
