// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.math.BigInteger;
import java.util.*;

/** Independent rounding and face proposals over the same reduced coordinates. */
final class CountRepairPortfolio implements AutoCloseable, PlanningBudget.Reclaimable {

    private static final class View {
        final ExactRational[] point;
        final CountLatticeStructure.Face face;
        CountLatticeRepair repair;

        View(ExactRational[] point, CountLatticeStructure.Face face) {
            this.point = point;
            this.face = face;
        }
    }

    private final List<ExactLinearProgram.Constraint> rows;
    private final BigInteger[] lower, upper;
    private final PlanningBudget budget;
    private final ExactRational[] primary, alternative;
    private final AnytimeQueue queue;
    private final List<View> views = new ArrayList<>();
    private CountDiving diving;
    private CountLatticeStructure lattice;
    private BigInteger[] counts;
    private long memory;
    private boolean complete;

    CountRepairPortfolio(List<ExactLinearProgram.Constraint> rows, BigInteger[] lower, BigInteger[] upper,
                         ExactRational[] primary, ExactRational[] alternative, PlanningBudget budget) {
        this.rows = rows;
        this.lower = lower;
        this.upper = upper;
        this.budget = budget;
        this.primary = primary;
        long bytes = 256L + 64L * lower.length;
        if (alternative != null && !Arrays.equals(primary, alternative) && budget.tryReserveSpare(bytes)) {
            memory = bytes;
            this.alternative = alternative;
        } else this.alternative = null;
        queue = new AnytimeQueue(budget);
        queue.add(CountDiving.class);
        queue.add(CountLatticeStructure.class);
    }

    boolean step() {
        if (complete) return true;
        var ticket = queue.select();
        if (ticket == null) return complete = true;
        try (var turn = ticket.begin()) {
            if (ticket.key() == CountDiving.class) {
                if (diving == null) diving = new CountDiving(rows, lower, upper, primary, budget);
                if (!diving.step()) return false;
                counts = diving.counts();
                diving.close();
                diving = null;
            } else if (ticket.key() == CountLatticeStructure.class) {
                prepare();
            } else {
                var view = (View) ticket.key();
                if (view.repair == null)
                    view.repair = new CountLatticeRepair(rows, lower, upper, view.point, view.face, budget, lattice);
                if (!view.repair.step()) return false;
                counts = view.repair.counts();
                view.repair.close();
                view.repair = null;
                views.remove(view);
            }
            ticket.finish();
            complete = counts != null;
            return complete;
        }
    }

    private void prepare() {
        for (var high : upper) {
            budget.check();
            if (high == null) return;
        }
        lattice = CountLatticeStructure.create(rows, budget);
        if (lattice == null || !lattice.usable()) return;
        for (var face : lattice.faces()) {
            add(primary, face);
            if (alternative != null) add(alternative, face);
        }
    }

    private void add(ExactRational[] point, CountLatticeStructure.Face face) {
        View view = new View(point, face);
        views.add(view);
        queue.add(view);
    }

    @Override public void trim(long request, PlanningBudget.Pressure level) {
        if (level != PlanningBudget.Pressure.CACHE) return;
        while (budget.shortage(request) > 0) {
            CountLatticeRepair largest = null;
            for (var view : views) {
                var active = view.repair;
                if (active != null && active.cachedBytes() > 0 &&
                        (largest == null || active.cachedBytes() > largest.cachedBytes())) largest = active;
            }
            if (largest == null) return;
            largest.trim(request);
        }
    }

    BigInteger[] counts() {
        return counts;
    }

    @Override public void close() {
        if (diving != null) diving.close();
        diving = null;
        for (var view : views) if (view.repair != null) view.repair.close();
        views.clear();
        if (lattice != null) lattice.close();
        lattice = null;
        budget.release(memory);
        memory = 0;
        complete = true;
    }
}
