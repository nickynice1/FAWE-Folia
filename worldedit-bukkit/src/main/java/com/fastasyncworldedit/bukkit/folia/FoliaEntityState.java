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
 * Momentaufnahme der Entitäts-Eigenschaften, die auf Folia nur auf dem besitzenden Regions-Thread
 * gelesen werden dürfen.
 *
 * <p>{@code CraftEntity#getHandle()} ist auf Folia mit
 * {@code TickThread.ensureTickThread(entity, "Accessing entity state off owning region's thread")}
 * abgesichert (am Bytecode verifiziert und im Betrieb ausgelöst). Damit werfen
 * {@code Tameable#isTamed()} und {@code Entity#getCustomName()} aus jedem FAWE-Worker heraus.</p>
 *
 * <p>Statt pro Entität und pro Abfrage einen Scheduler-Umlauf zu bezahlen (bei {@code //butcher}
 * wären das hunderte à einem Tick), werden die Werte einmal mit eingesammelt, während
 * {@link FoliaEntities} ohnehin auf der besitzenden Region steht.</p>
 *
 * @param tamed  Ergebnis von {@code Tameable#isTamed()} (bzw. {@code false}, wenn nicht zähmbar)
 * @param tagged ob die Entität einen benutzerdefinierten Namen trägt
 * @since 2.15.3-folia
 */
public record FoliaEntityState(boolean tamed, boolean tagged) {

}
