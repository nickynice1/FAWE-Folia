# FastAsyncWorldEdit for Folia — 1.21.11

**A working Folia port of [FastAsyncWorldEdit](https://github.com/IntellectualSites/FastAsyncWorldEdit), kept current with upstream.**

FAWE has no official Folia build, and upstream WorldEdit's Folia-capable releases are compiled for
Java 25. This fork closes that gap: it tracks **FAWE 2.15.3**, runs on **Folia 1.21.11 with Java 21**,
and adds **no extra dependencies**.

> This is an *addition* to IntellectualSites' work, not a rebrand. Licence (GPL-3.0), copyright
> notices, package names and the command set are unchanged. Every edit is bracketed in the source
> with `//FAWE-Folia start` … `//FAWE-Folia end`, so the diff against upstream stays reviewable.

| | |
|---|---|
| Upstream base | FastAsyncWorldEdit **2.15.3** |
| Target | **Folia 1.21.11**, Java 21 |
| Adapter | `adapter-1_21_11` (native, no NMS reflection hacks) |
| Still runs on Paper? | **Yes.** Every Folia branch is behind `Fawe.isFoliaServer()`; without Folia the behaviour is identical to upstream. |
| Extra dependencies | **None** (no FoliaLib — see below) |

## Why no FoliaLib

The entire Folia scheduler API has been part of the **Paper API** since 1.20.1 — the very API FAWE
already compiles against: `Bukkit.getRegionScheduler()`, `getGlobalRegionScheduler()`,
`getAsyncScheduler()`, `Entity#getScheduler()`, `Bukkit.isOwnedByCurrentRegion(...)`. That removes a
third-party library, its shadow relocation, and any doubt about whether it calls `run` or `execute`
internally.

**Verified against Folia 1.21.11 bytecode:** neither `RegionScheduler#run` nor `#execute` ever runs
inline — not even when the calling thread already owns the target region. Both enqueue via
`RegionizedTaskQueue#queueTickTaskQueue`. A `join()` on such a task from the owning thread is a
**guaranteed** deadlock. Every blocking call in this fork therefore checks ownership *first* and runs
directly in that case, with a hard timeout as a backstop.

## FAWE stays asynchronous

That was the design constraint, not an afterthought. The write path stays on the FAWE pools
(`Fork Join Pool Primary/Secondary`, `QueueHandler Blocking Executor`); brushes and tools remain
async (`PlatformManager` is deliberately untouched). Only calls that Folia guards with a
`TickThread` check — chunk tickets, chunk packets, entities, block entities, teleports, inventories,
world generation — are scheduled onto the **owning region**.

Measured on a live server: 3,542,941 blocks in ~45 s, with the FAWE pools accumulating 494 ms CPU
during the edit versus ≈0 ms over a 60 s idle period.

## Tested on a live Folia server

* Single block, 18,491 blocks, and 3.5 M blocks — each with a working `//undo`
* `//copy -e` / `//paste -e`, `//remove all`, schematic save/load, spheres, cylinders, walls,
  hollow, brushes, `//stack`, `//expand`, `//replace`
* Pet safety at four widely separated locations: `//butcher -a` kills a plain pig while a **tamed**
  wolf and a **name-tagged** sheep survive; `//butcher -a -p -t` then kills both
* WorldGuard integration: FAWE selection → `/rg define` → `info` / `flag` / `list` / `remove`
* No `TickThread` violations and no watchdog stalls in the server log

## Known limitations — please read before deploying

| Area | State |
|---|---|
| `//regen` | **Not supported.** Fails with a clear message instead of hanging. Regeneration builds a temporary `ServerLevel`, removes it from the world list and ticks its chunk source directly; on Folia such a world has no regionised state, and `MinecraftServer#initWorld` may only run on the global region. |
| `lighting.async: false` | Ignored on Folia — there is no single main thread to fall back to. |
| Starlight relight across region borders | Tickets are set and cleared per region, but the relight call itself spans regions from a FAWE thread, exactly as on Paper. Not conclusively proven safe. |
| Chunk section swapping | Unchanged from upstream: FAWE swaps `LevelChunkSection` objects from a worker thread and bypasses the `ThreadingDetector`. This is not a Folia regression — the number of threads competing per chunk does not increase — but a fully regionised write queue was out of scope. |
| Adapters 1.21.4 / 1.21.5 / 1.21.6 | Not buildable in our environment (paperweight `codebook` cannot read Java 25 class files). This also affects unmodified upstream 2.15.3, so it is not a fork regression. Use `-PfaweAdapters=…` to narrow the list. |
| Multiplayer concurrency | Not stress-tested with many simultaneous editors. |

## Install

Drop the jar into `plugins/`. It replaces FastAsyncWorldEdit — do not run both, and do not run it
alongside a separate WorldEdit, since it provides `WorldEdit`.

## Build

```bash
export JAVA_HOME=/path/to/jdk-25                 # build tool only
./gradlew build -x test                          # all adapters (upstream default)
./gradlew build -x test -PfaweAdapters=1_21_11   # just the Folia target
```

Output is **Java 21 bytecode** (`sourceCompatibility = "21"`) — JDK 25 is required only to compile.
The plugin lands in `worldedit-bukkit/build/libs/`.

## Diagnostics

`-Dfawe.folia.debugEntities=true` logs what FAWE read per entity on its region (type, tamed, tagged,
name, thread). Useful when `//butcher` hits unexpected animals — usually another plugin (a mob
stacker, typically) has stripped the custom name.

## Credits and licence

All credit for FastAsyncWorldEdit goes to [IntellectualSites](https://github.com/IntellectualSites)
and the WorldEdit authors. This fork only adds Folia compatibility and is distributed under the same
**GPL-3.0** licence. Upstream's own README is preserved as
[`README-upstream.md`](README-upstream.md); the detailed porting notes (in German) are in
[`FOLIA.md`](FOLIA.md).

Bug reports about *Folia behaviour* belong here. Anything else belongs
[upstream](https://github.com/IntellectualSites/FastAsyncWorldEdit) — please do not burden their
issue tracker with problems caused by this fork.
