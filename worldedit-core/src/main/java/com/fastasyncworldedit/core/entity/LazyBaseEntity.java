package com.fastasyncworldedit.core.entity;

import com.fastasyncworldedit.core.Fawe;
import com.fastasyncworldedit.core.util.TaskManager;
import com.sk89q.worldedit.entity.BaseEntity;
import com.sk89q.worldedit.world.entity.EntityType;
import org.enginehub.linbus.tree.LinCompoundTag;

import javax.annotation.Nullable;
import java.util.function.Supplier;

public class LazyBaseEntity extends BaseEntity {

    private Supplier<LinCompoundTag> saveTag;

    public LazyBaseEntity(EntityType type, Supplier<LinCompoundTag> saveTag) {
        super(type);
        this.saveTag = saveTag;
    }

    @Nullable
    @Override
    public LinCompoundTag getNbt() {
        Supplier<LinCompoundTag> tmp = saveTag;
        if (tmp != null) {
            saveTag = null;
            //FAWE-Folia start - der Lieferant kennt auf Folia seine Region selbst
            // (PaperweightFaweAdapter#getEntity). Ein zusaetzlicher Sprung auf den
            // Global-Region-Thread wuerde diesen dort blockieren, waehrend er auf eine
            // Entitaets-Region wartet - genau das hat den Folia-Watchdog ausgeloest.
            if (Fawe.isMainThread() || Fawe.isFoliaServer()) {
                setNbt(tmp.get());
            } else {
                setNbt(TaskManager.taskManager().sync(tmp));
            }
            //FAWE-Folia end
        }
        return super.getNbt();
    }

}
