package com.karolex.hydrodynamics;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.server.core.asset.type.buildertool.config.BlockTypeListAsset;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.CustomConnectedBlockTemplateAsset;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.karolex.hydrodynamics.grid.api.Ids;
import com.karolex.hydrodynamics.grid.sim.SimEngineFactory;
import com.karolex.hydrodynamics.grid.world.GridWorld;
import com.karolex.hydrodynamics.grid.world.HydroBlock;

public class HydrodynamicsPlugin extends JavaPlugin {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static HydrodynamicsPlugin instance;

    public HydrodynamicsPlugin(JavaPluginInit init) {
        super(init);
        instance = this;
        LOGGER.atInfo().log("Hello from %s version %s", this.getName(), this.getManifest().getVersion().toString());
    }

    public static HydrodynamicsPlugin getInstance() {
        return instance;
    }

    @Override
    protected void setup() {
        // The server loads these two in random order, but a template resolves the block lists it names
        // while it loads; a missing one later throws whenever a pipe or wire is placed.
        AssetRegistry.getAssetStore(CustomConnectedBlockTemplateAsset.class).injectLoadsAfter(BlockTypeListAsset.class);
        HydroBlock.setType(getChunkStoreRegistry().registerComponent(HydroBlock.class, Ids.COMPONENT, HydroBlock.CODEC));
        GridWorld.install(this, new SimEngineFactory());
    }
}
