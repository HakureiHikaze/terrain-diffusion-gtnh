package com.gtnewhorizons.terraindiffusion;

import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.Mod.EventHandler;
import cpw.mods.fml.common.Mod.Instance;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStoppingEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import rwg.world.ChunkManagerRealistic;

import com.gtnewhorizons.terraindiffusion.config.TDConfig;
import com.gtnewhorizons.terraindiffusion.pipeline.LocalTerrainProvider;
import com.gtnewhorizons.terraindiffusion.pipeline.ModelPathResolver;
import com.gtnewhorizons.terraindiffusion.pipeline.PipelineModels;
import com.gtnewhorizons.terraindiffusion.rwgbridge.SpawnSelector;
import com.gtnewhorizons.terraindiffusion.rwgbridge.TerrainDiffusionBridge;

/**
 * Terrain Diffusion for GTNH. Runs the diffusion terrain pipeline and, when
 * {@code rwg.enabled}, registers itself into RWG's AI bridge seam so AI terrain
 * and biomes drive RWG world generation while RWG's surface/decoration/ore and
 * structure logic keeps working.
 */
@Mod(modid = TerrainDiffusionGTNH.MOD_ID,
        name = "Terrain Diffusion GTNH",
        version = TerrainDiffusionGTNH.VERSION,
        acceptableRemoteVersions = "*",
        dependencies = "required-after:RWG;after:BiomesOPlenty")
public class TerrainDiffusionGTNH {

    public static final String MOD_ID = "terrain-diffusion";
    public static final String VERSION = "GRADLETOKEN_VERSION";

    /** False when the model assets are missing; the mod then stays dormant. */
    public static volatile boolean pipelineAvailable;

    @Instance(MOD_ID)
    public static TerrainDiffusionGTNH instance;

    @EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        // Config summary — useful to confirm the resolved settings at a glance.
        System.out.println("[TerrainDiffusion] Config: inference.device=" + TDConfig.inferenceDevice()
                + " offload_models=" + TDConfig.offloadModels()
                + " tile_size=" + TDConfig.tileSize()
                + " world.vertical_scale=" + TDConfig.verticalScale()
                + " rwg.enabled=" + TDConfig.rwgEnabled()
                + " log.level=" + TDConfig.logLevel()
                + " model.dir=" + TDConfig.modelDir());
        try {
            ModelPathResolver.ensureAssetsReady();
            PipelineModels.load();
            pipelineAvailable = true;
        } catch (RuntimeException e) {
            pipelineAvailable = false;
            System.err.println("[TerrainDiffusion] " + e.getMessage());
            System.err.println("[TerrainDiffusion] Terrain Diffusion will not run until the model assets are present.");
        }
    }

    @EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        if (!pipelineAvailable || !TDConfig.rwgEnabled()) {
            return;
        }
        // RWG's postInit (and thus its biome support lists) runs before ours because
        // this mod depends on RWG, so the bridge can resolve BOP-backed slots.
        rwg.api.TerrainDiffusionRegistry.bridge = TerrainDiffusionBridge.INSTANCE;
        MinecraftForge.EVENT_BUS.register(this);
        System.out.println("[TerrainDiffusion] RWG AI bridge active.");
    }

    @EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        LocalTerrainProvider.clearCache();
    }

    @SubscribeEvent
    public void onCreateSpawnPosition(WorldEvent.CreateSpawnPosition event) {
        World world = event.world;
        if (world.provider.dimensionId != 0) {
            return;
        }
        if (!(world.getWorldChunkManager() instanceof ChunkManagerRealistic)) {
            return;
        }
        LocalTerrainProvider.init(world.getSeed());
        int[] spawn = SpawnSelector.findSpawnBlock();
        world.setSpawnLocation(spawn[0], spawn[1], spawn[2]);
    }

    @SubscribeEvent
    public void onWorldLoad(WorldEvent.Load event) {
        World world = event.world;
        if (world.provider.dimensionId != 0) {
            return;
        }
        if (!(world.getWorldChunkManager() instanceof ChunkManagerRealistic)) {
            return;
        }
        LocalTerrainProvider.init(world.getSeed());
    }
}
