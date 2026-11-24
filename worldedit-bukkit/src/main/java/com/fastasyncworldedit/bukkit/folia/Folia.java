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

import com.fastasyncworldedit.core.Fawe;
import com.sk89q.worldedit.internal.util.LogManagerCompat;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.apache.logging.log4j.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Zentrale Brücke zwischen FAWE und Folias regionalisiertem Scheduler.
 *
 * <p>Bewusst <b>ohne</b> Fremdbibliothek (FoliaLib o. ä.): Die komplette Folia-Scheduler-API
 * ({@link Bukkit#getRegionScheduler()}, {@link Bukkit#getGlobalRegionScheduler()},
 * {@link Entity#getScheduler()}, {@link Bukkit#isOwnedByCurrentRegion(World, int, int)}) ist seit
 * 1.20.1 Bestandteil der Paper-API und auf reinem Paper mit Haupt-Thread-Semantik implementiert.
 * Damit entfallen eine zusätzliche Abhängigkeit, deren Shadow-Relocation und die Frage, ob
 * {@code runAtLocation} intern {@code run} oder {@code execute} benutzt.</p>
 *
 * <p><b>Wichtig und am Bytecode von Folia 1.21.11 verifiziert:</b> Weder
 * {@code RegionScheduler#execute} noch {@code RegionScheduler#run} führen sofort aus, wenn der
 * aufrufende Thread die Zielregion bereits besitzt — beide reihen in
 * {@code RegionizedTaskQueue#queueTickTaskQueue} ein. Ein {@code join()} auf ein so eingeplantes
 * Ergebnis ist vom Besitzer-Thread aus deshalb ein <em>garantierter</em> Deadlock. Alle
 * {@code call*}-Methoden dieser Klasse prüfen darum <b>zuerst</b> den Besitz und führen in dem Fall
 * direkt aus. Ohne diese Prüfung ist der Regions-Scheduler nicht blockierend benutzbar.</p>
 *
 * <p>Die Klasse verschiebt Arbeit nur dorthin, wo Folia sie zwingend verlangt (Bukkit-/NMS-Aufrufe
 * mit {@code TickThread}-Prüfung). FAWEs eigene Rechen- und Schreibarbeit bleibt auf den
 * FAWE-Pools — der Fork bleibt asynchron.</p>
 */
public final class Folia {

    private static final Logger LOGGER = LogManagerCompat.getLogger();

    /**
     * Obergrenze für blockierende Wartezeiten. Wird sie erreicht, ist etwas grundsätzlich falsch
     * (Region hängt, Welt entladen) — dann lieber laut scheitern als einen FAWE-Worker dauerhaft
     * verlieren.
     */
    private static final long AWAIT_TIMEOUT_MS = 30_000L;

    /**
     * Wartezeit, wenn ausnahmsweise doch von einem Tick-Thread aus gewartet wird. Bewusst kurz:
     * Folias Watchdog schlaegt bei blockierten Regions-Threads Alarm, und ein haengender
     * Global-Region-Thread legt den halben Server lahm. Lieber laut scheitern.
     */
    private static final long AWAIT_TIMEOUT_TICK_THREAD_MS = 1_500L;

    private static volatile boolean folia;
    private static volatile Plugin plugin;
    private static volatile MethodHandle globalTickThreadCheck;

    private Folia() {
    }

    /**
     * Erkennt die Plattform und richtet die Brücke ein. Muss vor dem ersten FAWE-Zugriff laufen.
     *
     * @param owner das FastAsyncWorldEdit-Plugin
     */
    public static void init(Plugin owner) {
        plugin = owner;
        boolean detected;
        try {
            Class<?> regionizedServer = Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            globalTickThreadCheck = MethodHandles.publicLookup().findStatic(
                    regionizedServer,
                    "isGlobalTickThread",
                    MethodType.methodType(boolean.class)
            );
            detected = true;
        } catch (ClassNotFoundException e) {
            detected = false;
        } catch (ReflectiveOperationException e) {
            LOGGER.error("Folia erkannt, aber RegionizedServer#isGlobalTickThread nicht auflösbar. "
                    + "FAWE läuft nun im Paper-Modus und wird auf Folia Fehler werfen.", e);
            detected = false;
        }
        folia = detected;
        if (detected) {
            Fawe.enableFoliaMode(Folia::isGlobalTickThread);
            LOGGER.info("Folia erkannt - FAWE benutzt den regionalisierten Scheduler.");
        }
    }

    /**
     * @return {@code true}, wenn der Server Folia ist
     */
    public static boolean isFolia() {
        return folia;
    }

    /**
     * @return das FAWE-Plugin, an das Tasks gebunden werden
     */
    public static Plugin plugin() {
        return plugin;
    }

    /**
     * Ersatz für {@code Fawe.isMainThread()} auf Folia: der Global-Region-Thread ist der einzige
     * Thread, der wie ein klassischer Haupt-Thread ohne Weltbezug arbeiten darf. Genau dort lässt
     * FAWE seinen {@code QueueHandler} ticken.
     */
    public static boolean isGlobalTickThread() {
        MethodHandle handle = globalTickThreadCheck;
        if (handle == null) {
            return Bukkit.isPrimaryThread();
        }
        try {
            return (boolean) handle.invokeExact();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * @return {@code true}, wenn der aufrufende Thread überhaupt ein Tick-Thread ist (auf Folia:
     *         irgendeine Region oder die Global-Region)
     */
    public static boolean isTickThread() {
        return Bukkit.isPrimaryThread();
    }

    /**
     * @return {@code true}, wenn der aufrufende Thread die Region des angegebenen Chunks besitzt
     */
    public static boolean ownsChunk(World world, int chunkX, int chunkZ) {
        return Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ);
    }

    /**
     * @return {@code true}, wenn der aufrufende Thread die Region der angegebenen Entität besitzt
     */
    public static boolean ownsEntity(Entity entity) {
        return Bukkit.isOwnedByCurrentRegion(entity);
    }

    // ------------------------------------------------------------------------------------------
    // Chunk-/Regionsgebunden
    // ------------------------------------------------------------------------------------------

    /**
     * Führt {@code task} auf der Region aus, die den Chunk besitzt — sofort, falls der aufrufende
     * Thread diese Region bereits besitzt, sonst eingeplant (nicht blockierend).
     */
    public static void runAtChunk(World world, int chunkX, int chunkZ, Runnable task) {
        if (ownsChunk(world, chunkX, chunkZ)) {
            task.run();
            return;
        }
        Bukkit.getRegionScheduler().execute(plugin, world, chunkX, chunkZ, task);
    }

    /**
     * Wie {@link #runAtChunk(World, int, int, Runnable)}, wartet aber auf das Ergebnis.
     *
     * <p>Darf nicht vom Besitzer-Thread aus blockieren — dafür sorgt die Besitzprüfung. Wird die
     * Methode von einem <em>fremden</em> Tick-Thread aufgerufen, wird gewarnt: das blockiert eine
     * andere Region.</p>
     */
    public static <T> T callAtChunk(World world, int chunkX, int chunkZ, Supplier<T> supplier) {
        if (ownsChunk(world, chunkX, chunkZ)) {
            return supplier.get();
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        Bukkit.getRegionScheduler().execute(plugin, world, chunkX, chunkZ, () -> complete(future, supplier));
        return await(future, "Chunk " + chunkX + "," + chunkZ + " in " + world.getName());
    }

    /**
     * Führt {@code supplier} bevorzugt auf der Region des Chunks aus, wartet aber höchstens
     * {@code timeoutMs}. Kommt die Region in der Zeit nicht dran, läuft die Aufgabe stattdessen im
     * aufrufenden Thread. Genau einer von beiden führt sie aus (Anspruch per {@link java.util.concurrent.atomic.AtomicBoolean}).
     *
     * <p>Für Stellen, an denen der Aufrufer eine Sperre hält, die ein synchroner FAWE-Aufruf auf dem
     * Region-Thread ebenfalls braucht (Chunk-GET in {@code call()}, RegionMarket kopiert synchron auf
     * dem Region-Thread). Ein unbegrenztes Warten wäre dort eine Verklemmung bis zur 30-s-Grenze.</p>
     *
     * @since 2.16.3-folia3
     */
    public static <T> T callAtChunkOrHere(World world, int chunkX, int chunkZ, Supplier<T> supplier, long timeoutMs) {
        if (ownsChunk(world, chunkX, chunkZ)) {
            return supplier.get();
        }
        java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();
        CompletableFuture<T> future = new CompletableFuture<>();
        Bukkit.getRegionScheduler().execute(plugin, world, chunkX, chunkZ, () -> {
            if (claimed.compareAndSet(false, true)) {
                complete(future, supplier);
            }
        });
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            if (claimed.compareAndSet(false, true)) {
                LOGGER.debug("FAWE (Folia): Region fuer Chunk {},{} in {} kam nicht innerhalb von {} ms dran, fuehre hier aus.",
                        chunkX, chunkZ, world.getName(), timeoutMs);
                return supplier.get();
            }
            // Die Region hat die Aufgabe schon begonnen: deren Ergebnis abwarten (braucht keine Sperre des Aufrufers).
            return await(future, "Chunk " + chunkX + "," + chunkZ + " in " + world.getName());
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("FAWE (Folia): Fehler auf Chunk " + chunkX + "," + chunkZ, cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("FAWE (Folia): Warten auf Chunk " + chunkX + "," + chunkZ + " unterbrochen", e);
        }
    }

    // ------------------------------------------------------------------------------------------
    // Entitätsgebunden
    // ------------------------------------------------------------------------------------------

    /**
     * Führt {@code task} auf der Region aus, die die Entität besitzt. Entitäten wandern zwischen
     * Regionen, deshalb der Entity-Scheduler statt einer festen Koordinate.
     */
    public static void runAtEntity(Entity entity, Runnable task) {
        if (ownsEntity(entity)) {
            task.run();
            return;
        }
        entity.getScheduler().execute(plugin, task, null, 1L);
    }

    /**
     * Wie {@link #runAtEntity(Entity, Runnable)}, wartet aber auf das Ergebnis.
     *
     * @param retired Wert, der geliefert wird, wenn die Entität vor Ausführung verschwindet
     */
    public static <T> T callAtEntity(Entity entity, Supplier<T> supplier, T retired) {
        if (ownsEntity(entity)) {
            return supplier.get();
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        boolean scheduled = entity.getScheduler().execute(
                plugin,
                () -> complete(future, supplier),
                () -> future.complete(retired),
                1L
        );
        if (!scheduled) {
            return retired;
        }
        return await(future, "Entität " + entity.getUniqueId());
    }

    // ------------------------------------------------------------------------------------------
    // Global (kein Weltbezug)
    // ------------------------------------------------------------------------------------------

    /**
     * Führt {@code task} auf der Global-Region aus (Scheduler, Konfiguration, Plugin-API ohne
     * Weltbezug) — sofort, falls wir dort schon sind.
     */
    public static void runGlobal(Runnable task) {
        if (isGlobalTickThread()) {
            task.run();
            return;
        }
        Bukkit.getGlobalRegionScheduler().execute(plugin, task);
    }

    /**
     * Wie {@link #runGlobal(Runnable)}, wartet aber auf das Ergebnis.
     */
    public static <T> T callGlobal(Supplier<T> supplier) {
        if (isGlobalTickThread()) {
            return supplier.get();
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        Bukkit.getGlobalRegionScheduler().execute(plugin, () -> complete(future, supplier));
        return await(future, "Global-Region");
    }

    /**
     * Teleportiert eine Entität auf Folia.
     *
     * <p>{@code CraftEntity#teleport(Location)} wirft auf Folia <em>immer</em>
     * {@code UnsupportedOperationException("Must use teleportAsync while in region threading")} —
     * am Bytecode von Folia 1.21.11 verifiziert. Es gibt also keinen synchronen Weg.</p>
     *
     * <p>Auf einem Tick-Thread wird bewusst <b>nicht</b> gewartet: das Future wird auf dem
     * Ziel-Regions-Thread vervollständigt, ein {@code join()} von dort aus wäre ein Deadlock (genau
     * der Fehler, den der Fremd-Fork mit {@code teleportAsync(...).join()} eingebaut hat).</p>
     *
     * @return {@code true}, wenn der Teleport erfolgreich war bzw. eingeplant wurde
     */
    public static boolean teleport(Entity entity, Location target) {
        CompletableFuture<Boolean> future = entity.teleportAsync(target);
        if (isTickThread()) {
            return true;
        }
        try {
            return Boolean.TRUE.equals(future.get(AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            LOGGER.warn("FAWE (Folia): Teleport nach {} wurde innerhalb von {} ms nicht abgeschlossen.",
                    target, AWAIT_TIMEOUT_MS);
            return false;
        } catch (ExecutionException e) {
            LOGGER.warn("FAWE (Folia): Teleport nach {} fehlgeschlagen.", target, e.getCause());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // ------------------------------------------------------------------------------------------

    /**
     * Bequemlichkeitsvariante für Block-Koordinaten.
     */
    public static void runAtBlock(World world, int x, int z, Runnable task) {
        runAtChunk(world, x >> 4, z >> 4, task);
    }

    /**
     * Bequemlichkeitsvariante für Block-Koordinaten.
     */
    public static <T> T callAtBlock(World world, int x, int z, Supplier<T> supplier) {
        return callAtChunk(world, x >> 4, z >> 4, supplier);
    }

    /**
     * Bequemlichkeitsvariante für {@link Location}.
     */
    public static void runAtLocation(@Nullable Location location, Runnable task) {
        if (location == null || location.getWorld() == null) {
            runGlobal(task);
            return;
        }
        runAtChunk(location.getWorld(), location.getBlockX() >> 4, location.getBlockZ() >> 4, task);
    }

    /**
     * Bricht einen über diese Klasse eingeplanten Task ab, sofern vorhanden.
     */
    public static void cancel(@Nullable ScheduledTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    private static <T> void complete(CompletableFuture<T> future, Supplier<T> supplier) {
        try {
            future.complete(supplier.get());
        } catch (Throwable t) {
            future.completeExceptionally(t);
        }
    }

    private static <T> T await(CompletableFuture<T> future, String what) {
        long timeout = AWAIT_TIMEOUT_MS;
        if (isTickThread()) {
            LOGGER.warn("FAWE blockiert einen Tick-Thread, um auf {} zu warten. Das bremst eine fremde Region aus.", what);
            timeout = AWAIT_TIMEOUT_TICK_THREAD_MS;
        }
        try {
            return future.get(timeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException(
                    "FAWE (Folia): Zeitüberschreitung beim Warten auf " + what
                            + ". Die zuständige Region hat die Aufgabe innerhalb von " + timeout
                            + " ms nicht ausgeführt.", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("FAWE (Folia): Fehler beim Ausführen auf " + what, cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("FAWE (Folia): Warten auf " + what + " unterbrochen", e);
        }
    }

}
