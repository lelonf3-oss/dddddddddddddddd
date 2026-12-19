package com.pearlitems;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

public class PearlItemsMod implements ModInitializer {
    @Override
    public void onInitialize() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> PearlItems.track(entity));
        ServerTickEvents.END_SERVER_TICK.register(PearlItems::tick);
    }
}
