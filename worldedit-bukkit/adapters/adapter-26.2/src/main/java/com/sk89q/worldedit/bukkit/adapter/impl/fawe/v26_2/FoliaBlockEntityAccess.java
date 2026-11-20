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


package com.sk89q.worldedit.bukkit.adapter.impl.fawe.v26_2;

import com.fastasyncworldedit.core.Fawe;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.bukkit.Bukkit;
import org.bukkit.World;

/**
 * FAWE-Folia: Block-Entities lesen, ohne vom Region-Thread abzuhaengen.
 *
 * <p>Auf Folia liest {@code LevelChunk#getBlockEntity(BlockPos, EntityCreationType)} zuerst
 * {@code level.getCurrentWorldData().capturedTileEntities}. {@code getCurrentWorldData()} ist nur
 * auf dem Region-Thread gesetzt, der die Region besitzt; auf FAWEs Async-Pools
 * (AsyncNotifyKeyedQueue, Fork-Join) ist es {@code null} und der Aufruf wirft eine
 * NullPointerException ({@code //copy}, {@code //cut}, {@code //schem save}, alles was Tiles liest).</p>
 *
 * <p>Besitzt der aktuelle Thread die Region, laeuft der normale Weg. Sonst wird direkt die
 * {@code blockEntities}-Map des Chunks gelesen, genau wie FAWE es in {@code tiles()} ohnehin tut.
 * Off-thread nicht gesehen werden {@code capturedTileEntities} (nur waehrend eines Block-Capture-Events
 * auf dem Region-Thread befuellt, fuer FAWE ohne Bedeutung) und {@code pendingBlockEntities} (nur
 * unmittelbar nach dem Chunk-Laden belegt). FAWE bleibt asynchron; nichts wird auf den Region-Thread
 * gezwungen.</p>
 *
 * <p>Bis 2.15.3-folia als Bytecode-Patch ("fix1", 05.11.2026) ausgeliefert, seit dem Umzug auf
 * 2.16.2 im Quelltext.</p>
 */
public final class FoliaBlockEntityAccess {

    private FoliaBlockEntityAccess() {
    }

    public static BlockEntity get(LevelChunk chunk, BlockPos pos) {
        return get(chunk, pos, LevelChunk.EntityCreationType.CHECK);
    }

    public static BlockEntity get(LevelChunk chunk, BlockPos pos, LevelChunk.EntityCreationType type) {
        if (!Fawe.isFoliaServer() || ownsRegion(chunk, pos)) {
            return chunk.getBlockEntity(pos, type);
        }
        BlockEntity blockEntity = chunk.getBlockEntities().get(pos);
        if (blockEntity == null || blockEntity.isRemoved()) {
            return null;
        }
        return blockEntity;
    }

    private static boolean ownsRegion(LevelChunk chunk, BlockPos pos) {
        try {
            World world = chunk.getLevel().getWorld();
            return world != null && Bukkit.isOwnedByCurrentRegion(world, pos.getX() >> 4, pos.getZ() >> 4);
        } catch (Throwable ignored) {
            return false;
        }
    }

}
