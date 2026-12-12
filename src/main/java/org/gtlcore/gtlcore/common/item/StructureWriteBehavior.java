package org.gtlcore.gtlcore.common.item;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.api.pattern.DebugBlockPattern;
import org.gtlcore.gtlcore.utils.DirectionalBlockStates;
import org.gtlcore.gtlcore.utils.Registries;

import com.gregtechceu.gtceu.api.block.MetaMachineBlock;
import com.gregtechceu.gtceu.api.gui.GuiTextures;
import com.gregtechceu.gtceu.api.item.ComponentItem;
import com.gregtechceu.gtceu.api.item.component.IItemUIFactory;
import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.pattern.util.RelativeDirection;
import com.gregtechceu.gtceu.common.block.LampBlock;

import com.lowdragmc.lowdraglib.gui.factory.HeldItemUIFactory;
import com.lowdragmc.lowdraglib.gui.modular.ModularUI;
import com.lowdragmc.lowdraglib.gui.texture.GuiTextureGroup;
import com.lowdragmc.lowdraglib.gui.texture.TextTexture;
import com.lowdragmc.lowdraglib.gui.widget.ButtonWidget;
import com.lowdragmc.lowdraglib.gui.widget.ImageWidget;
import com.lowdragmc.lowdraglib.gui.widget.LabelWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;
import com.lowdragmc.lowdraglib.utils.LocalizationUtils;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;

import com.google.common.base.Joiner;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public class StructureWriteBehavior implements IItemUIFactory {

    public static final StructureWriteBehavior INSTANCE = new StructureWriteBehavior();

    protected StructureWriteBehavior() {
        /**/
    }

    @Override
    public ModularUI createUI(HeldItemUIFactory.HeldItemHolder playerInventoryHolder,
                              Player entityPlayer) {
        var container = new WidgetGroup(8, 8, 160, 54);
        container
                .addWidget(new ImageWidget(4, 4, 152, 46, GuiTextures.DISPLAY))
                .addWidget(new LabelWidget(7, 7, () -> {
                    int x = 0;
                    int y = 0;
                    int z = 0;
                    if (getPos(playerInventoryHolder.getHeld()) != null) {
                        BlockPos[] blockPos = getPos(playerInventoryHolder.getHeld());
                        if (blockPos != null) {
                            x = 1 + blockPos[1].getX() - blockPos[0].getX();
                            y = 1 + blockPos[1].getY() - blockPos[0].getY();
                            z = 1 + blockPos[1].getZ() - blockPos[0].getZ();
                        }
                    }
                    return LocalizationUtils.format("structure_writer.structural_scale",
                            x, y, z);
                }).setTextColor(0xFAF9F6)).addWidget(new LabelWidget(7, 20, () -> {
                    var direction = getDir(playerInventoryHolder.getHeld());
                    var dirs = DebugBlockPattern.getDir(direction);
                    return LocalizationUtils.format("structure_writer.export_order",
                            dirs[0].name(),
                            dirs[1].name(),
                            dirs[2].name());
                }).setTextColor(0xFAF9F6));
        container.setBackground(GuiTextures.BACKGROUND_INVERSE);
        return new ModularUI(176, 120, playerInventoryHolder, entityPlayer)
                .background(GuiTextures.BACKGROUND)
                .widget(container)
                .widget(new ButtonWidget(
                        9,
                        91,
                        158,
                        20,
                        new GuiTextureGroup(
                                GuiTextures.BUTTON,
                                new TextTexture("structure_writer.export_log")),
                        clickData -> exportLog(playerInventoryHolder)))
                .widget(new ButtonWidget(
                        9,
                        68,
                        77,
                        20,
                        new GuiTextureGroup(
                                GuiTextures.BUTTON,
                                new TextTexture("structure_writer.rotate_x")),
                        clickData -> changeDirX(playerInventoryHolder)))
                .widget(new ButtonWidget(
                        90,
                        68,
                        77,
                        20,
                        new GuiTextureGroup(
                                GuiTextures.BUTTON,
                                new TextTexture("structure_writer.rotate_y")),
                        clickData -> changeDirY(playerInventoryHolder)));
    }

    private void exportLog(HeldItemUIFactory.HeldItemHolder playerInventoryHolder) {
        if (!(playerInventoryHolder.getPlayer() instanceof ServerPlayer)) return;
        ItemStack stack = playerInventoryHolder.getHeld();
        Level level = playerInventoryHolder.getPlayer().level();
        DebugBlockPattern blockPattern = capture(stack, level);
        if (blockPattern == null) return;
        BlockPos[] bounds = getPos(stack);
        RelativeDirection[] dirs = DebugBlockPattern.getDir(getDir(stack));
        char controllerSymbol = findControllerSymbol(level, bounds, blockPattern);
        String startDirs = "FactoryBlockPattern.start(RelativeDirection.%s, RelativeDirection.%s, RelativeDirection.%s)"
                .formatted(dirs[0].name(), dirs[1].name(), dirs[2].name());
        List<String> aisleLines = new ArrayList<>();
        for (String[] aisle : blockPattern.pattern) {
            aisleLines.add(".aisle(\"" + Joiner.on("\", \"").join(aisle) + "\")");
        }
        TreeMap<Character, BlockState> symbols = new TreeMap<>();
        blockPattern.stateLegend.forEach((state, symbol) -> symbols.put(symbol, state));

        // aisle 的朝向是 capture 里 changeDir 出来的，start(dirs) 必须一起写，否则粘过去会镜像。
        StringBuilder report = new StringBuilder();
        report.append("===== .aside 链=====\n");
        report.append("    public static final FactoryBlockPattern EXPORTED_STRUCTURE =\n");
        report.append("            ").append(startDirs).append("\n");
        for (int i = 0; i < aisleLines.size(); i++) {
            report.append("                    ").append(aisleLines.get(i))
                    .append(i + 1 == aisleLines.size() ? ";\n" : "\n");
        }
        report.append("===== .where 链 =====\n");
        appendWhereChain(report, symbols, controllerSymbol);
        if (controllerSymbol == 0) {
            report.append("!! 选区内没找到控制器（IMultiController），控制器那片要手动改成 controller(...)\n");
        }
        GTLCore.LOGGER.info(report.toString());
    }

    /** 按物品记录的选区重建 DebugBlockPattern（朝向已按物品方向重排）；选区不完整返回 null。 */
    @Nullable
    public static DebugBlockPattern capture(ItemStack stack, Level level) {
        BlockPos[] bounds = getPos(stack);
        if (bounds == null) return null;
        DebugBlockPattern blockPattern = new DebugBlockPattern(level,
                bounds[0].getX(), bounds[0].getY(), bounds[0].getZ(),
                bounds[1].getX(), bounds[1].getY(), bounds[1].getZ());
        Direction stackFacing = getDir(stack);
        RelativeDirection[] dirs = DebugBlockPattern.getDir(stackFacing);
        blockPattern.changeDir(dirs[0], dirs[1], dirs[2]);
        // 符号表跟着结构朝向转成相对方向，否则导出的是世界方向，换个朝向粘贴就不对了。
        Map<BlockState, Character> relative = new HashMap<>();
        blockPattern.stateLegend.forEach((state, symbol) -> relative.put(DirectionalBlockStates.toRelativeState(state, stackFacing), symbol));
        blockPattern.stateLegend = relative;
        return blockPattern;
    }

    /** 按符号顺序输出 core 的 .where 链；楼梯/活板门保留朝向、上下（活板门还有开合）。 */
    private static void appendWhereChain(StringBuilder out, TreeMap<Character, BlockState> symbols,
                                         char controllerSymbol) {
        for (Map.Entry<Character, BlockState> entry : symbols.entrySet()) {
            char symbol = entry.getKey();
            if (symbol == ' ') continue;
            out.append("                    .where(\"").append(symbol).append("\", ");
            BlockState state = entry.getValue();
            Block block = state.getBlock();
            if (symbol == controllerSymbol) {
                out.append("Predicates.controller(Predicates.blocks(definition.get())))\n");
            } else if (block instanceof StairBlock) {
                out.append("StairsPatternHelper.predicate(Registries.getBlock(\"")
                        .append(Registries.getBlockId(block))
                        .append("\"), RelativeDirection.")
                        .append(DirectionalBlockStates.toRelative(
                                state.getValue(BlockStateProperties.HORIZONTAL_FACING), Direction.NORTH)
                                .name())
                        .append(", ")
                        .append(state.getValue(BlockStateProperties.HALF) == Half.TOP)
                        .append("))\n");
            } else if (block instanceof TrapDoorBlock) {
                out.append("TrapdoorPatternHelper.predicate(Registries.getBlock(\"")
                        .append(Registries.getBlockId(block))
                        .append("\"), RelativeDirection.")
                        .append(DirectionalBlockStates.toRelative(
                                state.getValue(BlockStateProperties.HORIZONTAL_FACING), Direction.NORTH)
                                .name())
                        .append(", ")
                        .append(state.getValue(BlockStateProperties.HALF) == Half.TOP)
                        .append(", ")
                        .append(state.getValue(BlockStateProperties.OPEN))
                        .append("))\n");
            } else if (block instanceof SlabBlock) {
                out.append("SlabPatternHelper.predicate(Registries.getBlock(\"")
                        .append(Registries.getBlockId(block))
                        .append("\"), SlabType.")
                        .append(state.getValue(SlabBlock.TYPE).name())
                        .append(")\n");
            } else if (block instanceof LampBlock lamp) {
                out.append("LampPatternHelper.predicate(DyeColor.")
                        .append(lamp.color.name())
                        .append(", ")
                        .append(!lamp.bordered)
                        .append(", ")
                        .append(state.getValue(LampBlock.LIGHT))
                        .append(", ")
                        .append(state.getValue(LampBlock.INVERTED))
                        .append(", ")
                        .append(state.getValue(LampBlock.BLOOM))
                        .append("))\n");
            } else {
                out.append("Predicates.blocks(Registries.getBlock(\"")
                        .append(Registries.getBlockId(block))
                        .append("\")))\n");
            }
        }
        out.append("                    .build()\n");
    }

    /** 选区内控制器的符号；找不到返回 0。控制器只能靠 MetaMachine 判断，方块 ID 上看不出来。 */
    public static char findControllerSymbol(Level level, BlockPos[] bounds, DebugBlockPattern blockPattern) {
        Set<Block> machineBlocks = new HashSet<>();
        for (Block block : blockPattern.legend.keySet()) {
            if (block instanceof MetaMachineBlock) machineBlocks.add(block);
        }
        if (machineBlocks.isEmpty()) return 0;
        for (int x = bounds[0].getX(); x <= bounds[1].getX(); x++) {
            for (int y = bounds[0].getY(); y <= bounds[1].getY(); y++) {
                for (int z = bounds[0].getZ(); z <= bounds[1].getZ(); z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    Block block = level.getBlockState(pos).getBlock();
                    if (!machineBlocks.contains(block)) continue;
                    if (MetaMachine.getMachine(level, pos) instanceof IMultiController) {
                        Character symbol = blockPattern.legend.get(block);
                        return symbol != null ? symbol : 0;
                    }
                }
            }
        }
        return 0;
    }

    private void changeDirX(HeldItemUIFactory.HeldItemHolder playerInventoryHolder) {
        if (getPos(playerInventoryHolder.getHeld()) != null &&
                playerInventoryHolder.getPlayer() instanceof ServerPlayer) {
            ItemStack itemStack = playerInventoryHolder.getHeld();
            Direction direction = getDir(itemStack);
            direction = direction.getClockWise(Direction.Axis.X);
            setDir(itemStack, direction);
        }
    }

    private void changeDirY(HeldItemUIFactory.HeldItemHolder playerInventoryHolder) {
        if (getPos(playerInventoryHolder.getHeld()) != null &&
                playerInventoryHolder.getPlayer() instanceof ServerPlayer) {
            ItemStack itemStack = playerInventoryHolder.getHeld();
            Direction direction = getDir(itemStack);
            direction = direction.getClockWise(Direction.Axis.Y);
            setDir(itemStack, direction);
        }
    }

    public static boolean isItemStructureWriter(ItemStack stack) {
        if (stack.isEmpty()) return false;

        if (stack.getItem() instanceof ComponentItem item) {
            return item.getComponents().contains(INSTANCE);
        }
        return false;
    }

    public static Direction getDir(ItemStack stack) {
        CompoundTag tag = stack.getOrCreateTagElement("structure_writer");
        if (!tag.contains("dir")) return Direction.WEST;
        return Direction.byName(tag.getString("dir"));
    }

    public static void setDir(ItemStack stack, Direction dir) {
        CompoundTag tag = stack.getOrCreateTagElement("structure_writer");
        tag.putString("dir", dir.getName());
    }

    public static BlockPos[] getPos(ItemStack stack) {
        CompoundTag tag = stack.getOrCreateTagElement("structure_writer");
        if (!tag.contains("minX")) return null;
        return new BlockPos[] {
                new BlockPos(tag.getInt("minX"), tag.getInt("minY"), tag.getInt("minZ")),
                new BlockPos(tag.getInt("maxX"), tag.getInt("maxY"), tag.getInt("maxZ"))
        };
    }

    public static void addPos(ItemStack stack, BlockPos pos) {
        CompoundTag tag = stack.getOrCreateTagElement("structure_writer");
        if (!tag.contains("minX") || tag.getInt("minX") > pos.getX()) {
            tag.putInt("minX", pos.getX());
        }
        if (!tag.contains("maxX") || tag.getInt("maxX") < pos.getX()) {
            tag.putInt("maxX", pos.getX());
        }

        if (!tag.contains("minY") || tag.getInt("minY") > pos.getY()) {
            tag.putInt("minY", pos.getY());
        }
        if (!tag.contains("maxY") || tag.getInt("maxY") < pos.getY()) {
            tag.putInt("maxY", pos.getY());
        }

        if (!tag.contains("minZ") || tag.getInt("minZ") > pos.getZ()) {
            tag.putInt("minZ", pos.getZ());
        }
        if (!tag.contains("maxZ") || tag.getInt("maxZ") < pos.getZ()) {
            tag.putInt("maxZ", pos.getZ());
        }
    }

    public static void removePos(ItemStack stack) {
        CompoundTag tag = stack.getOrCreateTagElement("structure_writer");
        tag.remove("minX");
        tag.remove("maxX");
        tag.remove("minY");
        tag.remove("maxY");
        tag.remove("minZ");
        tag.remove("maxZ");
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack itemStack, UseOnContext context) {
        var player = context.getPlayer();
        if (player == null) return InteractionResult.SUCCESS;
        ItemStack stack = player.getItemInHand(context.getHand());
        if (!player.isShiftKeyDown()) {
            addPos(stack, context.getClickedPos());
        } else {
            removePos(stack);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Item item, Level level, Player player, InteractionHand usedHand) {
        ItemStack stack = player.getItemInHand(usedHand);
        if (player.isShiftKeyDown()) {
            removePos(stack);
        } else {
            if (player instanceof ServerPlayer serverPlayer) {
                HeldItemUIFactory.INSTANCE.openUI(serverPlayer, usedHand);
            }
        }
        return new InteractionResultHolder<>(InteractionResult.SUCCESS, stack);
    }
}
