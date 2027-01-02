package org.gtlcore.gtlcore.client.terminal;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Random;
import java.util.function.IntConsumer;

/** Local rounds are independent of the world, including its random number generator. */
abstract class TerminalGame {

    enum Outcome {
        PLAYING,
        WON,
        LOST
    }

    final Random random = new Random();
    Outcome outcome = Outcome.PLAYING;

    final boolean playing() {
        return outcome == Outcome.PLAYING;
    }

    static final class Sweep extends TerminalGame {

        static final int MIN_SIDE = 2, MAX_SIDE = 32;
        final int width, height, mineCount, safe;
        final boolean[] mines, marked, opened;
        private final byte[] neighbors;
        int cleared;
        int flags;
        int hit = -1;
        boolean pulse = true;

        Sweep(int width, int height, int mineCount) {
            if (!valid(width, height, mineCount)) throw new IllegalArgumentException("Invalid survey dimensions");
            this.width = width;
            this.height = height;
            this.mineCount = mineCount;
            int area = width * height;
            safe = area - mineCount;
            mines = new boolean[area];
            marked = new boolean[area];
            opened = new boolean[area];
            neighbors = new byte[area];
        }

        static boolean valid(int width, int height, int mines) {
            return width >= MIN_SIDE && width <= MAX_SIDE && height >= MIN_SIDE && height <= MAX_SIDE &&
                    mines > 0 && mines < width * height;
        }

        private void around(int cell, IntConsumer action) {
            int cx = cell % width, cy = cell / width;
            for (int y = Math.max(0, cy - 1); y <= Math.min(height - 1, cy + 1); y++) {
                for (int x = Math.max(0, cx - 1); x <= Math.min(width - 1, cx + 1); x++) {
                    int other = y * width + x;
                    if (other != cell) action.accept(other);
                }
            }
        }

        private void scatter(int first) {
            int[] pool = new int[mines.length];
            int count = 0;
            int cx = first % width, cy = first / width;
            int pocket = (1 + Math.min(cx, 1) + Math.min(width - 1 - cx, 1)) *
                    (1 + Math.min(cy, 1) + Math.min(height - 1 - cy, 1));
            for (int i = 0; i < mines.length; i++) {
                if (i == first) continue;
                if (safe >= pocket && Math.abs(i % width - cx) <= 1 && Math.abs(i / width - cy) <= 1) continue;
                pool[count++] = i;
            }
            // Sample without replacement, even on boards with just one safe tile.
            for (int n = 0; n < mineCount; n++) {
                int index = random.nextInt(count);
                int mine = pool[index];
                pool[index] = pool[--count];
                mines[mine] = true;
                around(mine, other -> neighbors[other]++);
            }
        }

        int adjacent(int cell) {
            return neighbors[cell];
        }

        void mark(int cell) {
            if (!playing() || opened[cell]) return;
            if (!marked[cell] && flags == mineCount) return;
            marked[cell] = !marked[cell];
            flags += marked[cell] ? 1 : -1;
        }

        /** Correct flag count unlocks a chord. Wrongly placed flags leave real mines exposed. */
        void chord(int cell) {
            if (!playing() || !opened[cell]) return;
            int[] flagsAround = { 0 };
            around(cell, other -> {
                if (marked[other]) ++flagsAround[0];
            });
            if (flagsAround[0] == adjacent(cell)) around(cell, this::dig);
        }

        void dig(int cell) {
            if (!playing() || marked[cell] || opened[cell]) return;
            if (cleared == 0) scatter(cell);
            if (mines[cell]) {
                hit = cell;
                outcome = Outcome.LOST;
                return;
            }
            var pending = new ArrayDeque<Integer>();
            opened[cell] = true;
            pending.add(cell);
            while (!pending.isEmpty()) {
                int next = pending.remove();
                ++cleared;
                if (adjacent(next) == 0) {
                    around(next, other -> {
                        if (!opened[other] && !marked[other]) {
                            opened[other] = true;
                            pending.add(other);
                        }
                    });
                }
            }
            if (cleared == safe) outcome = Outcome.WON;
        }

        /** A single survey pulse drills a safe cell, correcting a misplaced flag if necessary. */
        int survey() {
            if (!playing() || !pulse || cleared == 0) return -1;
            int start = random.nextInt(mines.length);
            for (int j = 0; j < mines.length; ++j) {
                int i = (start + j) % mines.length;
                if (opened[i] || mines[i]) continue;
                if (marked[i]) mark(i);
                pulse = false;
                dig(i);
                return i;
            }
            return -1;
        }
    }

    static final class Drop extends TerminalGame {

        static final int WIDTH = 10, HEIGHT = 20;
        static final int PREVIEWS = 5, ROWS_PER_LEVEL = 10;
        private static final int LOCK_TICKS = 10, MAX_RESETS = 15;
        private static final int I = 0, O = 1, T = 2, STANDARD = 7;

        enum Mode {

            SPRINT(40),
            ORE(12),
            ENDLESS(0);

            final int target;

            Mode(int target) {
                this.target = target;
            }
        }

        enum Spin {

            NONE(0, 100, 300, 500, 800),
            MINI(100, 200, 400),
            FULL(400, 800, 1200, 1600);

            private final int[] points;

            Spin(int... points) {
                this.points = points;
            }
        }

        private static final int[] PERFECT = { 0, 800, 1200, 1800, 2000 };

        // I, O, T, J, L, S, Z. The six free-form ores are exclusive to the short challenge.
        private static final int[][] ORES = {
                { 0, 1, 1, 1, 2, 1, 3, 1 },
                { 1, 0, 2, 0, 1, 1, 2, 1 },
                { 1, 0, 0, 1, 1, 1, 2, 1 },
                { 0, 0, 0, 1, 1, 1, 2, 1 },
                { 2, 0, 0, 1, 1, 1, 2, 1 },
                { 1, 0, 2, 0, 0, 1, 1, 1 },
                { 0, 0, 1, 0, 1, 1, 2, 1 },
                { 0, 0, 1, 0 },
                { 0, 0, 1, 0, 2, 0 },
                { 0, 0, 0, 1, 1, 1 },
                { 0, 0, 2, 0, 0, 1, 1, 1, 2, 1 },
                { 0, 0, 0, 1, 0, 2, 1, 2, 2, 2 },
                { 0, 0, 1, 0, 2, 0, 3, 0, 1, 1 }
        };

        // SRS clockwise tests in screen coordinates (positive y points down).
        // A counterclockwise turn uses the inverse offsets of its reverse transition.
        private static final int[][] KICKS = {
                { 0, 0, -1, 0, -1, -1, 0, 2, -1, 2 },
                { 0, 0, 1, 0, 1, 1, 0, -2, 1, -2 },
                { 0, 0, 1, 0, 1, -1, 0, 2, 1, 2 },
                { 0, 0, -1, 0, -1, 1, 0, -2, -1, -2 }
        };
        private static final int[][] I_KICKS = {
                { 0, 0, -2, 0, 1, 0, -2, 1, 1, -2 },
                { 0, 0, -1, 0, 2, 0, -1, -2, 2, 1 },
                { 0, 0, 2, 0, -1, 0, 2, -1, -1, 2 },
                { 0, 0, 1, 0, -2, 0, 1, 2, -2, -1 }
        };

        record Impact(int type, int[] shape, int x, int from, int to, boolean instant, int lines) {}

        final int[][] bed = new int[HEIGHT][WIDTH];
        final Deque<Integer> next = new ArrayDeque<>();
        final Mode mode;
        long score;
        int combo = -1;
        boolean backToBack;
        Spin lastSpin = Spin.NONE;
        boolean perfect, chainBonus;
        long lastAward;
        int[] ore;
        int x, y, type, rotation, rows, elapsed;
        int held = -1;
        boolean usedHold;
        private int grounded, resets, lastKick;
        private double gravity;

        Drop(Mode mode) {
            this.mode = mode;
            spawn(take());
        }

        int level() {
            return 1 + rows / ROWS_PER_LEVEL;
        }

        static int[] preview(int type) {
            return ORES[type];
        }

        private int take() {
            if (next.size() <= PREVIEWS) {
                int[] bag = new int[mode == Mode.ORE ? ORES.length : STANDARD];
                for (int i = 0; i < bag.length; i++) {
                    int j = random.nextInt(i + 1);
                    bag[i] = bag[j];
                    bag[j] = i;
                }
                for (int piece : bag) next.add(piece);
            }
            return next.remove();
        }

        private void spawn(int piece) {
            type = piece;
            ore = ORES[type];
            rotation = grounded = resets = 0;
            lastKick = -1;
            gravity = 0;
            x = (WIDTH - (type == O ? 4 : span(ore, 0))) / 2;
            y = type == I ? -1 : 0;
            if (!fits(ore, x, y)) outcome = Outcome.LOST;
        }

        void hold() {
            if (!playing() || usedHold) return;
            int swap = held;
            held = type;
            usedHold = true;
            spawn(swap < 0 ? take() : swap);
        }

        private static int span(int[] shape, int axis) {
            int size = 0;
            for (int i = axis; i < shape.length; i += 2) size = Math.max(size, shape[i] + 1);
            return size;
        }

        private boolean fits(int[] shape, int left, int top) {
            for (int i = 0; i < shape.length; i += 2) {
                int col = left + shape[i];
                int row = top + shape[i + 1];
                if (row < -2 || row >= HEIGHT || col < 0 || col >= WIDTH || row >= 0 && bed[row][col] != 0) return false;
            }
            return true;
        }

        boolean rotate(boolean clockwise) {
            if (!playing()) return false;
            if (type == O) {
                resetLock();
                rotation = Math.floorMod(rotation + (clockwise ? 1 : -1), 4);
                return true;
            }
            int[] turned = new int[ore.length];
            int pivot = type == I ? 3 : 2;
            for (int i = 0; i < ore.length; i += 2) {
                if (type >= STANDARD) {
                    turned[i] = clockwise ? span(ore, 1) - 1 - ore[i + 1] : ore[i + 1];
                    turned[i + 1] = clockwise ? ore[i] : span(ore, 0) - 1 - ore[i];
                } else {
                    turned[i] = clockwise ? pivot - ore[i + 1] : ore[i + 1];
                    turned[i + 1] = clockwise ? ore[i] : pivot - ore[i];
                }
            }
            int direction = clockwise ? 1 : -1;
            int orientation = Math.floorMod(rotation + direction, 4);
            int[] tests = (type == I ? I_KICKS : KICKS)[clockwise ? rotation : orientation];
            for (int i = 0; i < tests.length; i += 2) {
                int left = x + direction * tests[i], top = y + direction * tests[i + 1];
                if (!fits(turned, left, top)) continue;
                resetLock();
                ore = turned;
                x = left;
                y = top;
                rotation = orientation;
                lastKick = i / 2;
                return true;
            }
            return false;
        }

        private void resetLock() {
            if (!fits(ore, x, y + 1) && resets < MAX_RESETS) {
                grounded = 0;
                resets++;
            }
        }

        void shift(int dx) {
            if (playing() && fits(ore, x + dx, y)) {
                resetLock();
                x += dx;
                lastKick = -1;
            }
        }

        int landing() {
            int bottom = y;
            while (fits(ore, x, bottom + 1)) ++bottom;
            return bottom;
        }

        // One cell per second at level 1. Cap the speed curve at 15 while scoring keeps advancing.
        private double ticksPerCell() {
            if (mode == Mode.SPRINT) return 20;
            if (mode == Mode.ORE) return Math.max(4, 16 - rows);
            int stage = Math.min(level() - 1, 14);
            return 20 * Math.pow(0.8 - stage * 0.007, stage);
        }

        Impact tick() {
            if (!playing()) return null;
            ++elapsed;
            if (!fits(ore, x, y + 1)) return ++grounded >= LOCK_TICKS ? lock(y, false) : null;
            double interval = ticksPerCell();
            gravity++;
            while (gravity >= interval) {
                if (!fits(ore, x, y + 1)) {
                    gravity = 0;
                    break;
                }
                gravity -= interval;
                ++y;
                lastKick = -1;
            }
            return null;
        }

        Impact descend(boolean instant) {
            if (!playing()) return null;
            if (instant) return lock(landing(), true);
            if (fits(ore, x, y + 1)) {
                if (mode == Mode.ENDLESS) ++score;
                else gravity = 0;
                lastKick = -1;
                ++y;
            }
            return null;
        }

        private boolean occupied(int col, int row) {
            return col < 0 || col >= WIDTH || row >= HEIGHT || row >= 0 && bed[row][col] != 0;
        }

        private Spin spin(int bottom) {
            // The last successful movement must have been a rotation. A zero-distance hard drop counts.
            if (type != T || lastKick < 0 || bottom != y) return Spin.NONE;
            boolean[] corners = { occupied(x, y), occupied(x + 2, y), occupied(x + 2, y + 2), occupied(x, y + 2) };
            int filled = 0;
            for (boolean corner : corners) if (corner) filled++;
            if (filled < 3) return Spin.NONE;
            // Both front corners or the final SRS kick make this a full spin.
            return lastKick == 4 || corners[rotation] && corners[(rotation + 1) % 4] ? Spin.FULL : Spin.MINI;
        }

        private void award(int count, Spin spin) {
            lastSpin = spin;
            boolean difficult = count == 4 || count > 0 && spin != Spin.NONE;
            chainBonus = difficult && backToBack;
            if (count > 0) backToBack = difficult;
            combo = count == 0 ? -1 : combo + 1;
            long points = spin.points[count];
            if (chainBonus) points = points * 3 / 2;
            if (combo > 0) points += 50L * combo;
            perfect = count > 0 && Arrays.stream(bed).allMatch(row -> Arrays.stream(row).allMatch(cell -> cell == 0));
            if (perfect) points += count == 4 && chainBonus ? 3200 : PERFECT[count];
            // Use the level before this clear. Drop distance points are not scaled.
            lastAward = points * level();
            score += lastAward;
        }

        private Impact lock(int bottom, boolean instant) {
            for (int i = 1; i < ore.length; i += 2) {
                if (bottom + ore[i] < 0) {
                    outcome = Outcome.LOST;
                    return null;
                }
            }
            Spin spin = mode == Mode.ENDLESS ? spin(bottom) : Spin.NONE;
            for (int i = 0; i < ore.length; i += 2) bed[bottom + ore[i + 1]][x + ore[i]] = type + 1;
            int write = HEIGHT, lines = 0;
            for (int row = HEIGHT - 1; row >= 0; --row) {
                if (Arrays.stream(bed[row]).noneMatch(v -> v == 0)) lines |= 1 << row;
                else System.arraycopy(bed[row], 0, bed[--write], 0, WIDTH);
            }
            while (write > 0) Arrays.fill(bed[--write], 0);
            var impact = new Impact(type, ore, x, y, bottom, instant, lines);
            int count = Integer.bitCount(lines);
            if (mode == Mode.ENDLESS) {
                if (instant) score += 2L * (bottom - y);
                award(count, spin);
            }
            rows += count;
            usedHold = false;
            if (mode.target > 0 && rows >= mode.target) outcome = Outcome.WON;
            else spawn(take());
            return impact;
        }
    }

    static final class Merge extends TerminalGame {

        static final int TARGET = 2048;
        final int size;
        final int[][] cells;
        int score;

        Merge(int size) {
            if (size != 4 && size != 6 && size != 8) throw new IllegalArgumentException("Invalid crystal grid");
            this.size = size;
            cells = new int[size][size];
            spawn();
            spawn();
        }

        private void spawn() {
            int count = 0;
            int x = -1, y = -1;
            for (int j = 0; j < size; ++j) {
                for (int i = 0; i < size; ++i) {
                    if (cells[j][i] == 0 && random.nextInt(++count) == 0) {
                        x = i;
                        y = j;
                    }
                }
            }
            if (x != -1) cells[y][x] = random.nextInt(8) == 0 ? 4 : 2;
        }

        void slide(boolean vertical, boolean reverse) {
            if (!playing()) return;
            boolean changed = false;
            int[] line = new int[size];
            for (int lane = 0; lane < size; ++lane) {
                int write = 0;
                Arrays.fill(line, 0);
                boolean canFuse = false;
                for (int i = 0; i < size; ++i) {
                    int read = reverse ? size - 1 - i : i;
                    int value = vertical ? cells[read][lane] : cells[lane][read];
                    if (value == 0) continue;
                    if (canFuse && line[write - 1] == value) {
                        line[write - 1] *= 2;
                        score += line[write - 1];
                        if (line[write - 1] >= TARGET) outcome = Outcome.WON;
                        canFuse = false;
                    } else {
                        line[write++] = value;
                        canFuse = true;
                    }
                }
                for (int i = 0; i < size; ++i) {
                    int index = reverse ? size - 1 - i : i;
                    int x = vertical ? lane : index;
                    int y = vertical ? index : lane;
                    if (cells[y][x] != line[i]) changed = true;
                    cells[y][x] = line[i];
                }
            }
            if (!playing()) return;
            if (changed) spawn();
            if (stuck()) outcome = Outcome.LOST;
        }

        private boolean stuck() {
            for (int y = 0; y < size; ++y) {
                for (int x = 0; x < size; ++x) {
                    int value = cells[y][x];
                    if (value == 0 || (x > 0 && value == cells[y][x - 1]) ||
                            (y > 0 && value == cells[y - 1][x]))
                        return false;
                }
            }
            return true;
        }
    }
}
