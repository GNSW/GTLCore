package org.gtlcore.gtlcore.config;

import org.gtlcore.gtlcore.GTLCore;

import dev.toma.configuration.Configuration;
import dev.toma.configuration.config.Config;
import dev.toma.configuration.config.Configurable;
import dev.toma.configuration.config.format.ConfigFormats;
import org.cgse.core.CraftingCostModel;

@Config(id = GTLCore.MOD_ID)
public class ConfigHolder {

    public static ConfigHolder INSTANCE;
    public static final int DEFAULT_MACHINE_STARTUP_TICK_BUDGET_PER_LEVEL = 32;
    public static final int DEFAULT_MACHINE_STARTUP_AE_TICK_BUDGET_PER_LEVEL = 32;
    public static final int DEFAULT_MACHINE_STARTUP_TICK_TIME_BUDGET_MILLIS = 10;
    public static final int DEFAULT_GTCEU_JEI_SLOW_RECIPE_TYPE_WARNING_MILLIS = 100;
    public static final int DEFAULT_SOCKET_PREVIEW_RENDER_RANGE = 24;
    public static final int MAX_SOCKET_PREVIEW_RENDER_RANGE = 64;
    public static final int MAX_PATTERN_BUFFER_CAPACITY_MULTIPLIER = 4;
    private static final Object LOCK = new Object();

    public static void init() {
        synchronized (LOCK) {
            if (INSTANCE == null) {
                ConfigCategoryMigration.migrate();
                INSTANCE = Configuration.registerConfig(ConfigHolder.class, ConfigFormats.yaml()).getConfigInstance();
            }
        }
    }

    @Configurable
    public GameplayOptions gameplay = new GameplayOptions();

    @Configurable
    public ContentOptions content = new ContentOptions();

    @Configurable
    public MachineOptions machines = new MachineOptions();

    @Configurable
    public AEOptions ae = new AEOptions();

    @Configurable
    public PerformanceOptions performance = new PerformanceOptions();

    @Configurable
    public GraphicsOptions graphics = new GraphicsOptions();

    @Configurable
    public DiagnosticsOptions diagnostics = new DiagnosticsOptions();

    @Configurable
    public InteractionOptions interaction = new InteractionOptions();

    @Configurable
    public JeiOptions jei = new JeiOptions();

    @Configurable
    public JadeOptions jade = new JadeOptions();

    @Configurable
    public ManipulatorOptions manipulator = new ManipulatorOptions();

    @Configurable
    public TerminalOptions terminal = new TerminalOptions();

    public static class TerminalOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.appScale.comment")
        @Configurable.Range(min = 10, max = 200)
        public int appScale = 100;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.appAnchor.comment")
        public Anchor appAnchor = Anchor.TOP_LEFT;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.appLayout.comment")
        public String appLayout = "";

        public enum Anchor {

            TOP_LEFT,
            TOP_RIGHT,
            BOTTOM_LEFT,
            BOTTOM_RIGHT;

            public boolean right() {
                return this == TOP_RIGHT || this == BOTTOM_RIGHT;
            }

            public boolean bottom() {
                return this == BOTTOM_LEFT || this == BOTTOM_RIGHT;
            }
        }
    }

    public static class ManipulatorOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.capacity.comment")
        @Configurable.Range(min = 1, max = Long.MAX_VALUE)
        public long capacity = 10_000_000_000L;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.operationsPerSecond.comment")
        @Configurable.Range(min = 1, max = Integer.MAX_VALUE)
        public int operationsPerSecond = 1024;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.tickBudgetMillis.comment")
        @Configurable.Range(min = 1, max = 50)
        public int tickBudgetMillis = DEFAULT_MACHINE_STARTUP_TICK_TIME_BUDGET_MILLIS;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.maxBlocks.comment")
        @Configurable.Range(min = 1, max = Integer.MAX_VALUE)
        public int maxBlocks = 16 * 16 * 16 * 16;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.maxSnapshotBytes.comment")
        @Configurable.Range(min = 1024, max = Long.MAX_VALUE)
        public long maxSnapshotBytes = 16L * 16 * 16 * 16 * 1024;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.baseEU.comment")
        @Configurable.Range(min = 1, max = Integer.MAX_VALUE)
        public int baseEU = (int) com.gregtechceu.gtceu.api.GTValues.VA[com.gregtechceu.gtceu.api.GTValues.LV];

        @Configurable
        @Configurable.Comment("config.gtlcore.option.distanceScale.comment")
        @Configurable.Range(min = 1, max = Integer.MAX_VALUE)
        public int distanceScale = 16;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.previewLimit.comment")
        @Configurable.Range(min = 1, max = 65536)
        public int previewLimit = 1024;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.preview.comment")
        public boolean preview = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.previewThroughBlocks.comment")
        public boolean previewThroughBlocks = false;
    }

    public static class JeiOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiTagGrouping.comment")
        public boolean jeiTagGrouping = true;

        @Configurable
        @Configurable.Range(min = 0, max = 2000)
        @Configurable.Comment("config.gtlcore.option.jeiGroupHoverDelay.comment")
        public int jeiGroupHoverDelay = 200;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiGroupMetalBlacklist.comment")
        public boolean jeiGroupMetalBlacklist = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiGroupTagBlacklist.comment")
        public String[] jeiGroupTagBlacklist = {
                "forge:ores", "forge:ores/*", "forge:raw_materials", "forge:raw_materials/*",
                "forge:crushed_ores", "forge:crushed_ores/*", "forge:purified_ores", "forge:purified_ores/*",
                "forge:refined_ores", "forge:refined_ores/*"
        };

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiGroupItemBlacklist.comment")
        public String[] jeiGroupItemBlacklist = {};

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiGroupPreferredTags.comment")
        public String[] jeiGroupPreferredTags = {
                "minecraft:logs", "minecraft:planks", "minecraft:leaves", "minecraft:saplings", "minecraft:wool"
        };

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiGroupCategoryTags.comment")
        public String[] jeiGroupCategoryTags = {
                "forge:glass", "forge:glass_panes", "forge:chests", "forge:barrels", "forge:circuits", "minecraft:shulker_boxes"
        };

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiGroupEquipmentTags.comment")
        public String[] jeiGroupEquipmentTags = {
                "forge:tools/drill", "forge:tools/chainsaw", "forge:tools/buzzsaw",
                "minecraft:swords", "minecraft:pickaxes", "minecraft:axes", "minecraft:shovels", "minecraft:hoes",
                "forge:tools/*"
        };

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiGroupSupplementaryTags.comment")
        public String[] jeiGroupSupplementaryTags = {
                "gtlcore:glazed_terracotta", "forge:armors/*"
        };

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiGroupBuildingTags.comment")
        public String[] jeiGroupBuildingTags = {
                "gtlcore:industrial_lamps", "gtlcore:small_industrial_lamps", "minecraft:stairs", "minecraft:slabs", "minecraft:walls"
        };

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jeiGroupIgnoredTags.comment")
        public String[] jeiGroupIgnoredTags = {
                "minecraft:beacon_payment_items", "minecraft:non_flammable_wood", "minecraft:logs_that_burn",
                "minecraft:enchantable/*", "forge:tools", "forge:ingots", "forge:nuggets", "forge:dusts",
                "forge:gems", "forge:plates", "forge:rods", "forge:storage_blocks"
        };
    }

    /** Jade 显示选项；其中输出折叠相关配置迁自 GTLAdditions。 */
    public static class JadeOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.truncateJadeOutputs.comment")
        public boolean truncateJadeOutputs = true;

        @Configurable
        @Configurable.Range(min = 10, max = 50)
        @Configurable.Comment("config.gtlcore.option.jadeOutputLimit.comment")
        public int jadeOutputLimit = 20;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.jadeAmpsByMaxRecipeTier.comment")
        public boolean jadeAmpsByMaxRecipeTier = false;
    }

    public static class GameplayOptions {

        @Configurable
        @Configurable.DecimalRange(min = 1.0, max = 10.0)
        @Configurable.Synchronized
        @Configurable.Comment("config.gtlcore.option.wheelchairSpeedMultiplier.comment")
        public double wheelchairSpeedMultiplier = 1.0;

        @Configurable
        public boolean disableDrift = true;

        @Configurable
        @Configurable.Range(min = 1)
        public int travelStaffCD = 2;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ftbUltimineRange.comment")
        @Configurable.Range(min = 1, max = 20)
        @Configurable.Synchronized
        public int ftbUltimineRange = 4;

        @Configurable
        @Configurable.Range(min = 0)
        @Configurable.Synchronized
        @Configurable.Comment("config.gtlcore.option.minimumBlockMiningTicks.comment")
        public int minimumBlockMiningTicks = 0;

        @Configurable
        public boolean sendUpdateMessages = true;
    }

    public static class ContentOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableSkyBlokeMode.comment")
        public boolean enableSkyBlokeMode = false;

        @Configurable
        public boolean enablePrimitiveVoidOre = false;

        @Configurable
        @Configurable.Range(min = 1)
        public int oreMultiplier = 4;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.durationMultiplier.comment")
        @Configurable.Range(min = 0)
        public double durationMultiplier = 1;
    }

    public static class MachineOptions {

        @Configurable
        @Configurable.Range(min = 1)
        public int cellType = 4;

        @Configurable
        @Configurable.Range(min = 1)
        public int spacetimePip = Integer.MAX_VALUE;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.exPatternProvider.comment")
        @Configurable.Range(min = 36, max = 360)
        public int exPatternProvider = 36;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.patternBoxPages.comment")
        @Configurable.Range(min = 1, max = 10)
        @Configurable.Synchronized
        public int patternBoxPages = 2;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.patternBufferCapacityMultiplier.comment")
        @Configurable.Range(min = 1, max = MAX_PATTERN_BUFFER_CAPACITY_MULTIPLIER)
        @Configurable.Synchronized
        public int patternBufferCapacityMultiplier = 1;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.MEPatternOutputMin.comment")
        @Configurable.Range(min = 1, max = 100)
        public int MEPatternOutputMin = 5;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.MEPatternOutputMax.comment")
        @Configurable.Range(min = 1, max = 200)
        public int MEPatternOutputMax = 80;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableUltimateMEStocking.comment")
        public boolean enableUltimateMEStocking = false;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.filterHatch.comment")
        public String[] filterHatch = new String[] { "input_bus", "output_bus", "item_import_bus", "item_export_bus", "input_hatch", "output_hatch", "energy_input_hatch", "energy_output_hatch", "laser_target_hatch", "laser_source_hatch", "computation_transmitter_hatch", "computation_receiver_hatch", "data_transmitter_hatch", "data_receiver_hatch", "maintenance", "muffler", "rotor_holder" };

        @Configurable
        @Configurable.Comment("config.gtlcore.option.batchProcessingTimeLimitTicks.comment")
        @Configurable.Range(min = 1)
        public int batchProcessingTimeLimitTicks = 100;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.batchProcessingEnabledByDefault.comment")
        public boolean batchProcessingEnabledByDefault = false;

        @Configurable
        public String[] mobList1 = new String[] { "chicken", "rabbit", "sheep", "cow", "horse", "pig", "donkey", "skeleton_horse", "iron_golem", "wolf", "goat", "parrot", "camel", "cat", "fox", "llama", "panda", "polar_bear" };

        @Configurable
        public String[] mobList2 = new String[] { "ghast", "zombie", "pillager", "zombie_villager", "skeleton", "drowned", "witch", "spider", "creeper", "husk", "wither_skeleton", "blaze", "zombified_piglin", "slime", "vindicator", "enderman" };
    }

    public static class AEOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableAe2ManualCraftingInventoryLock.comment")
        public boolean enableAe2ManualCraftingInventoryLock = false;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2GraphInventoryLockBehavior.comment")
        public AEGraphInventoryLockBehavior ae2GraphInventoryLockBehavior = AEGraphInventoryLockBehavior.DYNAMIC;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableAe2MissingCrafting.comment")
        public boolean enableAe2MissingCrafting = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2CalculationMode.comment")
        public AE2CalculationMode ae2CalculationMode = AE2CalculationMode.MAX_FAST;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2CraftingEngine.comment")
        public AECraftingEngine ae2CraftingEngine = AECraftingEngine.GRAPH;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2CgseNextUnitFlow.comment")
        public boolean ae2CgseNextUnitFlow = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2JitGraph.comment")
        public boolean ae2JitGraph = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2JitGraphTemplates.comment")
        public boolean ae2JitGraphTemplates = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2JitGraphAdvanced.comment")
        public boolean ae2JitGraphAdvanced = true;

        @Configurable
        @Configurable.Range(min = 1)
        @Configurable.Comment("config.gtlcore.option.ae2JitGraphWorkers.comment")
        public int ae2JitGraphWorkers = Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() - 2));

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2GraphIntelligentScheduling.comment")
        public boolean ae2GraphIntelligentScheduling = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2GraphSeedPolicy.comment")
        public AEGraphSeedPolicy ae2GraphSeedPolicy = AEGraphSeedPolicy.PRESERVE;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2StorageGraphEnabled.comment")
        public boolean ae2StorageGraphEnabled = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2StorageGraphCompatFallback.comment")
        public boolean ae2StorageGraphCompatFallback = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2GraphByteCostMode.comment")
        public CraftingCostModel.Mode ae2GraphByteCostMode = CraftingCostModel.Mode.COMPACT;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2GraphDiscoverByproducts.comment")
        public boolean ae2GraphDiscoverByproducts = false;

        @Configurable
        @Configurable.Range(min = 0, max = 4096)
        @Configurable.Comment("config.gtlcore.option.ae2GraphMaxExtraCatalystCopies.comment")
        public int ae2GraphMaxExtraCatalystCopies = 1024;

        @Configurable
        @Configurable.Range(min = 0, max = 86400000)
        @Configurable.Comment("config.gtlcore.option.ae2GraphPlannerTimeoutMs.comment")
        public int ae2GraphPlannerTimeoutMs = 0;

        @Configurable
        @Configurable.Range(min = 1, max = 16)
        @Configurable.Comment("config.gtlcore.option.ae2GraphPlannerThreads.comment")
        public int ae2GraphPlannerThreads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 2));

        @Configurable
        @Configurable.Range(min = 1, max = 128)
        @Configurable.Comment("config.gtlcore.option.ae2GraphPlannerMaxRequests.comment")
        public int ae2GraphPlannerMaxRequests = 96;

        @Configurable
        @Configurable.Range(min = 10000, max = Integer.MAX_VALUE)
        @Configurable.Comment("config.gtlcore.option.ae2GraphPlannerMaxSteps.comment")
        public int ae2GraphPlannerMaxSteps = 67108864;

        @Configurable
        @Configurable.Range(min = 0, max = Integer.MAX_VALUE)
        @Configurable.Comment("config.gtlcore.option.ae2GraphCompilerMaxSteps.comment")
        public int ae2GraphCompilerMaxSteps = 0;

        @Configurable
        @Configurable.Range(min = 0, max = Integer.MAX_VALUE)
        @Configurable.Comment("config.gtlcore.option.ae2GraphCachePreparationMaxSteps.comment")
        public int ae2GraphCachePreparationMaxSteps = 8192;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2GraphPlannerParallelWorkBudget.comment")
        public boolean ae2GraphPlannerParallelWorkBudget = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2GraphFallback.comment")
        public boolean ae2GraphFallback = true;

        @Configurable
        @Configurable.Range(min = 0, max = 86400000)
        @Configurable.Comment("config.gtlcore.option.ae2GraphFallbackTimeoutMs.comment")
        public int ae2GraphFallbackTimeoutMs = 0;

        @Configurable
        @Configurable.Range(min = 1, max = Integer.MAX_VALUE)
        @Configurable.Comment("config.gtlcore.option.ae2GraphFallbackMaxSteps.comment")
        public int ae2GraphFallbackMaxSteps = 131072;

        @Configurable
        @Configurable.Range(min = 1, max = 1024)
        @Configurable.Comment("config.gtlcore.option.ae2GraphFallbackMemoryMiB.comment")
        public int ae2GraphFallbackMemoryMiB = 16;

        @Configurable
        @Configurable.Range(min = 16, max = 1024)
        @Configurable.Comment("config.gtlcore.option.ae2GraphPlannerMemoryMiB.comment")
        public int ae2GraphPlannerMemoryMiB = 128;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2GraphPlannerParallelMemoryBudget.comment")
        public boolean ae2GraphPlannerParallelMemoryBudget = true;

        @Configurable
        @Configurable.Range(min = 1, max = 1024)
        @Configurable.Comment("config.gtlcore.option.ae2GraphPlannerWorkerMemoryMiB.comment")
        public int ae2GraphPlannerWorkerMemoryMiB = 32;

        @Configurable
        @Configurable.Range(min = 16, max = 16384)
        @Configurable.Comment("config.gtlcore.option.ae2GraphGlobalMemoryMiB.comment")
        public int ae2GraphGlobalMemoryMiB = 512;

        @Configurable
        @Configurable.Range(min = 0, max = 4096)
        @Configurable.Comment("config.gtlcore.option.ae2GraphCacheMemoryMiB.comment")
        public int ae2GraphCacheMemoryMiB = 256;

        @Configurable
        @Configurable.Range(min = 100, max = 20000)
        @Configurable.Comment("config.gtlcore.option.ae2GraphSnapshotMicros.comment")
        public int ae2GraphSnapshotMicros = 2000;

        @Configurable
        @Configurable.Range(min = 64, max = 65536)
        @Configurable.Comment("config.gtlcore.option.ae2GraphSliceSteps.comment")
        public int ae2GraphSliceSteps = 4096;

        @Configurable
        @Configurable.Range(min = 100, max = 20000)
        @Configurable.Comment("config.gtlcore.option.ae2GraphSliceMicros.comment")
        public int ae2GraphSliceMicros = 2000;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2PatternProviderAutoExpandDefault.comment")
        public boolean ae2PatternProviderAutoExpandDefault = false;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableVirtualIngredientAutoBridge.comment")
        public boolean enableVirtualIngredientAutoBridge = true;

        @Configurable
        @Configurable.Range(min = 5, max = 200)
        @Configurable.Comment("config.gtlcore.option.virtualIngredientScanIntervalTicks.comment")
        public int virtualIngredientScanIntervalTicks = 20;
    }

    public static class PerformanceOptions {

        @Configurable
        @Configurable.Range(min = 1)
        @Configurable.Comment("config.gtlcore.option.machineMonitorStructureBlocksPerTick.comment")
        public int machineMonitorStructureBlocksPerTick = 16 * 16;

        @Configurable
        @Configurable.Range(min = 1, max = 20)
        @Configurable.Comment("config.gtlcore.option.machineMonitorUpdatesPerSecond.comment")
        public int machineMonitorUpdatesPerSecond = 5;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.multiblockRetryBackoff.comment")
        public boolean multiblockRetryBackoff = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.multiblockRetryMaxSeconds.comment")
        @Configurable.Range(min = 1, max = Integer.MAX_VALUE)
        public int multiblockRetryMaxSeconds = 10;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2CraftingServiceUpdateInterval.comment")
        @Configurable.Range(min = 1, max = 16)
        public int ae2CraftingServiceUpdateInterval = 4;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2StorageServiceUpdateInterval.comment")
        @Configurable.Range(min = 1, max = 16)
        public int ae2StorageServiceUpdateInterval = 8;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableMachineStartupTickBudget.comment")
        public boolean enableMachineStartupTickBudget = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.machineStartupTickBudgetPerLevel.comment")
        @Configurable.Range(min = 1, max = 4096)
        public int machineStartupTickBudgetPerLevel = DEFAULT_MACHINE_STARTUP_TICK_BUDGET_PER_LEVEL;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.machineStartupAeTickBudgetPerLevel.comment")
        @Configurable.Range(min = 1, max = 4096)
        public int machineStartupAeTickBudgetPerLevel = DEFAULT_MACHINE_STARTUP_AE_TICK_BUDGET_PER_LEVEL;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.machineStartupTickTimeBudgetMillis.comment")
        @Configurable.Range(min = 1, max = 50)
        public int machineStartupTickTimeBudgetMillis = DEFAULT_MACHINE_STARTUP_TICK_TIME_BUDGET_MILLIS;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.optimizeGtceuJeiRegistration.comment")
        public boolean optimizeGtceuJeiRegistration = true;
    }

    public static class GraphicsOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableSmoothAnimations.comment")
        public boolean enableSmoothAnimations = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.multiblockPreview.comment")
        public PreviewOptions multiblockPreview = new PreviewOptions();

        @Configurable
        @Configurable.Comment("config.gtlcore.option.socketPreview.comment")
        public SocketPreviewOptions socketPreview = new SocketPreviewOptions();

        @Configurable
        @Configurable.Comment("config.gtlcore.option.bloom.comment")
        public BloomOptions bloom = new BloomOptions();
    }

    public static class DiagnosticsOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.multiblockRetryLogging.comment")
        public boolean multiblockRetryLogging = false;

        @Configurable
        public DebugLoggingOptions debugLogging = new DebugLoggingOptions();

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2GraphDiagnosticLogging.comment")
        public boolean ae2GraphDiagnosticLogging = false;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2StorageGraphShadow.comment")
        public boolean ae2StorageGraphShadow = false;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.ae2StorageGraphLogging.comment")
        public boolean ae2StorageGraphLogging = false;
    }

    public static class InteractionOptions {

        @Configurable
        @Configurable.Range(min = 100, max = 5000)
        @Configurable.Comment("config.gtlcore.option.ae2CgseNextProgressMs.comment")
        public int ae2CgseNextProgressMs = 500;

        @Configurable
        @Configurable.Range(min = 0, max = 60000)
        @Configurable.Comment("config.gtlcore.option.ae2CgseNextRateDelayMs.comment")
        public int ae2CgseNextRateDelayMs = 500;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.blackBlockList.comment")
        @Configurable.Synchronized
        public String[] blackBlockList = { "ae2:cable_bus", "minecraft:grass_block" };
    }

    public static class PreviewOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.orbitSensitivity.comment")
        @Configurable.Range(min = 0, max = 180)
        // Blender's default turntable sensitivity, in degrees per UI pixel.
        public double orbitSensitivity = 0.4;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.enabled.comment")
        public boolean enabled = true;
        @Configurable
        @Configurable.Comment("config.gtlcore.option.minPositions.comment")
        @Configurable.Range(min = 1, max = 1048576)
        public int minPositions = 512;
        @Configurable
        @Configurable.Comment("config.gtlcore.option.workers.comment")
        @Configurable.Range(min = 1, max = 4)
        public int workers = Math.min(2, Math.max(1, Runtime.getRuntime().availableProcessors() / 4));
        @Configurable
        @Configurable.Comment("config.gtlcore.option.frameBudgetMs.comment")
        @Configurable.Range(min = 1, max = 12)
        public int frameBudgetMs = 3;
        @Configurable
        @Configurable.Comment("config.gtlcore.option.cacheMb.comment")
        @Configurable.Range(min = 0, max = 1024)
        public int cacheMb = 192;
    }

    public static class SocketPreviewOptions {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.socketPreviewEnabled.comment")
        public boolean socketPreviewEnabled = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.socketPreviewRenderRange.comment")
        @Configurable.Range(min = 1, max = MAX_SOCKET_PREVIEW_RENDER_RANGE)
        public int socketPreviewRenderRange = DEFAULT_SOCKET_PREVIEW_RENDER_RANGE;
    }

    public static class DebugLoggingOptions {

        @Configurable
        @Configurable.Range(min = 1, max = 60000)
        public int gtceuJeiSlowRecipeTypeWarningMillis = DEFAULT_GTCEU_JEI_SLOW_RECIPE_TYPE_WARNING_MILLIS;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableAe2ManualCraftingInventoryLockLogging.comment")
        public boolean enableAe2ManualCraftingInventoryLockLogging = false;
        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableMaxFastCalculationLogging.comment")
        public boolean enableMaxFastCalculationLogging = false;
        @Configurable
        @Configurable.Comment("config.gtlcore.option.enableBatchProcessingLogging.comment")
        public boolean enableBatchProcessingLogging = false;
    }
}
