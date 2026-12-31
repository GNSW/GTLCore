package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.client.terminal.TerminalGame.Drop;
import org.gtlcore.gtlcore.client.terminal.TerminalGame.Merge;
import org.gtlcore.gtlcore.client.terminal.TerminalGame.Sweep;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.Set;

final class TerminalGamesScreen extends TerminalPanelScreen {

    private static final int DOUBLE_CLICK_MS = 300;
    static final int LEFT = 40, TOP = 56, SIDE = 224;
    static final int GREEN = 0xFF77E0C6, CORAL = 0xFFFF9782, DARK = 0xFF102536;
    private static final int[] STONE = { 0xFF439F99, 0xFF5994BC, 0xFFC28653, 0xFF7D79B7, 0xFFB06374, 0xFF59936E };
    private static final String[] NAMES = { "games.sweep", "games.drop", "games.merge" };
    private static final int[] COLORS = { GREEN, BRASS, 0xFFC9B8FE };
    private static final String[] LEVELS = { "easy", "medium", "hard" };
    private static final String[] FIELDS = { "width", "height", "mines" };
    private static final int[] MINE_COUNTS = { 10, 40, 200 };
    // 3x5 bitmaps keep adjacent counts distinct on a 32x32 board.
    private static final int[] DIGITS = { 0, 0b010_110_010_010_111, 0b111_001_111_100_111, 0b111_001_111_001_111,
            0b101_101_111_001_001, 0b111_100_111_001_111, 0b111_100_111_101_111, 0b111_001_010_010_010, 0b111_101_111_101_111 };

    private final GtlTerminalScreen home;
    private final TerminalDropRenderer effects = new TerminalDropRenderer();
    private final EditBox[] inputs = new EditBox[3];
    private final String[] draft = { "8", "8", "10" };
    private AbstractButton apply;
    private boolean editing, paused;
    private final Set<Integer> heldKeys = new HashSet<>();
    private int horizontal, heldTicks;
    private int selected, cursor;
    private int mineWidth = 8, mineHeight = 8, mineCount = 10, mergeSize = 4;
    private Drop.Mode mode = Drop.Mode.SPRINT;
    private int lastOpenCell = -1;
    private long lastClickTime;
    private TerminalGame game;

    TerminalGamesScreen(GtlTerminalScreen home) {
        super("games.title", "build_panel");
        this.home = home;
    }

    @Override
    protected void init() {
        super.init();
        lastOpenCell = -1;
        button(30, 24, 50, 20, tr("back"), this::onClose);
        if (game == null) {
            for (int i = 0; i < NAMES.length; ++i) {
                int index = i;
                control(30 + i * 145, 69, 134, 187, tr(NAMES[i]), () -> start(index),
                        (g, x, y, hover) -> drawCard(g, x, y, index, hover), null);
            }
            return;
        }
        if (editing) {
            addEditor();
            return;
        }
        button(373, 24, 82, 20, tr("games.restart"), () -> start(selected));
        if (game.playing()) button(300, 24, 66, 20, tr(paused ? "games.resume" : "games.pause"), this::pause);
        if (paused) return;
        if (game instanceof Sweep sweep) {
            for (int i = 0; i < 3; i++) {
                int side = 8 << i, mines = MINE_COUNTS[i];
                Component label = tr("games.sweep." + LEVELS[i], side, side);
                option(295, 130 + i * 23, 160, label, mineWidth == side && mineHeight == side && mineCount == mines,
                        () -> surveyBoard(side, side, mines));
            }
            button(295, 199, 160, 20, tr("games.sweep.custom"), () -> {
                editing = true;
                draft[0] = Integer.toString(mineWidth);
                draft[1] = Integer.toString(mineHeight);
                draft[2] = Integer.toString(mineCount);
                rebuildWidgets();
            });
            if (!sweep.playing()) return;
            var label = tr("games.sweep.pulse");
            control(295, 236, 160, 23, label, () -> {
                int safe = sweep.survey();
                if (safe >= 0) cursor = safe;
                finishMove();
            }, (g, x, y, hover) -> {
                boolean ready = sweep.pulse && sweep.cleared > 0;
                frame(g, x, y, 160, 23, hover && ready);
                center(g, label, x + 80, y + 8, 149, ready ? GREEN : MUTED);
            }, () -> tr("games.sweep.pulse_hint"));
        } else if (game instanceof Drop drop) {
            option(295, 101, 52, tr("games.drop.sprint"), mode == Drop.Mode.SPRINT, () -> changeMode(Drop.Mode.SPRINT));
            option(350, 101, 58, tr("games.drop.ore"), mode == Drop.Mode.ORE, () -> changeMode(Drop.Mode.ORE));
            option(411, 101, 44, tr("games.drop.endless"), mode == Drop.Mode.ENDLESS, () -> changeMode(Drop.Mode.ENDLESS));
            if (!drop.playing()) return;
            button(295, 188, 49, 23, Component.literal("←"), () -> drop.shift(-1));
            button(350, 188, 50, 23, tr("games.drop.rotate"), () -> rotate(drop, true));
            button(406, 188, 49, 23, Component.literal("→"), () -> drop.shift(1));
            button(295, 216, 49, 23, tr("games.drop.lower"), () -> lower(drop, false));
            button(350, 216, 105, 23, tr("games.drop.land"), () -> lower(drop, true));
            button(295, 244, 77, 22, tr("games.drop.ccw"), () -> rotate(drop, false));
            button(378, 244, 77, 22, tr("games.drop.hold"), () -> hold(drop));
        } else {
            for (int i = 0; i < 3; ++i) {
                int size = 4 + i * 2;
                option(295 + i * 55, 144, 50, Component.literal(size + "×" + size), mergeSize == size, () -> {
                    mergeSize = size;
                    start(2);
                });
            }
            if (!game.playing()) return;
            button(353, 182, 44, 26, Component.literal("↑"), () -> move(0, -1));
            button(302, 214, 44, 26, Component.literal("←"), () -> move(-1, 0));
            button(353, 214, 44, 26, Component.literal("↓"), () -> move(0, 1));
            button(404, 214, 44, 26, Component.literal("→"), () -> move(1, 0));
        }
    }

    private void option(int x, int y, int width, Component label, boolean active, Runnable choose) {
        control(x, y, width, 20, label, () -> {
            if (!active || !game.playing()) choose.run();
        }, (g, left, top, hover) -> {
            frame(g, left, top, width, 20, active || hover);
            if (active) g.fill(left + 3, top + 18, left + width - 3, top + 19, BRASS);
            center(g, label, left + width / 2, top + 6, width - 6, active ? BRASS : hover ? HIGHLIGHT : TEXT);
        }, () -> tr("games.new_round"));
    }

    private void addEditor() {
        apply = button(295, 225, 160, 22, tr("games.sweep.apply"),
                () -> surveyBoard(value(0), value(1), value(2)));
        for (int i = 0; i < inputs.length; i++) {
            int field = i;
            var box = new EditBox(font, screenX(373), screenY(94 + 32 * i), screenSize(78), screenSize(20),
                    tr("games.sweep." + FIELDS[i]));
            box.setMaxLength(i == 2 ? 4 : 2);
            box.setFilter(text -> text.chars().allMatch(c -> c >= '0' && c <= '9'));
            box.setValue(draft[i]);
            box.setResponder(text -> {
                draft[field] = text;
                apply.active = validBoard();
            });
            inputs[i] = addRenderableWidget(box);
        }
        apply.active = validBoard();
        setInitialFocus(inputs[0]);
        inputs[0].setHighlightPos(0);
        button(295, 252, 160, 20, tr("games.cancel"), this::onClose);
    }

    private int value(int index) {
        return draft[index].isEmpty() ? 0 : Integer.parseInt(draft[index]);
    }

    private boolean validBoard() {
        return Sweep.valid(value(0), value(1), value(2));
    }

    private void surveyBoard(int w, int h, int mines) {
        if (!Sweep.valid(w, h, mines)) return;
        mineWidth = w;
        mineHeight = h;
        mineCount = mines;
        editing = false;
        start(0);
    }

    private void changeMode(Drop.Mode next) {
        mode = next;
        start(1);
    }

    private void start(int index) {
        selected = index;
        game = switch (index) {
            case 0 -> new Sweep(mineWidth, mineHeight, mineCount);
            case 1 -> new Drop(mode);
            default -> new Merge(mergeSize);
        };
        effects.reset();
        cursor = 0;
        paused = false;
        resetKeys();
        rebuildWidgets();
    }

    @Override
    public void onClose() {
        if (game == null) {
            minecraft.setScreen(home);
            return;
        }
        if (editing) editing = false;
        else game = null;
        rebuildWidgets();
    }

    private void pause() {
        paused = !paused;
        resetKeys();
        effects.reset();
        rebuildWidgets();
    }

    private void finishMove() {
        if (!game.playing()) rebuildWidgets();
    }

    private void rotate(Drop drop, boolean clockwise) {
        if (drop.rotate(clockwise)) effects.rotate();
    }

    private void hold(Drop drop) {
        drop.hold();
        finishMove();
    }

    private void lower(Drop drop, boolean instant) {
        effects.accept(drop.descend(instant));
        finishMove();
    }

    private void move(int dx, int dy) {
        if (game instanceof Sweep sweep) {
            int x = Math.floorMod(cursor % sweep.width + dx, sweep.width);
            int y = Math.floorMod(cursor / sweep.width + dy, sweep.height);
            cursor = y * sweep.width + x;
        } else if (game instanceof Drop drop) {
            if (dy < 0) rotate(drop, true);
            else if (dy > 0) lower(drop, false);
            else drop.shift(dx);
        } else if (game instanceof Merge merge) {
            merge.slide(dy != 0, dx + dy > 0);
            finishMove();
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (editing) {
            for (var input : inputs) input.tick();
            return;
        }
        if (game == null || !game.playing() || paused) return;
        if (!minecraft.isWindowActive()) pause();
        else if (game instanceof Drop drop) {
            // Use game ticks for repeat so the OS keyboard settings cannot change the controls.
            if (horizontal != 0 && ++heldTicks >= 3) drop.shift(horizontal);
            if (heldKeys.contains(GLFW.GLFW_KEY_S) || heldKeys.contains(GLFW.GLFW_KEY_DOWN)) drop.descend(false);
            effects.accept(drop.tick());
            finishMove();
        }
    }

    private void resetKeys() {
        heldKeys.clear();
        horizontal = heldTicks = 0;
    }

    private static int direction(int key) {
        return switch (key) {
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_A -> -1;
            case GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_D -> 1;
            default -> 0;
        };
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        if (heldKeys.remove(key) && direction(key) != 0 && direction(key) == horizontal) {
            horizontal = heldKeys.stream().mapToInt(TerminalGamesScreen::direction).filter(dir -> dir != 0).findFirst().orElse(0);
            heldTicks = 0;
        }
        return super.keyReleased(key, scanCode, modifiers);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        lastOpenCell = -1;
        if (editing) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (apply.active) apply.onPress();
                return true;
            }
            return super.keyPressed(key, scanCode, modifiers);
        }
        if (game != null && game.playing()) {
            if (key == GLFW.GLFW_KEY_P) {
                pause();
                return true;
            }
            if (!paused) {
                if (game instanceof Drop drop) {
                    if (key != GLFW.GLFW_KEY_UNKNOWN && !heldKeys.add(key)) return true;
                    if (direction(key) != 0) {
                        horizontal = direction(key);
                        heldTicks = 0;
                    }
                    if (key == GLFW.GLFW_KEY_Z || key == GLFW.GLFW_KEY_X) {
                        rotate(drop, key == GLFW.GLFW_KEY_X);
                        return true;
                    }
                    if (key == GLFW.GLFW_KEY_C) {
                        hold(drop);
                        return true;
                    }
                }
                switch (key) {
                    case GLFW.GLFW_KEY_W, GLFW.GLFW_KEY_UP -> move(0, -1);
                    case GLFW.GLFW_KEY_S, GLFW.GLFW_KEY_DOWN -> move(0, 1);
                    case GLFW.GLFW_KEY_A, GLFW.GLFW_KEY_LEFT -> move(-1, 0);
                    case GLFW.GLFW_KEY_D, GLFW.GLFW_KEY_RIGHT -> move(1, 0);
                    case GLFW.GLFW_KEY_F -> {
                        if (game instanceof Sweep sweep) sweep.mark(cursor);
                    }
                    case GLFW.GLFW_KEY_SPACE -> {
                        if (game instanceof Sweep sweep) {
                            sweep.dig(cursor);
                            finishMove();
                        } else if (game instanceof Drop drop) lower(drop, true);
                    }
                    default -> {
                        return super.keyPressed(key, scanCode, modifiers);
                    }
                }
                return true;
            }
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    private static int tile(Sweep sweep) {
        return SIDE / Math.max(sweep.width, sweep.height);
    }

    private static int origin(int start, int length, int tile) {
        return start + (SIDE - length * tile) / 2;
    }

    private int cellAt(Sweep sweep, double mouseX, double mouseY) {
        int step = tile(sweep);
        int left = origin(LEFT, sweep.width, step), top = origin(TOP, sweep.height, step);
        if (!inside(mouseX, mouseY, left, top, sweep.width * step, sweep.height * step)) return -1;
        int x = 0, y = 0;
        while (mouseX >= screenX(left + (x + 1) * step)) ++x;
        while (mouseY >= screenY(top + (y + 1) * step)) ++y;
        return y * sweep.width + x;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int previous = lastOpenCell;
        lastOpenCell = -1;
        if (!editing && game instanceof Sweep sweep && !paused && sweep.playing() && (button == 0 || button == 1)) {
            int cell = cellAt(sweep, mouseX, mouseY);
            if (cell >= 0) {
                cursor = cell;
                if (button == 1) {
                    sweep.mark(cell);
                } else if (!sweep.opened[cell]) {
                    sweep.dig(cell);
                } else {
                    long now = Util.getMillis();
                    if (cell == previous && now - lastClickTime <= DOUBLE_CLICK_MS) {
                        sweep.chord(cell);
                    } else {
                        lastOpenCell = cell;
                        lastClickTime = now;
                    }
                }
                finishMove();
                return true;
            }
        }
        boolean wasEditing = editing;
        boolean handled = super.mouseClicked(mouseX, mouseY, button);
        if (!wasEditing && editing) {
            setFocused(inputs[0]);
            inputs[0].setHighlightPos(0);
        }
        return handled;
    }

    @Override
    protected void drawPanel(GuiGraphics g) {
        drawText(g, game == null ? title : tr(NAMES[selected]), 96, 30, HIGHLIGHT);
        g.fill(30, 49, 455, 50, LINE);
        if (game == null) {
            center(g, tr("games.choose"), 244, 269, 300, MUTED);
            return;
        }
        int tint = COLORS[selected];
        g.fill(277, 58, 278, 278, LINE);
        g.fill(LEFT - 2, TOP - 2, LEFT + SIDE + 2, TOP + SIDE + 2, 0xB6081826);
        Component stat;
        if (game instanceof Sweep sweep) {
            drawSweep(g, sweep);
            if (editing) {
                center(g, tr("games.sweep.custom"), 375, 70, 160, GREEN);
                for (int i = 0; i < inputs.length; i++)
                    center(g, tr("games.sweep." + FIELDS[i]), 330, 100 + i * 32, 69, TEXT);
                int limit = Math.max(0, value(0) * value(1) - 1);
                center(g, tr("games.sweep.range", Sweep.MIN_SIDE, Sweep.MAX_SIDE, limit), 375, 195, 164, validBoard() ? MUTED : CORAL);
                if (!validBoard()) center(g, tr("games.sweep.invalid"), 375, 209, 164, CORAL);
                return;
            }
            stat = tr("games.sweep.stat", sweep.mineCount - sweep.flags, sweep.cleared, sweep.safe);
            center(g, tr("games.sweep.board", sweep.width, sweep.height, sweep.mineCount), 375, 98, 166, TEXT);
            center(g, tr("games.sweep.action"), 375, 113, 166, MUTED);
            center(g, tr("games.sweep.chord"), 375, 223, 166, BRASS);
            center(g, tr("games.sweep.keys"), 375, 267, 166, MUTED);
        } else if (game instanceof Drop drop) {
            effects.draw(this, g, drop);
            stat = mode == Drop.Mode.ENDLESS ? tr("games.drop.score", drop.score) :
                    tr("games.drop.stat", drop.rows, mode.target);
            center(g, tr("games.drop.action"), 375, 133, 166, TEXT);
            center(g, tr("games.drop.keys"), 375, 149, 166, TEXT);
            center(g, tr("games.drop.more"), 375, 165, 166, MUTED);
        } else {
            var merge = (Merge) game;
            drawMerge(g, merge);
            stat = tr("games.merge.stat", merge.score);
            center(g, tr("games.merge.goal"), 375, 103, 166, TEXT);
            center(g, tr("games.merge.hint"), 375, 119, 166, MUTED);
            center(g, tr("games.merge.action"), 375, 256, 166, TEXT);
        }
        g.fill(293, 63, 457, 90, 0x66132030);
        g.fill(293, 63, 296, 90, tint);
        if (game instanceof Drop drop && drop.mode == Drop.Mode.ENDLESS) {
            center(g, stat, 375, 66, 150, tint);
            center(g, tr("games.drop.progress", drop.level(), drop.rows), 375, 77, 150, ACCENT);
            int progress = drop.rows % Drop.ROWS_PER_LEVEL;
            g.fill(296, 88, 457, 90, LINE);
            g.fill(296, 88, 296 + 161 * progress / Drop.ROWS_PER_LEVEL, 90, GREEN);
        } else {
            center(g, stat, 375, 73, 150, tint);
        }
        if (paused || !game.playing()) {
            boolean win = game.outcome == TerminalGame.Outcome.WON;
            g.fill(LEFT, TOP, LEFT + SIDE, TOP + SIDE, 0x7105111B);
            g.fill(LEFT, 148, LEFT + SIDE, 186, 0xEB102536);
            center(g, tr(paused ? "games.paused" : win ? "games.win" : "games.lose"), LEFT + SIDE / 2, 163, SIDE - 12,
                    paused ? BRASS : win ? GREEN : CORAL);
        }
    }

    private void drawCard(GuiGraphics g, int x, int y, int index, boolean hover) {
        int ink = COLORS[index];
        frame(g, x, y, 134, 187, hover);
        g.fill(x + 6, y + 5, x + 128, y + 104, 0xA30B2030);
        g.fill(x + 16, y + 104, x + 118, y + 105, hover ? HIGHLIGHT : ink);
        int cx = x + 67;
        if (index == 0) {
            for (int i = 0; i < 12; ++i) {
                int px = cx - 36 + i % 4 * 18;
                int py = y + 27 + i / 4 * 18;
                rock(g, px, py, 16, i == 5 ? DARK : 0xFF3D6681);
                if (i == 5) center(g, Component.literal("1"), px + 8, py + 4, 14, GREEN);
                if (i == 6) flag(g, px + 7, py + 8);
            }
        } else if (index == 1) {
            for (int i = 0; i < 6; ++i) {
                if (i != 2 && i != 3) rock(g, cx - 42 + i * 14, y + 63, 13, STONE[1]);
                rock(g, cx - 42 + i * 14, y + 77, 13, STONE[0]);
            }
            for (int i = 0; i < 4; i++) rock(g, cx - 14 + i % 2 * 14, y + 18 + i / 2 * 14, 13, STONE[2]);
        } else {
            for (int i = 0; i < 3; ++i) {
                int px = cx - 45 + i * 31;
                rock(g, px, y + 39, 28, STONE[i + 1]);
                center(g, Component.literal(Integer.toString(i < 2 ? 64 : 128)), px + 14, y + 49, 26, TEXT);
            }
        }
        center(g, tr(NAMES[index]), cx, y + 120, 121, hover ? HIGHLIGHT : ink);
        center(g, tr(NAMES[index] + ".goal"), cx, y + 142, 119, TEXT);
        center(g, tr(NAMES[index] + ".hint"), cx, y + 158, 119, MUTED);
    }

    static void rock(GuiGraphics g, int x, int y, int size, int color) {
        g.fill(x, y, x + size, y + size, color);
        g.fill(x, y, x + size, y + 2, 0x45FFFFFF);
        g.fill(x + 1, y + size - 3, x + size, y + size, 0x49081321);
        g.fill(x + size - 3, y + 2, x + size, y + size - 3, 0x29081321);
    }

    private static void flag(GuiGraphics g, int x, int y) {
        g.fill(x - 3, y - 5, x - 2, y + 5, TEXT);
        g.fill(x - 5, y + 5, x + 1, y + 6, TEXT);
        g.fill(x - 2, y - 5, x + 5, y - 2, BRASS);
        g.fill(x - 2, y - 2, x + 2, y, BRASS);
    }

    private void drawSweep(GuiGraphics g, Sweep sweep) {
        int step = tile(sweep);
        int left = origin(LEFT, sweep.width, step), top = origin(TOP, sweep.height, step);
        for (int i = 0; i < sweep.mines.length; ++i) {
            int x = left + i % sweep.width * step, y = top + i / sweep.width * step;
            int cx = x + step / 2, cy = y + step / 2;
            if (sweep.opened[i]) {
                g.fill(x, y, x + step - 1, y + step - 1, DARK);
                int n = sweep.adjacent(i);
                if (n > 0) {
                    int ink = n == 1 ? GREEN : n == 2 ? BRASS : CORAL;
                    if (step >= 12) center(g, Component.literal(Integer.toString(n)), cx, cy - 4, step - 2, ink);
                    else for (int bit = 0; bit < 15; ++bit) {
                        if ((DIGITS[n] & (1 << (14 - bit))) == 0) continue;
                        int px = cx - 2 + bit % 3, py = cy - 3 + bit / 3;
                        g.fill(px, py, px + 1, py + 1, ink);
                    }
                }
            } else {
                int ink = i == sweep.hit ? 0xFFAC4147 : 0xFF325670;
                if (step >= 12) rock(g, x, y, step - 1, ink);
                else g.fill(x, y, x + step - 1, y + step - 1, ink);
                if (!sweep.playing() && sweep.mines[i]) {
                    int r = Math.min(6, (step - 2) / 2);
                    g.fill(cx - r, cy - 1, cx + r, cy + 1, CORAL);
                    g.fill(cx - 1, cy - r, cx + 1, cy + r, CORAL);
                } else if (sweep.marked[i]) {
                    if (step >= 14) flag(g, cx, cy);
                    else {
                        g.fill(cx - 2, cy - 2, cx - 1, cy + 2, TEXT);
                        g.fill(cx - 1, cy - 2, cx + 2, cy, BRASS);
                    }
                }
            }
            if (i == cursor) g.renderOutline(x, y, step - 1, step - 1, HIGHLIGHT);
        }
    }

    private void drawMerge(GuiGraphics g, Merge merge) {
        int step = SIDE / merge.size;
        int left = origin(LEFT, merge.size, step), top = origin(TOP, merge.size, step);
        for (int row = 0; row < merge.size; ++row) {
            for (int col = 0; col < merge.size; ++col) {
                int value = merge.cells[row][col];
                int x = left + col * step, y = top + row * step;
                if (value == 0) {
                    g.fill(x, y, x + step - 2, y + step - 2, DARK);
                } else {
                    rock(g, x, y, step - 2, STONE[(Integer.numberOfTrailingZeros(value) - 1) % STONE.length]);
                    int cy = y + step / 2 - 1;
                    g.fill(x + 2, cy - 8, x + step - 4, cy + 8, 0x99122538);
                    center(g, Component.literal(Integer.toString(value)), x + step / 2 - 1, cy - 4, step - 6, TEXT);
                }
            }
        }
    }
}
