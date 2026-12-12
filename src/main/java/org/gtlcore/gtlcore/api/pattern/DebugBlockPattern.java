package org.gtlcore.gtlcore.api.pattern;

import org.gtlcore.gtlcore.GTLCore;

import com.gregtechceu.gtceu.api.pattern.util.RelativeDirection;
import com.gregtechceu.gtceu.common.block.LampBlock;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.StairsShape;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class DebugBlockPattern {

    /** 导出用的符号表。只用不需要转义的可见字符，" 和 \ 会让生成的 Java 字符串非法。 */
    private static final String SYMBOLS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789" + "!@#$%^&*()-_=+[]{};:',.<>/?|`~";

    public RelativeDirection[] structureDir;
    public String[][] pattern;
    public int[][] aisleRepetitions;
    public Map<Character, Set<String>> symbolMap;
    public Map<Block, Character> legend = new HashMap<>();
    public Map<BlockState, Character> stateLegend = new HashMap<>();

    public DebugBlockPattern() {
        symbolMap = new HashMap<>();
        structureDir = new RelativeDirection[] {
                RelativeDirection.LEFT, RelativeDirection.UP, RelativeDirection.FRONT
        };
    }

    public DebugBlockPattern(
                             Level world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this();
        pattern = new String[1 + maxX - minX][1 + maxY - minY];
        aisleRepetitions = new int[pattern.length][2];
        for (int[] aisleRepetition : aisleRepetitions) {
            aisleRepetition[0] = 1;
            aisleRepetition[1] = 1;
        }

        BlockState air = Blocks.AIR.defaultBlockState();
        legend.put(Blocks.AIR, ' ');
        stateLegend.put(air, ' ');

        int nextSymbol = 0;

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                StringBuilder builder = new StringBuilder();
                for (int z = minZ; z <= maxZ; z++) {
                    BlockState state = world.getBlockState(new BlockPos(x, y, z));
                    BlockState key = keyState(state);
                    Character symbol = stateLegend.get(key);
                    if (symbol == null) {
                        if (nextSymbol >= SYMBOLS.length()) {
                            GTLCore.LOGGER.error("结构导出：方块种类超过 {} 种，超出部分的符号需要手工改", SYMBOLS.length());
                            symbol = SYMBOLS.charAt(SYMBOLS.length() - 1);
                        } else {
                            symbol = SYMBOLS.charAt(nextSymbol++);
                        }
                        stateLegend.put(key, symbol);
                        symbolMap.computeIfAbsent(symbol, k -> new HashSet<>()).add(String.valueOf(symbol)); // any
                    }
                    legend.putIfAbsent(state.getBlock(), symbol);
                    builder.append(symbol);
                }
                pattern[x - minX][y - minY] = builder.toString();
            }
        }
        var dirs = getDir(Direction.NORTH);
        changeDir(dirs[0], dirs[1], dirs[2]);
    }

    /**
     * 楼梯/活板门按「朝向 + 上下（+ 开合）」单独占符号，其余方块仍按 Block 合并。
     *
     * <p>
     * 归一的属性（SHAPE / POWERED / WATERLOGGED）在导出时不写：它们会随邻居和环境自行变化。
     */
    private static BlockState keyState(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof StairBlock) {
            return state.setValue(StairBlock.SHAPE, StairsShape.STRAIGHT)
                    .setValue(StairBlock.WATERLOGGED, false);
        }
        if (block instanceof TrapDoorBlock) {
            return state.setValue(TrapDoorBlock.POWERED, false)
                    .setValue(TrapDoorBlock.WATERLOGGED, false);
        }
        if (block instanceof SlabBlock) {
            return state.setValue(BlockStateProperties.WATERLOGGED, false);
        }
        if (block instanceof LampBlock) {
            return state.setValue(LampBlock.POWERED, false);
        }
        return block.defaultBlockState();
    }

    public static RelativeDirection[] getDir(Direction facing) {
        if (facing == Direction.WEST) {
            return new RelativeDirection[] {
                    RelativeDirection.LEFT, RelativeDirection.UP, RelativeDirection.BACK
            };
        } else if (facing == Direction.EAST) {
            return new RelativeDirection[] {
                    RelativeDirection.RIGHT, RelativeDirection.UP, RelativeDirection.FRONT
            };
        } else if (facing == Direction.NORTH) {
            return new RelativeDirection[] {
                    RelativeDirection.BACK, RelativeDirection.UP, RelativeDirection.RIGHT
            };
        } else if (facing == Direction.SOUTH) {
            return new RelativeDirection[] {
                    RelativeDirection.FRONT, RelativeDirection.UP, RelativeDirection.LEFT
            };
        } else if (facing == Direction.DOWN) {
            return new RelativeDirection[] {
                    RelativeDirection.RIGHT, RelativeDirection.BACK, RelativeDirection.UP
            };
        } else {
            return new RelativeDirection[] {
                    RelativeDirection.LEFT, RelativeDirection.FRONT, RelativeDirection.UP
            };
        }
    }

    public void changeDir(RelativeDirection charDir, RelativeDirection stringDir,
                          RelativeDirection aisleDir) {
        if (charDir.isSameAxis(stringDir) || stringDir.isSameAxis(aisleDir) || aisleDir.isSameAxis(charDir)) return;
        char[][][] newPattern = new char[structureDir[0].isSameAxis(aisleDir) ? pattern[0][0].length() :
                structureDir[1].isSameAxis(aisleDir) ? pattern[0].length :
                        pattern.length][structureDir[0].isSameAxis(stringDir) ? pattern[0][0].length() :
                                structureDir[1].isSameAxis(stringDir) ? pattern[0].length :
                                        pattern.length][structureDir[0].isSameAxis(charDir) ? pattern[0][0].length() :
                                                structureDir[1].isSameAxis(charDir) ? pattern[0].length :
                                                        pattern.length];
        for (int i = 0; i < pattern.length; i++) {
            for (int j = 0; j < pattern[0].length; j++) {
                for (int k = 0; k < pattern[0][0].length(); k++) {
                    char c = pattern[i][j].charAt(k);
                    int x = 0, y = 0, z = 0;
                    if (structureDir[2].isSameAxis(aisleDir)) {
                        if (structureDir[2] == aisleDir) {
                            x = i;
                        } else {
                            x = pattern.length - i - 1;
                        }
                    } else if (structureDir[2].isSameAxis(stringDir)) {
                        if (structureDir[2] == stringDir) {
                            y = i;
                        } else {
                            y = pattern.length - i - 1;
                        }
                    } else if (structureDir[2].isSameAxis(charDir)) {
                        if (structureDir[2] == charDir) {
                            z = i;
                        } else {
                            z = pattern.length - i - 1;
                        }
                    }

                    if (structureDir[1].isSameAxis(aisleDir)) {
                        if (structureDir[1] == aisleDir) {
                            x = j;
                        } else {
                            x = pattern[0].length - j - 1;
                        }
                    } else if (structureDir[1].isSameAxis(stringDir)) {
                        if (structureDir[1] == stringDir) {
                            y = j;
                        } else {
                            y = pattern[0].length - j - 1;
                        }
                    } else if (structureDir[1].isSameAxis(charDir)) {
                        if (structureDir[1] == charDir) {
                            z = j;
                        } else {
                            z = pattern[0].length - j - 1;
                        }
                    }

                    if (structureDir[0].isSameAxis(aisleDir)) {
                        if (structureDir[0] == aisleDir) {
                            x = k;
                        } else {
                            x = pattern[0][0].length() - k - 1;
                        }
                    } else if (structureDir[0].isSameAxis(stringDir)) {
                        if (structureDir[0] == stringDir) {
                            y = k;
                        } else {
                            y = pattern[0][0].length() - k - 1;
                        }
                    } else if (structureDir[0].isSameAxis(charDir)) {
                        if (structureDir[0] == charDir) {
                            z = k;
                        } else {
                            z = pattern[0][0].length() - k - 1;
                        }
                    }
                    newPattern[x][y][z] = c;
                }
            }
        }

        pattern = new String[newPattern.length][newPattern[0].length];
        for (int i = 0; i < pattern.length; i++) {
            for (int j = 0; j < pattern[0].length; j++) {
                StringBuilder builder = new StringBuilder();
                for (char c : newPattern[i][j]) {
                    builder.append(c);
                }
                pattern[i][j] = builder.toString();
            }
        }

        aisleRepetitions = new int[pattern.length][2];
        for (int[] aisleRepetition : aisleRepetitions) {
            aisleRepetition[0] = 1;
            aisleRepetition[1] = 1;
        }

        structureDir = new RelativeDirection[] { charDir, stringDir, aisleDir };
    }

    public DebugBlockPattern copy() {
        DebugBlockPattern newPattern = new DebugBlockPattern();
        System.arraycopy(this.structureDir, 0, newPattern.structureDir, 0, this.structureDir.length);

        newPattern.pattern = new String[pattern.length][pattern[0].length];
        for (int i = 0; i < pattern.length; i++) {
            System.arraycopy(pattern[i], 0, newPattern.pattern[i], 0, pattern[i].length);
        }

        newPattern.aisleRepetitions = new int[aisleRepetitions.length][2];
        for (int i = 0; i < aisleRepetitions.length; i++) {
            System.arraycopy(
                    aisleRepetitions[i], 0, newPattern.aisleRepetitions[i], 0, aisleRepetitions[i].length);
        }

        newPattern.stateLegend.putAll(stateLegend);
        symbolMap.forEach((k, v) -> newPattern.symbolMap.put(k, new HashSet<>(v)));

        return newPattern;
    }
}
