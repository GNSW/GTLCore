package org.gtlcore.gtlcore.common.item.manipulator;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.manipulator.ManipulatorNetwork;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import appeng.api.stacks.AEKey;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID)
public final class ManipulatorSavedData extends SavedData {

    public record PackedPatternBuffer(
                                      ResourceLocation blockId,
                                      ManipulatorSnapshot snapshot,
                                      @Nullable UUID wirelessFreq,
                                      long byteSize) {}

    private final Map<UUID, ManipulatorTask> tasks = new LinkedHashMap<>();
    private int firstTask;
    private final Map<UUID, PackedPatternBuffer> packedBuffers = new LinkedHashMap<>();
    private final ListTag unreadableTasks = new ListTag();
    private final ListTag unreadableBuffers = new ListTag();
    private long packedBufferBytes = 0L;
    private static ServerLevel captureLevel;
    private static BlockPos capturePos;
    private static boolean discardOre;
    private static Map<AEKey, Long> captured;

    public static ManipulatorSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(ManipulatorSavedData::load, ManipulatorSavedData::new, "gtlcore_manipulator");
    }

    private static ManipulatorSavedData load(CompoundTag tag) {
        var data = new ManipulatorSavedData();
        readEntries(tag, "Tasks", data.unreadableTasks, entry -> {
            var task = new ManipulatorTask(data, entry);
            if (data.tasks.putIfAbsent(task.id, task) != null) throw new IllegalArgumentException("Duplicate task id");
        });
        readEntries(tag, "PackedBuffers", data.unreadableBuffers, entry -> {
            ResourceLocation blockId = ResourceLocation.tryParse(entry.getString("BlockId"));
            if (blockId == null || !entry.contains("BlockId", Tag.TAG_STRING) || !entry.contains("Snapshot", Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException("Invalid packed buffer block or snapshot");
            }
            ManipulatorSnapshot snapshot = ManipulatorSnapshot.read(entry.getCompound("Snapshot"));
            UUID wirelessFreq = entry.contains("WirelessFreq") ? entry.getUUID("WirelessFreq") : null;
            long byteSize = snapshot.save().sizeInBytes();
            if (data.packedBuffers.putIfAbsent(entry.getUUID("Id"), new PackedPatternBuffer(blockId, snapshot, wirelessFreq, byteSize)) != null)
                throw new IllegalArgumentException("Duplicate packed buffer id");
            data.packedBufferBytes += byteSize;
        });
        for (Tag t : data.unreadableBuffers) data.packedBufferBytes += ((CompoundTag) t).getCompound("Snapshot").sizeInBytes();
        return data;
    }

    // Let each record retry on the next load. A decoder failure escaping here would replace the whole SavedData.
    private static void readEntries(CompoundTag tag, String name, ListTag unreadable, Consumer<CompoundTag> read) {
        ListTag entries = tag.getList(name, Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            try {
                read.accept(entry);
            } catch (RuntimeException exception) {
                unreadable.add(entry);
                GTLCore.LOGGER.error("Failed to load gtlcore_manipulator {}[{}] id={}, retaining original NBT",
                        name, i, entry.hasUUID("Id") ? entry.getUUID("Id") : entry.get("Id"), exception);
            }
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        tasks.values().forEach(task -> list.add(task.save()));
        list.addAll(unreadableTasks);
        tag.put("Tasks", list);

        ListTag packed = new ListTag();
        packedBuffers.forEach((id, record) -> {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Id", id);
            entry.putString("BlockId", record.blockId().toString());
            entry.put("Snapshot", record.snapshot().save());
            if (record.wirelessFreq() != null) {
                entry.putUUID("WirelessFreq", record.wirelessFreq());
            }
            packed.add(entry);
        });
        packed.addAll(unreadableBuffers);
        tag.put("PackedBuffers", packed);
        return tag;
    }

    public boolean canStorePackedBuffer(long entryBytes) {
        long limit = ConfigHolder.INSTANCE.manipulator.maxSnapshotBytes;
        return entryBytes > 0 && entryBytes <= limit && packedBufferBytes <= limit - entryBytes;
    }

    public UUID putPackedBuffer(
                                ResourceLocation blockId,
                                ManipulatorSnapshot snapshot,
                                @Nullable UUID wirelessFreq,
                                long entryBytes) {
        UUID id = UUID.randomUUID();
        packedBuffers.put(id, new PackedPatternBuffer(blockId, snapshot, wirelessFreq, entryBytes));
        packedBufferBytes += entryBytes;
        setDirty();
        return id;
    }

    @Nullable
    public PackedPatternBuffer takePackedBuffer(UUID id) {
        PackedPatternBuffer record = packedBuffers.remove(id);
        if (record == null) {
            return null;
        }
        packedBufferBytes = Math.max(0L, packedBufferBytes - record.byteSize());
        setDirty();
        return record;
    }

    public void restorePackedBuffer(UUID id, PackedPatternBuffer record) {
        if (record == null) {
            return;
        }
        PackedPatternBuffer previous = packedBuffers.put(id, record);
        if (previous == null) {
            packedBufferBytes += record.byteSize();
        } else {
            packedBufferBytes = Math.max(0L, packedBufferBytes - previous.byteSize() + record.byteSize());
        }
        setDirty();
    }

    public ManipulatorTask task(ServerPlayer player, ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null) return null;
        ManipulatorTask task = tag.hasUUID("ManipulatorTask") ? tasks.get(tag.getUUID("ManipulatorTask")) : null;
        return task != null && task.owner.equals(player.getUUID()) && tag.hasUUID("ManipulatorId") && task.toolId.equals(tag.getUUID("ManipulatorId")) ? task : null;
    }

    private static long deadline() {
        return System.nanoTime() + ConfigHolder.INSTANCE.manipulator.tickBudgetMillis * 1_000_000L;
    }

    /** Claim only the owner's detached, paused jobs. Keep the original tool's plan and undo journal. */
    void recoverEscrow(ServerPlayer player, ItemStack tool) {
        var grid = ManipulatorNetwork.grid(player, tool);
        long deadline = deadline();
        boolean found = false;
        boolean pending = false;
        for (var task : tasks.values()) {
            if (!task.owner.equals(player.getUUID()) || !task.paused || task.escrow.isEmpty() || !findTool(player, task.toolId).isEmpty()) continue;
            found = true;
            task.refund(player, grid, deadline);
            pending |= !task.escrow.isEmpty();
        }
        player.displayClientMessage(Component.translatable(!found ? "mm.status.recover_empty" :
                pending ? "mm.status.recover_pending" : "mm.status.recovered"), true);
    }

    public void start(ServerPlayer player, ItemStack stack, int planMode) {
        CompoundTag tag = stack.getOrCreateTag();
        for (Tag t : unreadableTasks) {
            CompoundTag entry = (CompoundTag) t;
            if (tag.hasUUID("ManipulatorTask") && tag.get("ManipulatorTask").equals(entry.get("Id")) ||
                    tag.hasUUID("ManipulatorId") && tag.get("ManipulatorId").equals(entry.get("Tool"))) {
                tag.putString("ManipulatorStatus", "mm.error.saved_data");
                player.displayClientMessage(Component.translatable("mm.error.saved_data"), true);
                return;
            }
        }
        if (!tag.hasUUID("ManipulatorId")) tag.putUUID("ManipulatorId", UUID.randomUUID());
        ManipulatorTask previous = task(player, stack);
        ManipulatorSettings settings = ManipulatorSettings.read(stack);
        if (previous != null && !previous.cancelled && !previous.finished() && planMode == 0) {
            previous.resume();
            org.gtlcore.gtlcore.GTLCore.LOGGER.info("manipulator start: resume={} cursor={}/{} message={} settingsChanged={}",
                    previous.id, previous.cursor, previous.operationCount(), previous.message,
                    !settings.save().equals(previous.settings.save()));
            return;
        }
        try {
            validate(player, settings);
            if (previous != null) {
                previous.cancel();
                previous.refund(player, ManipulatorNetwork.grid(player, stack), deadline());
                if (!previous.escrow.isEmpty()) {
                    player.displayClientMessage(Component.translatable("mm.error.refund"), true);
                    return;
                }
                previous.disconnect();
                tasks.remove(previous.id);
            }
            var task = new ManipulatorTask(this, player, stack, settings, planMode);
            tasks.put(task.id, task);
            tag.putUUID("ManipulatorTask", task.id);
            org.gtlcore.gtlcore.GTLCore.LOGGER.info("manipulator start: id={} mode={} volume={} plan={} resume=false",
                    task.id, settings.mode, settings.volume(), planMode);
            setDirty();
        } catch (IllegalArgumentException | ArithmeticException exception) {
            // 拒绝启动时把原因写到工具状态里：actionbar 一闪而过，tooltip 会一直显示上一次的"已暂停"
            String error = exception instanceof ArithmeticException ? "mm.error.overflow" : exception.getMessage();
            tag.putString("ManipulatorStatus", error);
            org.gtlcore.gtlcore.GTLCore.LOGGER.info("manipulator start rejected: {} volume={} mode={} target={}",
                    error, settings.a != null && settings.b != null ? settings.volume() : 0, settings.mode, settings.hasTarget());
            player.displayClientMessage(Component.translatable(error), true);
        }
    }

    private static void validate(ServerPlayer player, ManipulatorSettings s) {
        if (s.a == null || s.b == null || s.template() && !s.hasTarget()) throw new IllegalArgumentException("mm.error.selection");
        if (!s.dimension.equals(player.level().dimension().location().toString())) throw new IllegalArgumentException("mm.error.dimension");
        if (s.template() && s.pasteA != null && s.pasteB != null &&
                !s.targetSize().equals(ManipulatorGeometry.extent(s)))
            throw new IllegalArgumentException("mm.error.target_size");
        long count = s.volume();
        if (count <= 0) throw new IllegalArgumentException("mm.error.size");
        if (s.template()) for (int repeat : s.repeat) count = Math.multiplyExact(count, repeat);
        if (count > ConfigHolder.INSTANCE.manipulator.maxBlocks) throw new IllegalArgumentException("mm.error.size");
        if (s.template()) {
            for (int axis = 0; axis < 3; axis++) if (s.repeat[axis] > 1 && s.spacing[axis] < 0) throw new IllegalArgumentException("mm.error.overlap");
        }
        if (s.mode == ManipulatorSettings.Mode.MOVE) {
            for (int repeat : s.repeat) if (repeat != 1) throw new IllegalArgumentException("mm.error.move_array");
            BlockPos first = ManipulatorGeometry.target(BlockPos.ZERO, 0, s);
            BlockPos last = first.offset(ManipulatorGeometry.extent(s)).offset(-1, -1, -1);
            BlockPos sourceLast = s.min().offset(s.size()).offset(-1, -1, -1);
            if (first.getX() <= sourceLast.getX() && last.getX() >= s.min().getX() && first.getY() <= sourceLast.getY() && last.getY() >= s.min().getY() && first.getZ() <= sourceLast.getZ() && last.getZ() >= s.min().getZ()) throw new IllegalArgumentException("mm.error.overlap");
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        var data = get(server);
        if (data.tasks.isEmpty()) return;
        // Rotate the first task so a busy builder cannot consume every tick's shared deadline.
        var tasks = List.copyOf(data.tasks.values());
        int first = data.firstTask % tasks.size();
        data.firstTask = (first + 1) % tasks.size();
        long deadline = deadline();
        for (int i = 0; i < tasks.size(); i++) {
            var task = tasks.get((first + i) % tasks.size());
            ServerPlayer player = server.getPlayerList().getPlayer(task.owner);
            if (player == null) {
                task.disconnect();
                continue;
            }
            ItemStack tool = findTool(player, task.toolId);
            if (tool.isEmpty()) {
                if (!task.paused) {
                    task.paused = true;
                    task.status("mm.status.tool_missing");
                }
                task.disconnect();
                continue;
            }
            task.tick(player, tool, deadline);
            // 扫描阶段 operations 为空，只报 completed/operationCount 就是一直停在 0/0，看不出还在推进
            boolean scanning = !task.ready && !task.cancelled;
            long progress = scanning ? task.scan : task.completed();
            long total = scanning ? task.scanTotal() : task.operationCount();
            String status = task.unsupportedBlocks && (!task.paused || "mm.status.done".equals(task.message)) ?
                    "mm.error.unsupported_blocks|" + progress + "/" + total :
                    task.message + " " + progress + "/" + total;
            if (task.failure != null) status += " @ " + task.failure.toShortString();
            if (!tool.getOrCreateTag().getString("ManipulatorStatus").equals(status)) {
                tool.getOrCreateTag().putString("ManipulatorStatus", status);
                player.getInventory().setChanged();
            }
        }
    }

    private static ItemStack findTool(ServerPlayer player, UUID id) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.is(GTLItems.MATTER_MANIPULATOR.get()) && stack.hasTag() && stack.getTag().hasUUID("ManipulatorId") && stack.getTag().getUUID("ManipulatorId").equals(id)) return stack;
        }
        return ItemStack.EMPTY;
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        var data = get(event.getServer());
        data.setDirty();
        data.tasks.values().forEach(ManipulatorTask::disconnect);
        endCapture();
    }

    public static void captureDrops(ServerLevel level, BlockPos pos, Map<AEKey, Long> output) {
        captureLevel = level;
        capturePos = pos;
        captured = output;
        discardOre = level.getBlockState(pos).is(Tags.Blocks.ORES);
    }

    public static void endCapture() {
        captureLevel = null;
        capturePos = null;
        captured = null;
    }

    @SubscribeEvent
    public static void drops(EntityJoinLevelEvent event) {
        if (captured == null || event.getLevel() != captureLevel || !captureLevel.getServer().isSameThread()) return;
        BlockPos pos = event.getEntity().blockPosition();
        if (!pos.equals(capturePos) && !ManipulatorUndo.capturingChange(captureLevel, pos))
            return;
        if (event.getEntity() instanceof ItemEntity item) {
            boolean discard = ManipulatorUndo.capturing(captureLevel) ? ManipulatorUndo.discardDrops(captureLevel, item.blockPosition()) : discardOre;
            if (!discard) ManipulatorResources.add(captured, item.getItem());
            event.setCanceled(true);
        } else if (event.getEntity() instanceof ExperienceOrb) event.setCanceled(true);
    }
}
