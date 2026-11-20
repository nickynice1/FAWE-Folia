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

package com.sk89q.worldedit.bukkit.adapter.impl.fawe.v1_21_11;

import com.sk89q.worldedit.internal.util.LogManagerCompat;
import net.minecraft.server.level.ServerLevel;
import org.apache.logging.log4j.Logger;
import org.bukkit.block.BlockState;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Zugriff auf Folias regionalisierte „Block-States mitschneiden"-Schalter.
 *
 * <p>Auf Paper sind {@code captureBlockStates}, {@code captureTreeGeneration} und
 * {@code capturedBlockStates} schlichte Felder auf {@code Level}. Folia hat sie in
 * {@code RegionizedWorldData} verschoben, weil sie sonst zwischen Regionen kollidieren würden; auf
 * {@code Level} existieren sie dort <b>nicht mehr</b> (am Bytecode von Folia 1.21.11 verifiziert).
 * Ein Zugriff über den kompilierten Feldnamen würfe {@code NoSuchFieldError} — genau das passiert
 * heute bei {@code //tree}, {@code //feature} und {@code //structure}.</p>
 *
 * <p>Da FAWE gegen das Paper-Dev-Bundle übersetzt wird und Folia-Klassen zur Bauzeit nicht kennt,
 * bleibt nur Reflexion. Sie wird <b>einmal</b> statisch aufgelöst, nicht pro Aufruf.</p>
 *
 * <p>Alle Methoden setzen voraus, dass sie auf dem Regions-Thread laufen, der die betroffene Region
 * besitzt — {@code Level#getCurrentWorldData()} liefert sonst die Daten einer fremden Region oder
 * {@code null}.</p>
 *
 * @since 2.15.3-folia
 */
final class FoliaCapturedStates {

    private static final Logger LOGGER = LogManagerCompat.getLogger();

    private static final Method GET_CURRENT_WORLD_DATA;
    private static final Field CAPTURE_BLOCK_STATES;
    private static final Field CAPTURE_TREE_GENERATION;
    private static final Field CAPTURED_BLOCK_STATES;
    private static final boolean AVAILABLE;

    static {
        Method getCurrentWorldData = null;
        Field captureBlockStates = null;
        Field captureTreeGeneration = null;
        Field capturedBlockStates = null;
        boolean available = false;
        try {
            Class<?> regionizedWorldData = Class.forName("io.papermc.paper.threadedregions.RegionizedWorldData");
            getCurrentWorldData = net.minecraft.world.level.Level.class.getMethod("getCurrentWorldData");
            captureBlockStates = regionizedWorldData.getField("captureBlockStates");
            captureTreeGeneration = regionizedWorldData.getField("captureTreeGeneration");
            capturedBlockStates = regionizedWorldData.getField("capturedBlockStates");
            available = true;
        } catch (ReflectiveOperationException e) {
            // Kein Folia (oder eine Folia-Version mit anderem Aufbau) - dann bleibt es beim Paper-Pfad.
            LOGGER.debug("Folia-Capture-Bruecke nicht verfuegbar: {}", e.toString());
        }
        GET_CURRENT_WORLD_DATA = getCurrentWorldData;
        CAPTURE_BLOCK_STATES = captureBlockStates;
        CAPTURE_TREE_GENERATION = captureTreeGeneration;
        CAPTURED_BLOCK_STATES = capturedBlockStates;
        AVAILABLE = available;
    }

    private FoliaCapturedStates() {
    }

    /**
     * @return {@code true}, wenn die Brücke benutzbar ist
     */
    static boolean isAvailable() {
        return AVAILABLE;
    }

    static void preCapture(ServerLevel serverLevel) {
        Object data = worldData(serverLevel);
        try {
            CAPTURE_TREE_GENERATION.setBoolean(data, true);
            CAPTURE_BLOCK_STATES.setBoolean(data, true);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Folia-Capture-Bruecke: Schalter nicht setzbar", e);
        }
    }

    static void postCapture(ServerLevel serverLevel) {
        Object data = worldData(serverLevel);
        try {
            CAPTURE_BLOCK_STATES.setBoolean(data, false);
            CAPTURE_TREE_GENERATION.setBoolean(data, false);
            captured(data).clear();
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Folia-Capture-Bruecke: Schalter nicht zurücksetzbar", e);
        }
    }

    static List<BlockState> capturedCopy(ServerLevel serverLevel) {
        try {
            return new ArrayList<>(captured(worldData(serverLevel)).values());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Folia-Capture-Bruecke: capturedBlockStates nicht lesbar", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<?, BlockState> captured(Object data) throws IllegalAccessException {
        return (Map<?, BlockState>) CAPTURED_BLOCK_STATES.get(data);
    }

    private static Object worldData(ServerLevel serverLevel) {
        try {
            Object data = GET_CURRENT_WORLD_DATA.invoke(serverLevel);
            if (data == null) {
                throw new IllegalStateException(
                        "Folia-Capture-Bruecke: keine Regionsdaten - der Aufruf laeuft nicht auf dem "
                                + "Regions-Thread der Zielkoordinate.");
            }
            return data;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Folia-Capture-Bruecke: getCurrentWorldData fehlgeschlagen", e);
        }
    }

}
