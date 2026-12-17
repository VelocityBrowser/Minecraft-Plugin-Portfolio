# Keyboard dashboard experiment

Archived from the 1.2.5 source update. This is a separate reviewable Java source file, not part of the 1.1.5 Maven build.

The experiment uses a private TextDisplay UI, ItemDisplay portraits, input masks for W/S and A/D navigation, and a player session that locks movement while the dashboard is shown. Space selects a row or personal rank and Shift closes the session. It calls methods on the matching newer stats plugin using reflection, and depends on the corresponding resource pack. The full-view effect is world-space rendering, not a native client screen.

This source is preserved for technical review; it has not been retested in a live server.
