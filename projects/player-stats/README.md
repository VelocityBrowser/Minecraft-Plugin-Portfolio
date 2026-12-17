# Convergence Stats

**Base snapshot:** 1.1.5 · **Experimental overlay snapshot:** 1.2.5 · Java · Paper API · Maven

A player statistics and leaderboard dashboard combining vanilla Minecraft statistics with the server's existing Vault economy. The original menu uses inventory interfaces and optional native Bedrock forms. A later experimental Java overlay moves navigation into a world-space display.

## Features

- Personal balance, kills, deaths, playtime, mob kills and ranking information.
- Incremental offline-player scans using configurable batch sizes and refresh windows.
- Cached category rankings and player rank calculation.
- Vault economy integration without modifying player balances.
- Optional Geyser/Floodgate native forms with inventory fallback.
- Experimental keyboard navigation, private display entities and player portraits.

## Explore the code

- [ConvergenceStats.java](src/main/java/org/convergence/stats/ConvergenceStats.java) — data snapshots, scheduled leaderboard updates, command routing and menus.
- [config.yml](src/main/resources/config.yml) — scan settings and display options.
- [KeyboardDashboard.java](experiments/keyboard-dashboard/KeyboardDashboard.java) — later experimental overlay, kept separate because the archived update depends on a newer compiled base.

## Review and build

The base source has its original Maven descriptor targeting Java 25, Paper API 26.3.build.273-stable and VaultAPI 1.7. With matching dependencies available, the intended command is `mvn clean package`. The plugin exposes `/cstats` and `/ctop`. For testing the base without resource-pack assets, disable custom icons, background and Bedrock custom images in the configuration. The optional third-party avatar fetch is disabled in this showcase config.

The base and overlay are different archive versions, not a merged or production-ready build. The overlay is an architectural code sample and requires the matching newer base and assets to run. Neither a complete Maven build nor live compatibility testing was verified for this portfolio.
