/*
 * FastAsyncWorldEdit - Folia-Fork
 * Copyright (C) IntellectualSites and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.fastasyncworldedit.bukkit.folia;

import com.sk89q.worldedit.internal.util.LogManagerCompat;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.Region;
import org.apache.logging.log4j.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Tameable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Entitäts-Aufzählung auf Folia.
 *
 * <p><b>Warum das nötig ist:</b> {@code World#getEntities()} landet auf Folia in
 * {@code ServerLevel#getEntities().getAll()} und liest damit die Entitätsliste der <em>gerade
 * tickenden</em> Region. Von einem FAWE-Worker aus gerufen liefert das schlicht <b>nichts</b> —
 * gemessen auf Folia 1.21.11: zwei Schweine zwei Blöcke neben dem Spieler, {@code //butcher 10}
 * meldet „0 mobs have been killed". Je nachdem, wo man steht, kommt gelegentlich doch etwas
 * zurück; das Ergebnis ist also nicht nur leer, sondern unzuverlässig.</p>
 *
 * <p><b>Lösung:</b> Entitäten werden chunkweise über {@code Chunk#getEntities()} eingesammelt, und
 * zwar jeweils auf dem Regions-Thread, der den Chunk besitzt. Alle Chunks werden in einem Rutsch
 * eingeplant und danach <em>einmal</em> gemeinsam abgewartet — die Wartezeit ist damit ein Tick,
 * nicht ein Tick pro Chunk.</p>
 *
 * <p>Betrachtet werden nur bereits geladene Chunks. Das entspricht dem Verhalten auf Paper
 * ({@code World#getEntities()} sieht ebenfalls nur geladene Entitäten) und verhindert, dass eine
 * große Selektion über Folias Task-Warteschlange die halbe Welt nachlädt.</p>
 *
 * @since 2.15.3-folia
 */
public final class FoliaEntities {

    private static final Logger LOGGER = LogManagerCompat.getLogger();
    private static final long AWAIT_TIMEOUT_MS = 30_000L;
    private static final boolean DEBUG = Boolean.getBoolean("fawe.folia.debugEntities");

    private FoliaEntities() {
    }

    /**
     * Eine Entität samt der Eigenschaften, die nur auf ihrer Region lesbar sind.
     *
     * @since 2.15.3-folia
     */
    public record Captured(Entity entity, FoliaEntityState state) {

    }

    /**
     * Alle Entitäten in allen geladenen Chunks der Welt.
     */
    public static List<Captured> inWorld(World world) {
        return collect(world, world.getLoadedChunks());
    }

    /**
     * Alle Entitäten in den geladenen Chunks, die den Umriss der Region schneiden. Die Feinprüfung
     * (`region.contains(...)`) bleibt beim Aufrufer.
     */
    public static List<Captured> inRegion(World world, Region region) {
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();
        int minChunkX = min.x() >> 4;
        int minChunkZ = min.z() >> 4;
        int maxChunkX = max.x() >> 4;
        int maxChunkZ = max.z() >> 4;

        List<Chunk> relevant = new ArrayList<>();
        for (Chunk chunk : world.getLoadedChunks()) {
            int x = chunk.getX();
            int z = chunk.getZ();
            if (x >= minChunkX && x <= maxChunkX && z >= minChunkZ && z <= maxChunkZ) {
                relevant.add(chunk);
            }
        }
        return collect(world, relevant.toArray(new Chunk[0]));
    }

    /**
     * Liest die regionsgebundenen Eigenschaften einer Entität. Muss auf deren Region laufen.
     */
    public static FoliaEntityState capture(Entity entity) {
        boolean tamed = entity instanceof Tameable tameable && tameable.isTamed();
        boolean tagged = entity instanceof LivingEntity && entity.getCustomName() != null;
        if (DEBUG) {
            LOGGER.info("[FAWE-Folia-DEBUG] capture {} tamed={} tagged={} name={} thread={}",
                    entity.getType(), tamed, tagged, entity.getCustomName(), Thread.currentThread().getName());
        }
        return new FoliaEntityState(tamed, tagged);
    }

    private static List<Captured> captureAll(Entity[] entities) {
        List<Captured> captured = new ArrayList<>(entities.length);
        for (Entity entity : entities) {
            captured.add(new Captured(entity, capture(entity)));
        }
        return captured;
    }

    private static List<Captured> collect(World world, Chunk[] chunks) {
        if (chunks.length == 0) {
            return List.of();
        }
        List<Captured> result = new ArrayList<>();
        List<CompletableFuture<List<Captured>>> pending = new ArrayList<>(chunks.length);
        for (Chunk chunk : chunks) {
            int x = chunk.getX();
            int z = chunk.getZ();
            if (Folia.ownsChunk(world, x, z)) {
                // Bereits auf der besitzenden Region - direkt lesen, kein Umweg.
                result.addAll(captureAll(chunk.getEntities()));
                continue;
            }
            CompletableFuture<List<Captured>> future = new CompletableFuture<>();
            pending.add(future);
            Bukkit.getRegionScheduler().execute(Folia.plugin(), world, x, z, () -> {
                try {
                    future.complete(captureAll(chunk.getEntities()));
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        }
        if (pending.isEmpty()) {
            return result;
        }
        try {
            CompletableFuture
                    .allOf(pending.toArray(new CompletableFuture[0]))
                    .get(AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            LOGGER.error("FAWE (Folia): Zeitüberschreitung beim Einsammeln der Entitäten in Welt {}. "
                    + "Ergebnis ist unvollständig.", world.getName(), e);
        } catch (ExecutionException e) {
            LOGGER.error("FAWE (Folia): Fehler beim Einsammeln der Entitäten in Welt {}.", world.getName(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return result;
        }
        for (CompletableFuture<List<Captured>> future : pending) {
            List<Captured> entities = future.getNow(null);
            if (entities != null) {
                result.addAll(entities);
            }
        }
        return result;
    }

}
