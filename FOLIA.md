# FastAsyncWorldEdit — Folia-Fork

Dieser Fork bringt FastAsyncWorldEdit auf **Folia**. Er ist eine Ergänzung zum Original von
IntellectualSites, keine Umetikettierung: Lizenz (GPL-3.0), Urheberhinweise, Paketnamen und
Befehlssatz bleiben unverändert. Alle eigenen Eingriffe sind im Quelltext mit
`//FAWE-Folia start` … `//FAWE-Folia end` markiert.

| | |
|---|---|
| **Upstream-Stand** | FastAsyncWorldEdit **2.15.3** (`17044229e`), Fork-Basis `9d34163e1` vom 05.08.2026 |
| **Zielplattform** | Folia 1.21.11, Java 21 |
| **Geladener Adapter** | `adapter-1_21_11` (nativ, `v1_21_11`) |
| **Läuft weiterhin auf Paper?** | Ja — alle Folia-Zweige hängen an `Fawe.isFoliaServer()`; ohne Folia ist das Verhalten identisch mit Upstream. |
| **Zusatz-Abhängigkeiten** | **keine** |

---

## 1. Warum keine FoliaLib

Die komplette Folia-Scheduler-API ist seit 1.20.1 Bestandteil der **Paper-API**, gegen die FAWE
ohnehin übersetzt: `Bukkit.getRegionScheduler()`, `Bukkit.getGlobalRegionScheduler()`,
`Bukkit.getAsyncScheduler()`, `Entity#getScheduler()` und `Bukkit.isOwnedByCurrentRegion(...)`.
Auf reinem Paper sind diese Schnittstellen mit Haupt-Thread-Semantik implementiert. Damit entfallen
eine Fremdbibliothek, deren Shadow-Relocation und die Unsicherheit, ob sie intern `run` oder
`execute` benutzt.

**Am Bytecode von Folia 1.21.11 verifiziert:** Weder `RegionScheduler#execute` noch
`RegionScheduler#run` führen sofort aus, wenn der aufrufende Thread die Zielregion bereits besitzt —
beide reihen über `RegionizedTaskQueue#queueTickTaskQueue` ein. Ein `join()`/`get()` auf ein so
eingeplantes Ergebnis ist vom Besitzer-Thread aus ein **garantierter** Deadlock. Deshalb prüft
`com.fastasyncworldedit.bukkit.folia.Folia` bei jedem blockierenden Aufruf **zuerst** den Besitz und
führt in dem Fall direkt aus; jede Wartezeit hat zusätzlich eine harte Obergrenze von 30 Sekunden.

## 2. Thread-Strategie

> **FAWE bleibt asynchron.** Der Schreibpfad wird nicht auf Region-Threads gezwungen.

* FAWEs Rechen- und Schreibpfad (`Fork Join Pool Primary/Secondary`, `QueueHandler Blocking
  Executor`) bleibt unverändert auf den FAWE-Pools. Brushes und Werkzeuge laufen weiterhin async
  (`PlatformManager` ist bewusst **nicht** angefasst).
* Alles, was Folia mit einer `TickThread`-Prüfung schützt — Chunk-Tickets, Chunk-Pakete,
  Entitäten, Block-Entitäten, Teleports, Inventare, Weltgenerierung — wird auf die **besitzende
  Region** eingeplant, nicht auf „irgendeinen Tick-Thread".
* `Fawe.isMainThread()` bedeutet auf Folia „**Global-Region-Thread**". Genau dort tickt FAWEs
  `QueueHandler`; die `syncTasks`-Warteschlange behält damit eine reale, definierte Bedeutung.
* Die Nacharbeiten eines Chunk-Schreibvorgangs (Beacon-Events, Entitäts-Spawns/-Entfernungen,
  Block-Entity-NBT, `setLightCorrect`) laufen über **eine** Stelle —
  `AbstractBukkitGetBlocks#handleCallFinalizer` — und werden dort regionsgenau und **ohne
  Blockieren** des FAWE-Workers eingeplant.

## 3. Was der Fork ändert

### Neu

| Datei | Zweck |
|---|---|
| `worldedit-bukkit/.../folia/Folia.java` | Regions-/Entitäts-/Global-Scheduling mit Besitzprüfung und Zeitgrenze |
| `worldedit-bukkit/.../folia/FoliaEntities.java` | chunkweise, regionsgenaue Entitäts-Aufzählung inkl. Momentaufnahme der regionsgebundenen Eigenschaften |
| `worldedit-bukkit/.../folia/FoliaEntityState.java` | ebendiese Momentaufnahme (`isTamed`, `isTagged`) |
| `worldedit-bukkit/.../folia/FoliaTicks.java` | Ersatz für das auf Folia entfernte `MinecraftServer.currentTick` |
| `adapter-1_21_11/.../FoliaCapturedStates.java` | Zugriff auf Folias regionalisierte Capture-Schalter (`//tree`, `//feature`, `//structure`) |

### Geändert (Auswahl)

* **`Fawe`** — `isFoliaServer()`, `enableFoliaMode(...)`, Folia-Semantik für `isMainThread()`.
* **`TaskManager`** — neue Methoden `syncAt(world, x, z, …)` / `taskAt(world, x, z, …)`.
  `sync(...)` wurde **nicht** stillschweigend umgedeutet.
* **`BukkitTaskManager`** — Global-/Async-Scheduler statt `BukkitScheduler`, mit **echter
  Task-ID-Verwaltung**, damit `cancel(int)` funktioniert.
* **`BukkitServerInterface#schedule`** — liefert eine echte, kündbare ID (kein „`return 0`", das
  `AbstractWorld#queueBlockBreakEffect` eine wachsende `effectQueue` beschert).
* **`BukkitWorld`** — `getEntities`, `getEntities(Region)`, `removeEntities`,
  `clearContainerBlockContents`, `playEffect`, `playBlockBreakEffect`.
* **`BukkitEntity`** — `remove()` wartet das Ergebnis auf der Entitäts-Region ab; `setLocation`
  über `teleportAsync`.
* **`BukkitPlayer`** — `trySetPosition`, `setLocation`, `giveItem`.
* **`BukkitEntityProperties`** — `isTamed`/`isTagged` aus der Momentaufnahme, sonst regionsgenau
  nachgefragt. **Nicht** der `return false`-Stub des Fremd-Forks.
* **`adapter-1_21_11`** — Tick-Zähler, `addTicket`, `sendChunk`, `ensureLoaded`,
  `PaperweightFaweWorldNativeAccess` (Schreib- und Flush-Pfad), Entitäts-NBT,
  `generateFeature`/`generateStructure`/`generateTree`, Starlight-Tickets.

## 4. Einschränkungen auf Folia

| Funktion | Zustand |
|---|---|
| **`//regen`** | **Nicht unterstützt.** Bricht mit klarer Meldung ab. Die Regeneration legt eine temporäre `ServerLevel`-Instanz an, nimmt sie aus der Weltenliste und tickt deren Chunk-Source selbst — auf Folia fehlt einer so erzeugten Welt der regionalisierte Zustand, und `MinecraftServer#initWorld` darf nur aus der Global-Region laufen. Eine ehrliche Fehlermeldung ist besser als eine Hängefalle. |
| **`lighting.async: false`** | Wird auf Folia ignoriert; es bleibt beim asynchronen Pfad. Ein „Haupt-Thread", auf den man ausweichen könnte, existiert nicht. |
| **Starlight-Relight über Regionsgrenzen** | Die Tickets werden regionsgenau gesetzt und entfernt, der Relight-Aufruf selbst (`starlight$serverRelightChunks`) läuft wie auf Paper vom FAWE-Thread aus über mehrere Regionen. Nicht abschließend abgesichert. |
| **Sektionsaustausch im Schreibpfad** | Unverändert wie auf Paper: FAWE tauscht `LevelChunkSection`-Objekte aus einem Worker-Thread aus und hebelt dafür den `ThreadingDetector` aus. Das ist keine Folia-Neuerung — auf Paper geschieht es gegen den einen Server-Thread, auf Folia gegen den einen Region-Thread, der den Chunk besitzt. Die Anzahl konkurrierender Threads pro Chunk steigt dadurch nicht. Eine vollständige Absicherung würde eine regionsgebündelte Queue erfordern und ist bewusst nicht Teil dieses Ports. |
| **Adapter 1.21.4 / 1.21.5 / 1.21.6** | In dieser Bauumgebung nicht baubar (paperweight-`codebook` kann keine Java-25-Klassendateien lesen). Mit `-PfaweAdapters=…` lässt sich die Adapterliste einschränken; die Vorgabe entspricht dem Upstream. |

## 5. Diagnose

`-Dfawe.folia.debugEntities=true` protokolliert, was FAWE je Entität auf deren Region gelesen hat
(Typ, `tamed`, `tagged`, Name, Thread). Nützlich, wenn `//butcher` unerwartete Tiere trifft —
im Regelfall liegt es dann daran, dass ein anderes Plugin (z. B. ein Mob-Stacker) den
benutzerdefinierten Namen entfernt hat.

## 6. Bauen

```bash
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64
./gradlew build -x test                       # alle Adapter (Upstream-Vorgabe)
./gradlew build -x test -PfaweAdapters=1_21_11 # nur der Folia-Zieladapter
```

Die Ausgabe ist Java-21-Bytecode (`sourceCompatibility = "21"`); JDK 25 ist reines Bauwerkzeug.
Das fertige Plugin liegt unter `worldedit-bukkit/build/libs/`.
