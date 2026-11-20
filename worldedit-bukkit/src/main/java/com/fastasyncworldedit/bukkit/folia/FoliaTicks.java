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

/**
 * Ersatz für das auf Folia entfernte Feld {@code MinecraftServer.currentTick}.
 *
 * <p>FAWE benutzt diesen Wert ausschließlich als Heuristik „hat sich der Tick seit dem letzten
 * Schreibvorgang weitergedreht?" ({@code PaperweightFaweWorldNativeAccess}: {@code lastTick} gegen
 * jetzt — zwischengespeicherte Änderungen rausschreiben). Dafür genügt ein monoton steigender
 * Zähler im 20-Hz-Takt.</p>
 *
 * <p>Bewusst <b>nicht</b> {@code Bukkit.getCurrentTick()} bzw.
 * {@code RegionizedServer.getCurrentTick()}: die werfen auf Folia {@code IllegalStateException},
 * sobald sie außerhalb eines tickenden Region-Threads gerufen werden — und genau das tut FAWE aus
 * seinen Worker-Pools heraus. {@code MinecraftServer.getTickCount()} wirft auf Folia
 * {@code UnsupportedOperationException}, weil es keinen globalen Tick mehr gibt (am Bytecode von
 * Folia 1.21.11 verifiziert).</p>
 *
 * <p>{@link System#nanoTime()} ist monoton und aus jedem Thread nutzbar; 50 ms = 1 Tick. Der Zähler
 * geht nach ~3,4 Jahren Laufzeit über {@code Integer.MAX_VALUE} — er wird maskiert, bleibt also
 * positiv, und da FAWE nur auf Ungleichheit prüft, ist der Sprung folgenlos.</p>
 *
 * @since 2.15.3-folia
 */
public final class FoliaTicks {

    private static final long START = System.nanoTime();
    private static final long NANOS_PER_TICK = 50_000_000L;

    private FoliaTicks() {
    }

    /**
     * @return ein monoton steigender Tick-Zähler, threadfrei, wirft nie
     */
    public static int get() {
        return (int) (((System.nanoTime() - START) / NANOS_PER_TICK) & 0x7FFFFFFFL);
    }

}
