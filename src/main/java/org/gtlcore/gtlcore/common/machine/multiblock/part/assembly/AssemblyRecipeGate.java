package org.gtlcore.gtlcore.common.machine.multiblock.part.assembly;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * 机器过滤 ME 库存输入总成的按需扣料范围。
 * <p>
 * 模拟阶段只登记本次配方要用的量并做预留，真正扣料时再统一提交；任一笔扣料数量不足时把已经扣下的部分退回网络，避免配方吃料和失败扣料互相污染。
 */
public final class AssemblyRecipeGate {

    private static final ThreadLocal<AssemblyRecipeGate> CURRENT = new ThreadLocal<>();

    private final Map<Stock, Long> reserved = new LinkedHashMap<>();
    private final List<Debit> debits = new ArrayList<>();

    public AssemblyRecipeGate() {}

    /**
     * 在同一个扣料范围内执行 {@code consume}。
     *
     * @param simulate 为 true 时只做模拟，不提交扣料
     */
    public static boolean run(boolean simulate, BooleanSupplier consume) {
        AssemblyRecipeGate previous = CURRENT.get();
        AssemblyRecipeGate gate = new AssemblyRecipeGate();
        CURRENT.set(gate);
        try {
            return consume.getAsBoolean() && (simulate || gate.commit());
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    static boolean isScoped() {
        return CURRENT.get() != null;
    }

    static long available(FilteredAssemblyPartMachine part, MEStorage storage, AEKey key, long need, boolean simulate) {
        AssemblyRecipeGate gate = CURRENT.get();
        if (gate == null) {
            return simulate ? storage.extract(key, need, Actionable.SIMULATE, part.getActionSource()) : 0L;
        }
        Stock stock = new Stock(storage, key);
        long already = gate.reserved.getOrDefault(stock, 0L);
        long requested = need + Math.min(already, Long.MAX_VALUE - need);
        long available = storage.extract(key, requested, Actionable.SIMULATE, part.getActionSource());
        long amount = Math.max(0L, available - already);
        if (amount > 0L) {
            gate.reserved.put(stock, already + amount);
            gate.debits.add(new Debit(part, stock, amount));
        }
        return amount;
    }

    private boolean commit() {
        List<Debit> extracted = new ArrayList<>();
        for (Debit debit : this.debits) {
            long amount = debit.stock.storage.extract(debit.stock.key, debit.amount, Actionable.MODULATE, debit.part.getActionSource());
            if (amount > 0L) {
                extracted.add(new Debit(debit.part, debit.stock, amount));
            }
            if (amount != debit.amount) {
                for (Debit entry : extracted) {
                    long returned = entry.stock.storage.insert(entry.stock.key, entry.amount, Actionable.MODULATE, entry.part.getActionSource());
                    if (returned < entry.amount) {
                        entry.part.refundLater(entry.stock.key, entry.amount - returned);
                    }
                    entry.part.stockDirty();
                }
                return false;
            }
        }
        return true;
    }

    private record Debit(FilteredAssemblyPartMachine part, Stock stock, long amount) {}

    private record Stock(MEStorage storage, AEKey key) {}
}
