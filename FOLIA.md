# FastAsyncWorldEdit — Folia-Fork

Dieser Fork bringt FastAsyncWorldEdit auf **Folia**. Er ist eine Ergänzung zum Original von
IntellectualSites, keine Umetikettierung: Lizenz (GPL-3.0), Urheberhinweise, Paketnamen und
Befehlssatz bleiben unverändert. Alle eigenen Eingriffe sind im Quelltext mit
`//FAWE-Folia start` … `//FAWE-Folia end` markiert.

| | |
|---|---|
| **Upstream-Stand** | FastAsyncWorldEdit **2.16.3** (Tag `2.16.3`, `44adc13e9`), Branch `folia-2.16.3`; Vorgänger: `folia-2.16` (2.16.2), 2.15.x-Fork auf Branch `folia` (Basis `9d34163e1`) |
| **Eigene Kennung** | `2.16.3-folia3` (Datei `FastAsyncWorldEdit-Folia-2.16.3-folia3.jar`; folia1 wartete im Schreibpfad unbegrenzt auf die Region und verklemmte mit RegionMarket, folia2 entfernte wieder im FAWE-Thread und hatte den Wettlauf aus #3714; Vorgänger `2.16.2-folia2`) |
| **Zielplattform** | Folia 26.2 und Folia 26.3 (eine Jar für beide), Java 25 |
| **Geladener Adapter** | `adapter-26.2` (`v26_2`) bzw. `adapter-26.3` (`v26_3`), FAWE wählt selbst nach Serverversion |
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

**Am Bytecode von Folia 1.21.11 verifiziert, für 26.3 erneut geprüft (Folia 26.3-26):** Weder `RegionScheduler#execute` noch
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
| `adapter-26.2|26.3/.../FoliaCapturedStates.java` | Zugriff auf Folias regionalisierte Capture-Schalter (`//tree`, `//feature`, `//structure`) |
| `adapter-26.2|26.3/.../FoliaBlockEntityAccess.java` | Block-Entity-Lesen von fremden Threads: `LevelChunk#getBlockEntity` liest auf Folia `getCurrentWorldData()`, das außerhalb des besitzenden Region-Threads `null` ist (NPE beim //copy). Liest dann direkt aus der Block-Entity-Map, ohne Erzeugung. Früher als Bytecode-Nachbesserung „fix1“ in der Jar, jetzt Quelltext. |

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
* **`FastSchematicReaderV3`** — Upstream-Fehler behoben: Eine Sponge-v3-Schematic mit `Offset` (0,0,0) und
  gesetzter `Metadata > WorldEdit > Origin` wurde bei (0,0,0) statt an ihrer Origin eingelesen. FAWE schreibt genau
  solche Dateien, wenn beim Kopieren die Origin die Minimalecke ist (PlanetSMPRegionMarket `createSchematic`,
  `/arm updateschematic`, Backups). `/arm restore` hat den Laden dann in der Welt bei 0,0,0 eingefügt. Jetzt wie im
  WorldEdit-Referenzleser `SpongeSchematicV3Reader`: Minimalecke = Offset + Origin.
* **`FaweVersion`** — die Kennung `2.16.3-folia3` hat keine numerische Build-Nummer; Upstream würde beim Start
  `ERROR Failed to parse FaweVersion` loggen. Nicht numerische Teile gelten als Build 0.
* **`PaperweightGetBlocks#internalCall`** (ab 2.16.3) — Upstream entfernt die Block-Entities eines Chunks vor dem
  Schreiben jetzt auf dem Haupt-Thread (#3714, gegen den Wettlauf mit dem Tick; auf Folia gemessen als NPE beim Bau des
  Chunk-Pakets, wenn FAWE im eigenen Thread entfernt). Der Fork macht das auf der Region des Chunks, aber mit **Wartegrenze
  250 ms** (`Folia.callAtChunkOrHere`): `call()` ist `synchronized` auf dem GET, und Plugins wie PlanetSMPRegionMarket kopieren
  synchron auf dem Region-Thread über dasselbe GET (`trim()` sperrt ebenfalls). Unbegrenztes Warten verklemmt beide bis zur
  30-s-Grenze, der Chunk wird dann nicht geschrieben (so in 2.16.3-folia1 auf dem Prüfstand passiert). Kommt die Region nicht
  rechtzeitig dran, entfernt FAWE wie bis 2.16.2 im eigenen Thread; genau einer der beiden führt aus. Chunks ohne
  Block-Entities springen gar nicht. Auf Paper unverändert wie upstream.
* **`adapter-26.2` / `adapter-26.3`** (gleiche Eingriffe in beiden; `adapter-1_21_11` ist im Quelltext gepatcht,
  wird aber nicht mehr gebaut) — Tick-Zähler, `addTicket`, `sendChunk`, `ensureLoaded`,
  `PaperweightFaweWorldNativeAccess` (Schreib- und Flush-Pfad), Entitäts-NBT,
  `generateFeature`/`generateStructure`/`generateTree`, Starlight-Tickets.

## 4. Einschränkungen auf Folia

| Funktion | Zustand |
|---|---|
| **`//regen`** | **Nicht unterstützt.** Bricht mit klarer Meldung ab. Die Regeneration legt eine temporäre `ServerLevel`-Instanz an, nimmt sie aus der Weltenliste und tickt deren Chunk-Source selbst — auf Folia fehlt einer so erzeugten Welt der regionalisierte Zustand, und `MinecraftServer#initWorld` darf nur aus der Global-Region laufen. Eine ehrliche Fehlermeldung ist besser als eine Hängefalle. |
| **`lighting.async: false`** | Wird auf Folia ignoriert; es bleibt beim asynchronen Pfad. Ein „Haupt-Thread", auf den man ausweichen könnte, existiert nicht. |
| **Starlight-Relight über Regionsgrenzen** | Die Tickets werden regionsgenau gesetzt und entfernt, der Relight-Aufruf selbst (`starlight$serverRelightChunks`) läuft wie auf Paper vom FAWE-Thread aus über mehrere Regionen. Nicht abschließend abgesichert. |
| **Sektionsaustausch im Schreibpfad** | Unverändert wie auf Paper: FAWE tauscht `LevelChunkSection`-Objekte aus einem Worker-Thread aus und hebelt dafür den `ThreadingDetector` aus. Das ist keine Folia-Neuerung — auf Paper geschieht es gegen den einen Server-Thread, auf Folia gegen den einen Region-Thread, der den Chunk besitzt. Die Anzahl konkurrierender Threads pro Chunk steigt dadurch nicht. Eine vollständige Absicherung würde eine regionsgebündelte Queue erfordern und ist bewusst nicht Teil dieses Ports. |
| **Adapter 1.21.x** | Werden für dieses Ziel nicht gebaut (`-PfaweAdapters=26.2,26.3`). |

## 5. Diagnose

`-Dfawe.folia.debugEntities=true` protokolliert, was FAWE je Entität auf deren Region gelesen hat
(Typ, `tamed`, `tagged`, Name, Thread). Nützlich, wenn `//butcher` unerwartete Tiere trifft —
im Regelfall liegt es dann daran, dass ein anderes Plugin (z. B. ein Mob-Stacker) den
benutzerdefinierten Namen entfernt hat.

## 6. Bauen

```bash
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64
# Standard (paperweight-userdev, braucht für codebook/Vineflower je ~2 GB Heap):
./gradlew :worldedit-bukkit:shadowJar -x test -PfaweAdapters=26.2,26.3
# Sparsam (auf dem Prüfstand-Rechner unter 1500M): Adapter direkt gegen den gepatchten Paper-Server übersetzen.
# Ab Minecraft 26.1 ist der Server unobfuskiert (Mojang-Namen), das Ergebnis ist bytegleich (javap-Abgleich
# gegen das offizielle Release). Server vorher mit -Dpaperclip.patchonly=true entpacken.
./gradlew :worldedit-bukkit:shadowJar -x test -PfaweAdapters=26.2,26.3 \
  -PfaweLokalerServer.26.2=/root/fawe-folia-fork/paper-server/26.2 \
  -PfaweLokalerServer.26.3=/root/fawe-folia-fork/paper-server/26.3
```

Die Ausgabe ist Java-21-Bytecode (Klassendatei-Version 65, auch die 26.x-Adapter); gebaut wird mit JDK 25, die Server laufen auf Java 25.
Das fertige Plugin liegt unter `worldedit-bukkit/build/libs/`.
