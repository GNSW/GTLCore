// Copyright (c) 2026 autumn
// SPDX-License-Identifier: MPL-2.0

package org.cgse.core;

import java.util.List;

/**
 * One immutable incumbent and an independent original-quantity proof. Producers
 * commit only after the physical, binding, funding and startup checks of their
 * own domain. A forwarded event cannot call client code or mutate a work queue.
 *
 * Reads are a single volatile load. Rare writes are serialized from child to
 * parent only. No parent references a child or a live continuation. Parallel
 * workers may offer evidence, only the owning comparator selects improvements.
 */
final class PlanChannel<K> implements PlanningSnapshot.Source<K> {
    enum Scope { EXACT, SUBSET, DELIVERY_ONLY }

    private volatile PlanningSnapshot<K> head;
    private PlanChannel<K> parent;
    private Scope scope;
    // A token rather than the source channel, so finished producers can retire.
    private final Object token = new Object();
    private Object author;
    private boolean retired;
    private CapturedProof.Subject<K> capture;

    synchronized void capture(CapturedProof.Subject<K> subject) {
        if (head.revision() != 0) throw new IllegalStateException("Capture already published");
        capture = subject;
    }

    void publish(CapturedCatalog.Result<K> result, CapturedBounds.Facts<K> facts) {
        var word = result.plan();
        boolean blocked = facts.has(CapturedProof.Claim.ORIGINAL_INFEASIBLE);
        var evidence = capture == null ? null : new CapturedProof.Receipt<>(capture, result, facts);
        commit(PlanRetention.usable(word) ? word : null, blocked, true, token, true, evidence,
                blocked && evidence != null && head.originalReceipt() == null ? evidence.inventory() : null);
    }

    PlanChannel(long amount) {
        head = new PlanningSnapshot<>(0, amount, null, false);
    }

    @Override
    public PlanningSnapshot<K> latest() { return head; }

    /** Attach at creation or at a checked transfer of the same search. */
    synchronized void forward(PlanChannel<K> owner, Scope domain) {
        if (parent == owner && scope == domain) return;
        if (owner == null || owner == this || domain == null ||
                parent != null && (parent != owner || scope != Scope.DELIVERY_ONLY))
            throw new IllegalStateException("Conflicting publication owner");
        parent = owner;
        scope = domain;
        if (head.revision() != 0) relay();
    }

    private void relay() {
        var plan = head.plan();
        if (scope == Scope.DELIVERY_ONLY && (plan == null || !plan.feasible())) return;
        boolean exact = scope == Scope.EXACT;
        boolean proof = exact && head.originalInfeasible() && head.requestedAmount() == parent.head.requestedAmount();
        var receipt = head.receipt();
        if (!exact && receipt != null && receipt.mode() != GraphMode.ACYCLIC) receipt = null;
        parent.commit(plan, proof, exact, token, true, receipt, proof ? head.originalReceipt() : null);
    }

    void proveOriginal() { commit(null, true, true, token, false); }

    /** The physical word alone pays for neither its options nor its optimality. */
    void witness(GraphPlan<K> plan, boolean completeDomain) {
        offer(plan, completeDomain, false);
    }

    /** Same verification as a witness. Only the owning comparator can replace
     * an equal-quantity incumbent. Keep its already approved sibling archive. */
    synchronized void improve(GraphPlan<K> plan, boolean completeDomain) {
        offer(plan, completeDomain, true);
    }

    private void offer(GraphPlan<K> plan, boolean completeDomain, boolean chosen) {
        if (!PlanRetention.usable(plan)) return;
        if (!plan.alternatives().isEmpty()) plan = plan.withAlternatives(List.of());
        var snapshot = head;
        if (completeDomain) {
            // A new word has no proof of its own. An existing proof against
            // original stock applies to every bill for this exact request.
            var status = plan.feasible() ? PlanRetention.interruptedStatus(plan)
                    : snapshot.originalInfeasible() && plan.amount() == snapshot.requestedAmount()
                            ? plan.result() : GraphPlan.Result.INCOMPLETE_MODEL;
            if (status != plan.result())
                plan = plan.reportedInDomain(status, plan.searchNodes(), plan.planningNanos());
        }
        var old = snapshot.plan();
        if (chosen && old != null && !old.alternatives().isEmpty() &&
                PlanRetention.sameWitness(old, plan))
            plan = plan.withAlternatives(old.alternatives());
        commit(plan, false, completeDomain, token, chosen);
    }

    /** An owner has chosen a new physical primary in a restricted domain.
     * The choice cannot attest to an option list or close original inventory. */
    void selectPrimary(GraphPlan<K> plan) {
        if (!PlanRetention.usable(plan)) return;
        if (!plan.alternatives().isEmpty()) plan = plan.withAlternatives(List.of());
        selectArchive(plan, false);
    }

    /** The owner has committed this frontier, including every sibling shown.
     * Never call for a list of proposals that still require verification. */
    void selectArchive(GraphPlan<K> plan, boolean completeDomain) {
        if (PlanRetention.usable(plan)) commit(plan, false, completeDomain, token, true);
    }

    void select(GraphPlan<K> plan) { selectArchive(plan, true); }

    /** Join the owner's final judgement with any stronger physical evidence.
     * The terminal API and the last event return the same immutable plan. */
    synchronized GraphPlan<K> settle(GraphPlan<K> plan) {
        select(plan);
        retired = true;
        var paid = head.plan();
        return paid != null ? paid : plan;
    }

    /** Close incoming edges even when cancelled. The owner can still attach
     * display metadata to an already accepted final program. */
    synchronized void retire() { retired = true; }

    private void commit(GraphPlan<K> candidate, boolean proof, boolean exact, Object source, boolean selected) {
        commit(candidate, proof, exact, source, selected, null, null);
    }

    private synchronized void commit(GraphPlan<K> candidate, boolean proof, boolean exact, Object source, boolean selected,
                                     CapturedProof.Receipt<K> offered, CapturedProof.Receipt<K> original) {
        if (retired && source != token) return;
        var old = head;
        var previous = old.plan();
        boolean blocked = proof || old.originalInfeasible();
        var next = previous;
        boolean adopted = false;
        if (candidate != null && candidate != previous) {
            long amount = old.requestedAmount();
            if (candidate.amount() > amount) throw new IllegalStateException("Wrong publication amount");
            boolean partial = candidate.amount() < amount;
            // A smaller order may supply a delivery. Its bill or negative
            // conclusion says nothing about fulfilling the original request.
            boolean replace = selected && (source == token || source == author);
            if ((!partial || candidate.feasible()) &&
                    (replace ? retain(candidate) == candidate :
                            PlanRetention.interrupted(previous, candidate) == candidate)) {
                // Quantity and seed optimality have different subjects.
                // An exact smaller order proves its own seed bounds only.
                if (!exact) next = candidate.restrictedArchive();
                else if (partial && (!selected || source != token))
                    next = candidate.reportedInDomain(GraphPlan.Result.FEASIBLE_NOT_PROVEN_OPTIMAL,
                            candidate.searchNodes(), candidate.planningNanos());
                else next = candidate;
                next = PlanRetention.join(next, previous);
                adopted = true;
            } else if (exact && !partial && previous != null) {
                // A second worker can contribute a bound without taking over
                // the incumbent or changing who selects its improvements.
                next = PlanRetention.join(previous, candidate);
            }
        }
        var shortage = old.originalReceipt() != null ? old.originalReceipt() : original;
        var receipt = old.receipt();
        if (receipt != null && !receipt.matches(next)) receipt = null;
        // A concrete subproblem can belong to a larger symbolic request.
        // Encode against the owner's model, never an inner binding list.
        if (capture != null && offered != null && offered.fixed() &&
                offered.mode() == capture.mode() && offered.amount() == old.requestedAmount()) offered = null;
        if (offered != null && offered.matches(next)) receipt = offered;
        if (capture != null && next != null && next.amount() == old.requestedAmount() &&
                (receipt == null || original != null && offered != receipt && !next.feasible()))
            receipt = CapturedProof.Receipt.live(capture, next, shortage);
        if (previous == next && old.originalInfeasible() == blocked &&
                receipt == old.receipt() && shortage == old.originalReceipt()) return;
        if (blocked && next != null && next.feasible() && next.amount() == old.requestedAmount())
            throw new Conflict();
        if (adopted) author = source;
        head = new PlanningSnapshot<>(old.revision() + 1, old.requestedAmount(), next, blocked, receipt, shortage);
        if (parent != null) relay();
    }

    GraphPlan<K> retain(GraphPlan<K> terminal) {
        var paid = head.plan();
        if (paid == null) return terminal;
        if (!PlanRetention.usable(terminal) || paid.feasible() &&
                (!terminal.feasible() || terminal.amount() < paid.amount())) return paid;
        return terminal;
    }

    static final class Conflict extends IllegalStateException {
        Conflict() { super("Conflicting inventory evidence"); }
    }
}
