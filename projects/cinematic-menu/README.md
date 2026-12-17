# Convergence Menu

**Snapshot:** 0.2.6-beta · Java · Paper API · Maven

A custom lobby interface displayed in the Minecraft world instead of relying solely on an inventory menu. The Java implementation creates a cinematic camera session; Bedrock players use native forms through optional Geyser/Floodgate integration.

## Features

- Per-player menu sessions with camera positioning, interaction and state recovery.
- Configurable entries for returning to gameplay, opening guides and navigating external links.
- Resource-pack readiness checks and join-time opening logic.
- Native link dialogs with an HTTPS-only URL check and a separate Bedrock form path.
- Session cleanup and player-state restoration when closing the menu.

## Explore the code

- [ConvergenceMenu.java](src/main/java/org/convergence/menu/ConvergenceMenu.java) — session state, camera, display entities, event handlers and command routing.
- [BedrockForms.java](src/main/java/org/convergence/menu/BedrockForms.java) — optional edition detection and native forms.
- [MenuLinks.java](src/main/java/org/convergence/menu/MenuLinks.java) — URL validation, Java dialogs and fallback behavior.
- [config.yml](src/main/resources/config.yml) — sample camera, entry and graphics settings.

## Review and build

The original Maven descriptor specifies Java 25 and Paper API 26.3.build.258-stable. With the matching JDK, Maven and API artifact installed or available, the intended build command is `mvn clean package`. The primary command is `/cmenu`, including administrator configuration actions. Use a staging server with the matching Java graphics pack and, if testing Bedrock, compatible Geyser/Floodgate. The pack is not supplied here; the graphical path will not operate fully without it.

Server-specific store and Discord URLs are replaced with example.com placeholders. The original archive was patched and compiled against local API signatures; a complete build or live-client test of this portfolio snapshot has not been verified.
