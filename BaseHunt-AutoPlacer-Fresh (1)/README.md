# BaseHunt AutoPlacer (fresh project)

Paper 1.21.11 / Java 21 plugin source. Requires WorldEdit 7.3.18 installed on the server.

## Build
GitHub Actions builds this project on every push. Download the `BaseHuntAutoPlacer` artifact from the successful Actions run.

## Install
1. Back up your world.
2. Keep WorldEdit installed.
3. Put the generated JAR in `plugins/`.
4. Put your converted `.schem` files in `plugins/WorldEdit/schematics/`.
5. Restart the server.
6. Run `/stashgen status`, then test with `/stashgen start 3 700`.

Commands:
- `/stashgen start [count] [radius]`
- `/stashgen stop`
- `/stashgen status`

Important: this first clean version chooses random surface locations and pastes schematics. It does not yet calculate exact collision-free placement between large structures, guarantee visible entrances, or generate farms unless farm `.schem` files are supplied. Test in a backup/test world first.
