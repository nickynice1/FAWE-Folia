package com.fastasyncworldedit.bukkit.util;

import com.fastasyncworldedit.bukkit.folia.Folia;
import com.fastasyncworldedit.core.Fawe;
import com.fastasyncworldedit.core.util.TaskManager;
import com.fastasyncworldedit.core.wrappers.WorldWrapper;
import com.sk89q.worldedit.bukkit.BukkitWorld;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class BukkitTaskManager extends TaskManager {

    private static final long MS_PER_TICK = 50L;

    private final Plugin plugin;

    //FAWE-Folia start - Folia kennt keine numerischen Task-IDs. FAWE erwartet sie aber
    // (TaskManager#repeat -> int, TaskManager#cancel(int)). Statt wie der Fremd-Fork konstant 0 zu
    // liefern und cancel() zum No-Op zu machen (-> unkuendbare Timer, Speicherleck in
    // AbstractWorld#queueBlockBreakEffect), verwalten wir eine eigene ID-Tabelle.
    private final Map<Integer, ScheduledTask> foliaTasks = new ConcurrentHashMap<>();
    private final AtomicInteger foliaTaskIds = new AtomicInteger();
    //FAWE-Folia end

    public BukkitTaskManager(final Plugin plugin) {
        this.plugin = plugin;
    }

    //FAWE-Folia start
    private int register(ScheduledTask task) {
        int id = foliaTaskIds.incrementAndGet();
        foliaTasks.put(id, task);
        return id;
    }
    //FAWE-Folia end

    @Override
    public int repeat(@Nonnull final Runnable runnable, final int interval) {
        //FAWE-Folia start - der Global-Region-Scheduler ist auf Folia das Aequivalent zum Haupt-Thread
        if (Fawe.isFoliaServer()) {
            return register(Bukkit.getGlobalRegionScheduler().runAtFixedRate(
                    this.plugin,
                    task -> runnable.run(),
                    Math.max(1, interval),
                    Math.max(1, interval)
            ));
        }
        //FAWE-Folia end
        return this.plugin.getServer().getScheduler().scheduleSyncRepeatingTask(this.plugin, runnable, interval, interval);
    }

    @Override
    public int repeatAsync(@Nonnull final Runnable runnable, final int interval) {
        //FAWE-Folia start
        if (Fawe.isFoliaServer()) {
            long period = Math.max(1, interval) * MS_PER_TICK;
            return register(Bukkit.getAsyncScheduler().runAtFixedRate(
                    this.plugin,
                    task -> runnable.run(),
                    period,
                    period,
                    TimeUnit.MILLISECONDS
            ));
        }
        //FAWE-Folia end
        return this.plugin.getServer().getScheduler().scheduleAsyncRepeatingTask(this.plugin, runnable, interval, interval);
    }

    @Override
    public void async(@Nonnull final Runnable runnable) {
        //FAWE-Folia start
        if (Fawe.isFoliaServer()) {
            Bukkit.getAsyncScheduler().runNow(this.plugin, task -> runnable.run());
            return;
        }
        //FAWE-Folia end
        this.plugin.getServer().getScheduler().runTaskAsynchronously(this.plugin, runnable).getTaskId();
    }

    @Override
    public void task(@Nonnull final Runnable runnable) {
        //FAWE-Folia start
        if (Fawe.isFoliaServer()) {
            Folia.runGlobal(runnable);
            return;
        }
        //FAWE-Folia end
        this.plugin.getServer().getScheduler().runTask(this.plugin, runnable).getTaskId();
    }

    @Override
    public void later(@Nonnull final Runnable runnable, final int delay) {
        //FAWE-Folia start
        if (Fawe.isFoliaServer()) {
            if (delay <= 0) {
                Bukkit.getGlobalRegionScheduler().execute(this.plugin, runnable);
            } else {
                Bukkit.getGlobalRegionScheduler().runDelayed(this.plugin, task -> runnable.run(), delay);
            }
            return;
        }
        //FAWE-Folia end
        this.plugin.getServer().getScheduler().runTaskLater(this.plugin, runnable, delay).getTaskId();
    }

    @Override
    public void laterAsync(@Nonnull final Runnable runnable, final int delay) {
        //FAWE-Folia start
        if (Fawe.isFoliaServer()) {
            Bukkit.getAsyncScheduler().runDelayed(
                    this.plugin,
                    task -> runnable.run(),
                    Math.max(1, delay) * MS_PER_TICK,
                    TimeUnit.MILLISECONDS
            );
            return;
        }
        //FAWE-Folia end
        this.plugin.getServer().getScheduler().runTaskLaterAsynchronously(this.plugin, runnable, delay);
    }

    @Override
    public void cancel(final int task) {
        //FAWE-Folia start
        if (Fawe.isFoliaServer()) {
            ScheduledTask scheduled = foliaTasks.remove(task);
            if (scheduled != null) {
                scheduled.cancel();
            }
            return;
        }
        //FAWE-Folia end
        if (task != -1) {
            Bukkit.getScheduler().cancelTask(task);
        }
    }

    //FAWE-Folia start
    @Override
    public <T> T syncAt(
            @Nullable final com.sk89q.worldedit.world.World world,
            final int blockX,
            final int blockZ,
            @Nonnull final java.util.function.Supplier<T> function
    ) {
        org.bukkit.World bukkitWorld = resolve(world);
        if (bukkitWorld == null) {
            return sync(function);
        }
        return Folia.callAtBlock(bukkitWorld, blockX, blockZ, function);
    }

    @Override
    public void taskAt(
            @Nullable final com.sk89q.worldedit.world.World world,
            final int blockX,
            final int blockZ,
            @Nonnull final Runnable runnable
    ) {
        org.bukkit.World bukkitWorld = resolve(world);
        if (bukkitWorld == null) {
            super.taskAt(world, blockX, blockZ, runnable);
            return;
        }
        Folia.runAtBlock(bukkitWorld, blockX, blockZ, runnable);
    }

    /**
     * Ermittelt die Bukkit-Welt hinter einer WorldEdit-Welt. Liefert {@code null}, wenn wir nicht
     * auf Folia sind oder die Welt nicht auflösbar ist — dann bleibt es beim Paper-Verhalten.
     */
    private @Nullable org.bukkit.World resolve(@Nullable com.sk89q.worldedit.world.World world) {
        if (!Fawe.isFoliaServer() || world == null) {
            return null;
        }
        com.sk89q.worldedit.world.World unwrapped = WorldWrapper.unwrap(world);
        if (unwrapped instanceof BukkitWorld bukkitWorld) {
            try {
                return bukkitWorld.getWorld();
            } catch (NullPointerException e) {
                return null;
            }
        }
        return Bukkit.getWorld(unwrapped.getName());
    }

    /**
     * Bricht alle noch laufenden Folia-Tasks ab. Wird beim Abschalten des Plugins gerufen, weil
     * {@code BukkitScheduler#cancelTasks(Plugin)} auf Folia die FAWE-Timer nicht kennt.
     */
    public void shutdown() {
        foliaTasks.values().forEach(ScheduledTask::cancel);
        foliaTasks.clear();
    }
    //FAWE-Folia end

}
