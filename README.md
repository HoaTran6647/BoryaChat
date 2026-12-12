# MimiChat Ultimate 2.0.0

Unified Fabric addon for Minecraft 1.21.1 / Java 21. This project merges the MimiChat task/dialogue addon with the Borya Natural memory and personality layer into one mod ID and one runtime JAR.

## Included systems

- Original MimiChat chat handling and bundled mcfriend dialogue-resource scanning (the addon reads resources exposed by the installed `mcfriend` mod).
- WheelAsk/WheelPick integration for the existing Russian action IDs.
- Server-authoritative village/mineshaft/exploration navigation.
- Server-side FOLLOW and WORK task-priority sessions.
- A mixin that temporarily suppresses mcfriend's `Shelter.tick` during rain while Borya has an explicit FOLLOW, GUIDE, or WORK session. This lets explicit player commands outrank autonomous rain sheltering without disabling the rest of Borya's AI.
- Persistent memory, relationship, mood, adventure and biome/day journal, natural Vietnamese dialogue, and autonomous remarks.
- A single chat-event pipeline: Natural dialogue is evaluated first, then unhandled messages are passed directly to MimiChat command/lore handling; no inter-mod phase ordering is needed.
- Duplicate suppression for consecutive/recent identical memories and safer recall behavior when no matching memory exists.

## Build on GitHub Actions

1. Create a new GitHub repository named `MimiChat-Ultimate`.
2. Upload the **contents** of this ZIP to the repository root (not the enclosing folder).
3. Commit and push to `main` or `master`, or run **Actions → Build MimiChat Ultimate → Run workflow**.
4. Download the `MimiChat-Ultimate-2.0.0` artifact. It contains `mimichat-ultimate-2.0.0.jar`.

The workflow uses Java 21 and Gradle 8.11.1. Google Maven Central mirror is first in both `build.gradle` and `settings.gradle`:

`https://maven-central.storage-download.googleapis.com/maven2/`

## Runtime requirements

- Minecraft 1.21.1
- Fabric Loader 0.17.2 or newer
- Fabric API for 1.21.1
- mcfriend 1.5.1 or newer (the original Borya mod)

Install only this new addon JAR alongside the required mcfriend and Fabric API JARs. Remove the old `mimi-chat-addon` and `mimichat-natural` JARs to avoid duplicate chat listeners and duplicate mod IDs.

## Important behavior notes

- The new task controller owns FOLLOW/GUIDE/WORK priority on the server. FOLLOW reissues Navigation requests periodically; GUIDE keeps the existing staged route behavior.
- The rain override is deliberately narrow: it cancels only mcfriend's `Shelter.tick` while it is raining and an explicit player task is active. It does not globally disable Borya's AI. The mixin targets the `net.donila.friend.task.Shelter.tick` method present in the supplied mcfriend 1.5.1 JAR; test against the exact mcfriend build installed in-game.
- Existing WheelPick task execution remains delegated to mcfriend. The WORK priority lease lasts up to 120 seconds, then expires automatically if no new explicit task is issued.
- No mcfriend binary is bundled in this project; it remains a required dependency installed separately.

## Data

Memory is stored locally in `config/mimichat-borya-memory.json`. Back up this file before changing mod versions or moving worlds.
