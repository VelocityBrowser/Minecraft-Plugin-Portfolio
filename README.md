# Minecraft Plugin Portfolio

**Harrison · ThroatTheGoat** | Minecraft development & server systems

A selection of three Java plugin projects developed and iterated for Minecraft server experiences. Each project has its own source tree, configuration, engineering notes and commands so a reviewer can examine it independently.

| Project | What it does | Browse |
| --- | --- | --- |
| **Convergence Menu** | Cinematic, interactive server lobby menu with Java camera sessions and Bedrock form routing | [Source & overview](projects/cinematic-menu/) |
| **Convergence Cosmetics** | A configurable wardrobe with model previews, equipment fitting and player-specific state | [Source & overview](projects/cosmetics/) |
| **Convergence Stats** | Vault-backed player statistics, incremental leaderboards and an experimental keyboard dashboard | [Source & overview](projects/player-stats/) |

## Gameplay videos

Actual in-game recordings from Convergence SMP:

| Demonstration | Video | Duration |
| --- | --- | --- |
| Convergence Cosmetics | [View or download MP4](demos/cosmetics-demo.mp4) | 0:29 |
| Convergence Stats | [View or download MP4](demos/stats-demo.mp4) | 0:22 |
| Convergence Pets (bonus showcase) | [View or download MP4](demos/pets-demo.mp4) | 0:50 |

Open the [video showcase](demos/README.md) to see all recordings. If GitHub does not provide inline playback, select **View raw** or download the MP4. The Pets video is a bonus demonstration; its source is not included in this repository.

## Technical areas

- Java, Maven, Paper/Bukkit event handling and scheduled tasks
- Text and item display entities, interactive interfaces and session lifecycle management
- Configuration, permission checks, optional plugin integrations and failure handling
- Vault economy, Nexo cosmetic items and Geyser/Floodgate compatibility

## About this collection

These are development snapshots from real server projects, not three new production releases. The work was developed with AI-assisted implementation and iterative configuration, testing and feedback. The portfolio preserves code from the original project archives, with client-specific links, deployment settings and resource-pack assets omitted or replaced by examples. Relevant build descriptors and existing test sources are included. No claim is made that every line was written without assistance or that these builds have been independently verified on a live server.

The snapshots target the Paper API and Java versions declared in their original Maven descriptors. Matching server dependencies and, for graphical interfaces, appropriate resource packs are needed for full runtime behaviour; no JAR or third-party assets are distributed here. The newer Stats keyboard overlay is a separate experimental source snapshot, not a complete standalone release.

For review or commission enquiries: Discord **throatthegoat**.

