package org.gtlcore.gtlcore.network;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.api.pattern.AdvancedBlockPattern;
import org.gtlcore.gtlcore.client.terminal.GtlTerminalClient;
import org.gtlcore.gtlcore.common.item.GtlTerminalConfig;
import org.gtlcore.gtlcore.common.item.GtlTerminalHotbar;
import org.gtlcore.gtlcore.common.item.GtlTerminalItem;
import org.gtlcore.gtlcore.common.item.TerminalShortcuts;
import org.gtlcore.gtlcore.integration.ae2.TerminalAeLinks;
import org.gtlcore.gtlcore.integration.ae2.TerminalAeNetworkInfo;
import org.gtlcore.gtlcore.integration.ae2.TerminalAeNetworkInfo.Hatch;
import org.gtlcore.gtlcore.integration.terminal.TerminalAccess;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingSwapItemsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID)
public final class GtlTerminalHotbarPackets {

    private static final String VERSION = "6";
    private static final int SCAN_RANGE = 16;
    private static final int MAX_RESULTS = 4096;
    private static final int DIRECTORY_TTL = 20 * 60;
    // Neither pending packets nor cached directories hold a strong reference to a player or grid.
    private static final Map<ServerPlayer, AeState> AE_STATES = new WeakHashMap<>();
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(GTLCore.id("terminal_hotbar"),
            () -> VERSION, GtlTerminalHotbarPackets::accepts, GtlTerminalHotbarPackets::accepts);

    private GtlTerminalHotbarPackets() {}

    private static boolean accepts(String version) {
        return VERSION.equals(version) || NetworkRegistry.ABSENT.equals(version) || NetworkRegistry.ACCEPTVANILLA.equals(version);
    }

    public static void register() {
        CHANNEL.registerMessage(0, Select.class, (packet, buffer) -> buffer.writeBoolean(packet.terminal()),
                buffer -> new Select(buffer.readBoolean()), (packet, supplier) -> {
                    var context = supplier.get();
                    context.enqueueWork(() -> {
                        var player = context.getSender();
                        if (player == null) return;
                        var hotbar = GtlTerminalHotbar.of(player.getInventory());
                        boolean selected = packet.terminal() && player.isAlive() && !player.isSpectator();
                        if (hotbar.gtlcore$isTerminalSelected() == selected) {
                            if (packet.terminal() != selected) syncSelection(player);
                            return;
                        }
                        if (player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND) {
                            player.stopUsingItem();
                        }
                        hotbar.gtlcore$setTerminalSelected(selected);
                        player.resetLastActionTime();
                        if (packet.terminal() != selected) syncSelection(player);
                    });
                    context.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, Edit.class, (packet, buffer) -> {
            buffer.writeUtf(packet.key(), 24);
            buffer.writeInt(packet.value());
        }, buffer -> new Edit(buffer.readUtf(24), buffer.readInt()), (packet, supplier) -> {
            var context = supplier.get();
            context.enqueueWork(() -> {
                ServerPlayer player = context.getSender();
                if (player == null) return;
                if (canEdit(player)) {
                    var config = GtlTerminalConfig.get(player);
                    if ("ShareAeEnabled".equals(packet.key())) TerminalAeLinks.refresh(player, config);
                    config.update(packet.key(), packet.value());
                    if ("AeEnabled".equals(packet.key())) {
                        if (config.aeEnabled()) TerminalAeLinks.refresh(player, config);
                        else aeState(player).requests.cancelConnect();
                    }
                }
                // Echo rejected edits too, so optimistic client state cannot outlive a rejected action.
                sync(player);
            });
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(2, State.class, (packet, buffer) -> {
            buffer.writeNbt(packet.tag());
            buffer.writeOptional(packet.terminal(), (buf, selected) -> buf.writeBoolean(selected));
        }, buffer -> new State(buffer.readNbt(), buffer.readOptional(buf -> buf.readBoolean())), (packet, supplier) -> {
            var context = supplier.get();
            context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.receive(packet)));
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(3, Scan.class, (packet, buffer) -> {}, buffer -> new Scan(), (packet, supplier) -> {
            var context = supplier.get();
            context.enqueueWork(() -> {
                ServerPlayer player = context.getSender();
                if (player != null) aeState(player).requests.requestScan();
            });
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(4, ScanResult.class, (packet, buffer) -> {
            buffer.writeVarInt(packet.nodes().size());
            for (GlobalPos pos : packet.nodes()) writePos(buffer, pos);
        }, buffer -> {
            int count = buffer.readVarInt();
            if (count < 0 || count > MAX_RESULTS) throw new IllegalArgumentException("Invalid AE scan result size");
            var nodes = new ArrayList<GlobalPos>(count);
            for (int i = 0; i < count; i++) nodes.add(readPos(buffer));
            return new ScanResult(nodes);
        }, (packet, supplier) -> {
            var context = supplier.get();
            context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.receiveScan(packet)));
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(5, Connect.class, (packet, buffer) -> {
            buffer.writeBoolean(packet.enabled());
            buffer.writeBoolean(packet.pos() != null);
            if (packet.pos() != null) writePos(buffer, packet.pos());
        }, buffer -> {
            boolean enabled = buffer.readBoolean();
            GlobalPos pos = buffer.readBoolean() ? readPos(buffer) : null;
            return new Connect(enabled, pos);
        }, (packet, supplier) -> {
            var context = supplier.get();
            context.enqueueWork(() -> {
                ServerPlayer player = context.getSender();
                if (player == null || !canEdit(player) || (packet.enabled() && packet.pos() == null)) return;
                var config = GtlTerminalConfig.get(player);
                if (!config.aeEnabled()) return;
                // Clear the binding at once. A newer request also supersedes a queued connect.
                if (!packet.enabled()) config.setAeNode(null);
                aeState(player).requests.requestConnect(packet);
            });
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(6, Inspect.class, (packet, buffer) -> {
            writePos(buffer, packet.pos());
            buffer.writeVarInt(packet.requestId());
            buffer.writeVarInt(packet.offset());
        }, buffer -> new Inspect(readPos(buffer), buffer.readVarInt(), buffer.readVarInt()), (packet, supplier) -> {
            var context = supplier.get();
            context.enqueueWork(() -> {
                var player = context.getSender();
                if (player == null || packet.offset() < 0) return;
                aeState(player).requests.requestInspect(packet);
            });
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(7, Info.class, Info::write, Info::read,
                (packet, supplier) -> {
                    var context = supplier.get();
                    context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> Client.receiveInfo(packet)));
                    context.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(8, Rename.class, (packet, buffer) -> {
            writePos(buffer, packet.pos());
            buffer.writeUtf(packet.name(), GtlTerminalConfig.MAX_AE_NAME);
        }, buffer -> new Rename(readPos(buffer), buffer.readUtf(GtlTerminalConfig.MAX_AE_NAME)), (packet, supplier) -> {
            var context = supplier.get();
            context.enqueueWork(() -> {
                var player = context.getSender();
                if (player == null || !canEdit(player)) return;
                var config = GtlTerminalConfig.get(player);
                if (config.aeEnabled() && (config.savedAeNetworks().contains(packet.pos()) ||
                        accessibleNode(player, config, packet.pos()) != null)) {
                    config.renameAe(packet.pos(), packet.name());
                }
                sync(player);
            });
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(9, Assign.class, (packet, buffer) -> {
            buffer.writeVarInt(packet.slot());
            buffer.writeUtf(packet.id(), TerminalShortcuts.MAX_ID);
        }, buffer -> new Assign(buffer.readVarInt(), buffer.readUtf(TerminalShortcuts.MAX_ID)), (packet, supplier) -> {
            var context = supplier.get();
            context.enqueueWork(() -> {
                var player = context.getSender();
                if (player == null) return;
                if (canEdit(player)) GtlTerminalConfig.get(player).assignShortcut(packet.slot(), packet.id());
                sync(player);
            });
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(10, Forget.class, (packet, buffer) -> writePos(buffer, packet.pos()),
                buffer -> new Forget(readPos(buffer)), (packet, supplier) -> {
                    var context = supplier.get();
                    context.enqueueWork(() -> {
                        var player = context.getSender();
                        if (player == null) return;
                        if (canEdit(player)) {
                            aeState(player).requests.cancelConnect();
                            GtlTerminalConfig.get(player).forgetAe(packet.pos());
                        }
                        sync(player);
                    });
                    context.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    public static boolean available(Connection connection) {
        return connection != null && connection.channel() != null && CHANNEL.isRemotePresent(connection);
    }

    public static void select(boolean terminal) {
        CHANNEL.sendToServer(new Select(terminal));
    }

    public static void assignShortcut(int slot, String id) {
        if (clientTerminalReady() && GtlTerminalConfig.get(Minecraft.getInstance().player).assignShortcut(slot, id)) {
            CHANNEL.sendToServer(new Assign(slot, id));
        }
    }

    public static void forgetAe(GlobalPos pos) {
        if (clientTerminalReady()) CHANNEL.sendToServer(new Forget(pos));
    }

    public static void selectShortcut(int slot) {
        update("Selected", slot);
    }

    public static void update(String key, int value) {
        Client.edit(key, value);
    }

    public static void scanAe() {
        if (clientTerminalReady()) CHANNEL.sendToServer(new Scan());
    }

    public static void connectAe(GlobalPos pos) {
        if (clientTerminalReady()) CHANNEL.sendToServer(new Connect(true, pos));
    }

    public static void disconnectAe() {
        if (clientTerminalReady()) CHANNEL.sendToServer(new Connect(false, null));
    }

    public static boolean requestAeInfo(GlobalPos pos, int requestId, int offset) {
        if (!clientTerminalReady()) return false;
        CHANNEL.sendToServer(new Inspect(pos, requestId, offset));
        return true;
    }

    public static void renameAe(GlobalPos pos, String name) {
        if (clientTerminalReady()) CHANNEL.sendToServer(new Rename(pos, name));
    }

    private static boolean clientTerminalReady() {
        var player = Minecraft.getInstance().player;
        return player != null && player.getMainHandItem().getItem() instanceof GtlTerminalItem &&
                available(player.connection.getConnection());
    }

    private static final class Client {

        private static void edit(String key, int value) {
            var player = Minecraft.getInstance().player;
            if (player == null || !(player.getMainHandItem().getItem() instanceof GtlTerminalItem) ||
                    !available(player.connection.getConnection()))
                return;
            // Make the selected operation immediately usable. The server validates and echoes its own state.
            if (GtlTerminalConfig.get(player).update(key, value)) CHANNEL.sendToServer(new Edit(key, value));
        }

        private static void receive(State packet) {
            var player = Minecraft.getInstance().player;
            if (player != null && packet.tag() != null) {
                packet.terminal().ifPresent(selected -> GtlTerminalHotbar.of(player.getInventory()).gtlcore$setTerminalSelected(selected));
                GtlTerminalConfig.receive(player, packet.tag());
                GtlTerminalClient.receiveTerminalState();
            }
        }

        private static void receiveScan(ScanResult packet) {
            GtlTerminalClient.receiveAeScan(packet.nodes());
        }

        private static void receiveInfo(Info packet) {
            GtlTerminalClient.receiveAeInfo(packet.pos(), packet.requestId(), packet.data());
        }
    }

    // Ordinary edit acknowledgements must never undo a more recent local hotbar change.
    public static void sync(Player player) {
        sync(player, Optional.empty());
    }

    private static void syncSelection(Player player) {
        sync(player, Optional.of(GtlTerminalHotbar.of(player.getInventory()).gtlcore$isTerminalSelected()));
    }

    private static void sync(Player player, Optional<Boolean> selected) {
        if (player instanceof ServerPlayer target && target.connection != null && available(target.connection.connection)) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> target), new State(GtlTerminalConfig.get(target).snapshot(), selected));
        }
    }

    private static boolean canEdit(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.getMainHandItem().getItem() instanceof GtlTerminalItem;
    }

    private static IGridNode validNode(ServerPlayer player, BlockPos pos) {
        var level = player.serverLevel();
        if (player.blockPosition().distSqr(pos) > SCAN_RANGE * SCAN_RANGE) return null;
        return nodeAt(player, level, pos);
    }

    private static IGridNode nodeAt(ServerPlayer player, Level level, BlockPos pos) {
        if (!TerminalAccess.canInteract(player, level, pos)) return null;
        var node = AdvancedBlockPattern.getGridNode(level.getBlockEntity(pos));
        return node != null && node.getGrid() != null ? node : null;
    }

    private static IGridNode accessibleNode(ServerPlayer player, GtlTerminalConfig config, GlobalPos pos) {
        if (config.savedAeNetworks().contains(pos)) return nodeAt(player, player.server.getLevel(pos.dimension()), pos.pos());
        return pos.dimension().equals(player.level().dimension()) ? validNode(player, pos.pos()) : null;
    }

    private static AeState aeState(ServerPlayer player) {
        return AE_STATES.computeIfAbsent(player, ignored -> new AeState());
    }

    private static void processRequests(ServerPlayer player, AeState state) {
        long tick = player.server.overworld().getGameTime();
        var requests = state.requests;
        if (state.directory != null && (tick - state.directory.collectedAt() >= DIRECTORY_TTL || !canEdit(player))) {
            state.directory = null;
        }
        if (requests.takeScan(tick)) {
            boolean enabled = canEdit(player) && GtlTerminalConfig.get(player).aeEnabled();
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new ScanResult(enabled ? scan(player) : List.of()));
        }
        var connect = requests.takeConnect(tick);
        if (connect != null) {
            var config = GtlTerminalConfig.get(player);
            if (connect.enabled() && canEdit(player) && config.aeEnabled()) {
                var node = accessibleNode(player, config, connect.pos());
                if (node != null) {
                    config.setAeNode(savedPosition(player, config, connect.pos(), node.getGrid()));
                    TerminalAeLinks.refresh(player, config);
                } else {
                    player.sendSystemMessage(Component.translatable("gtlcore.terminal.ae.connect_failed"));
                }
            }
            sync(player);
        }
        var inspect = requests.takeInspect(tick);
        if (inspect != null) {
            var config = GtlTerminalConfig.get(player);
            var node = canEdit(player) && config.aeEnabled() ? accessibleNode(player, config, inspect.pos()) : null;
            var info = node == null ? null : tryInspect(player, node.getGrid(), inspect, state, tick);
            if (node != null && info == null) {
                // A rebuild is cooling down. Retry with fresh permissions unless a newer request replaces it.
                requests.requestInspect(inspect);
                return;
            }
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Info(inspect.pos(), inspect.requestId(), info));
        }
    }

    /** Returns null only when a directory rebuild must wait for the next collection interval. */
    @Nullable
    private static TerminalAeNetworkInfo tryInspect(ServerPlayer player, IGrid grid, Inspect request, AeState state, long tick) {
        // Pairing only checks whether the target is accessible.
        if (request.requestId() == 0) return TerminalAeNetworkInfo.from(grid, List.of(), 0);
        var cached = state.directory;
        boolean canCollect = state.requests.canCollect(tick);
        if (cached != null && cached.grid().get() == grid && (!canCollect || cached.requestId() == request.requestId())) {
            var page = TerminalAeNetworkInfo.from(grid, cached.entries(), request.offset());
            if (page.canView(player)) {
                if (cached.requestId() != request.requestId()) {
                    state.directory = new HatchDirectory(request.requestId(), cached.grid(), cached.entries(), cached.collectedAt());
                }
                return page;
            }
        }
        if (!canCollect) return null;
        state.requests.collected(tick);
        var entries = TerminalAeNetworkInfo.collectHatches(grid, player);
        state.directory = new HatchDirectory(request.requestId(), new WeakReference<>(grid), entries, tick);
        return TerminalAeNetworkInfo.from(grid, entries, request.offset());
    }

    private static GlobalPos savedPosition(ServerPlayer player, GtlTerminalConfig config, GlobalPos requested, IGrid grid) {
        var saved = config.savedAeNetworks();
        if (saved.contains(requested)) return requested;
        for (GlobalPos pos : saved) {
            var node = nodeAt(player, player.server.getLevel(pos.dimension()), pos.pos());
            if (node != null && node.getGrid() == grid) return pos;
        }
        return requested;
    }

    private static List<GlobalPos> scan(ServerPlayer player) {
        var level = player.serverLevel();
        var center = player.blockPosition();
        var found = new LinkedHashMap<IGrid, BlockPos>();
        var saved = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<IGrid, Boolean>());
        for (var pos : GtlTerminalConfig.get(player).savedAeNetworks()) {
            var node = nodeAt(player, player.server.getLevel(pos.dimension()), pos.pos());
            if (node != null) saved.add(node.getGrid());
        }
        // Inspect only existing block entities in loaded chunks, without probing every block in the volume.
        for (int x = (center.getX() - SCAN_RANGE) >> 4; x <= (center.getX() + SCAN_RANGE) >> 4; x++) {
            for (int z = (center.getZ() - SCAN_RANGE) >> 4; z <= (center.getZ() + SCAN_RANGE) >> 4; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (BlockPos pos : chunk.getBlockEntities().keySet()) {
                    IGridNode node = validNode(player, pos);
                    if (node == null || saved.contains(node.getGrid())) continue;
                    found.merge(node.getGrid(), pos, (a, b) -> center.distSqr(a) <= center.distSqr(b) ? a : b);
                }
            }
        }
        return found.values().stream().sorted(Comparator.comparingDouble(center::distSqr)).limit(MAX_RESULTS)
                .map(pos -> GlobalPos.of(level.dimension(), pos)).toList();
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) TerminalAeLinks.refresh(player, GtlTerminalConfig.get(player));
        syncSelection(event.getEntity());
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        syncSelection(event.getEntity());
    }

    @SubscribeEvent
    public static void keepOutOfOffhand(LivingSwapItemsEvent.Hands event) {
        if (event.getEntity() instanceof Player player &&
                GtlTerminalHotbar.of(player.getInventory()).gtlcore$isTerminalSelected()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        syncSelection(event.getEntity());
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (!event.isWasDeath()) {
            var original = GtlTerminalHotbar.of(event.getOriginal().getInventory());
            GtlTerminalHotbar.of(event.getEntity().getInventory()).gtlcore$setTerminalSelected(original.gtlcore$isTerminalSelected());
        }
    }

    @SubscribeEvent
    public static void resetOnSpectating(TickEvent.PlayerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.player instanceof ServerPlayer player) {
            var state = AE_STATES.get(player);
            if (state != null) processRequests(player, state);
            if (player.tickCount % 20 == 0) {
                var config = GtlTerminalConfig.get(player);
                if (config.aeEnabled() && TerminalAeLinks.refresh(player, config)) sync(player);
            }
        }
        if (event.phase == TickEvent.Phase.START && (event.player.isSpectator() || !event.player.isAlive())) {
            var hotbar = GtlTerminalHotbar.of(event.player.getInventory());
            if (hotbar.gtlcore$isTerminalSelected()) {
                hotbar.gtlcore$setTerminalSelected(false);
                if (event.player instanceof ServerPlayer) syncSelection(event.player);
            }
        }
    }

    private record Select(boolean terminal) {}

    private record Edit(String key, int value) {}

    private record State(CompoundTag tag, Optional<Boolean> terminal) {}

    private record Assign(int slot, String id) {}

    private record Forget(GlobalPos pos) {}

    private record Scan() {}

    private record Connect(boolean enabled, GlobalPos pos) {}

    private record ScanResult(List<GlobalPos> nodes) {}

    private static final class AeState {

        private final TerminalAeRequests<Connect, Inspect> requests = new TerminalAeRequests<>();
        private HatchDirectory directory;
    }

    private record HatchDirectory(int requestId, WeakReference<IGrid> grid, List<Hatch> entries, long collectedAt) {}

    private record Inspect(GlobalPos pos, int requestId, int offset) {}

    private record Rename(GlobalPos pos, String name) {}

    private static void writePos(FriendlyByteBuf buffer, GlobalPos pos) {
        buffer.writeResourceLocation(pos.dimension().location());
        buffer.writeBlockPos(pos.pos());
    }

    private static GlobalPos readPos(FriendlyByteBuf buffer) {
        return GlobalPos.of(ResourceKey.create(Registries.DIMENSION, buffer.readResourceLocation()), buffer.readBlockPos());
    }

    private record Info(GlobalPos pos, int requestId, TerminalAeNetworkInfo data) {

        private void write(FriendlyByteBuf buffer) {
            buffer.writeGlobalPos(pos);
            buffer.writeVarInt(requestId);
            buffer.writeBoolean(data != null);
            if (data == null) return;
            buffer.writeVarInt(data.channels());
            buffer.writeDouble(data.stored());
            buffer.writeDouble(data.capacity());
            buffer.writeBoolean(data.creative());
            buffer.writeVarInt(data.totalHatches());
            buffer.writeVarInt(data.offset());
            // Consecutive entries usually share a dimension. Block IDs are synchronized by Forge.
            var dimension = pos.dimension();
            for (var hatch : data.hatches()) {
                boolean changed = !dimension.equals(hatch.pos().dimension());
                buffer.writeBoolean(changed);
                if (changed) {
                    dimension = hatch.pos().dimension();
                    buffer.writeResourceKey(dimension);
                }
                buffer.writeBlockPos(hatch.pos().pos());
                buffer.writeId(BuiltInRegistries.BLOCK, hatch.block());
            }
        }

        private static Info read(FriendlyByteBuf buffer) {
            var pos = buffer.readGlobalPos();
            int requestId = buffer.readVarInt();
            if (!buffer.readBoolean()) return new Info(pos, requestId, null);
            int channels = buffer.readVarInt();
            double stored = buffer.readDouble(), capacity = buffer.readDouble();
            boolean creative = buffer.readBoolean();
            int total = buffer.readVarInt(), offset = buffer.readVarInt();
            int count = TerminalAeNetworkInfo.windowSize(total, offset);
            var hatches = new ArrayList<Hatch>(count);
            var dimension = pos.dimension();
            for (int i = 0; i < count; ++i) {
                if (buffer.readBoolean()) dimension = buffer.readResourceKey(Registries.DIMENSION);
                var address = GlobalPos.of(dimension, buffer.readBlockPos());
                hatches.add(new Hatch(address, buffer.readById(BuiltInRegistries.BLOCK)));
            }
            return new Info(pos, requestId, new TerminalAeNetworkInfo(channels, stored, capacity, creative, total, offset, hatches));
        }
    }
}
