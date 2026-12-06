package org.gtlcore.gtlcore.api.recipe;

import org.gtlcore.gtlcore.api.machine.trait.IRecipeStatus;

import com.gregtechceu.gtceu.api.machine.multiblock.CoilWorkableElectricMultiblockMachine;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.lookup.RecipeIterator;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 普通炉在首选配方因炉温不足被拒绝后继续遍历同一输入组的其他候选配方。
 * <p>
 * 原逻辑只把配方查找的第一条结果交给配方逻辑，炉温条件不满足时整轮查找就直接失败。这里把首条结果和后续候选串成一个迭代器：只有当本轮失败原因是
 * 炉温不足时才回头继续查找，并跳过已经拒绝过的配方。
 */
public final class CoilRecipeCandidates implements Iterator<GTRecipe> {

    private final CoilWorkableElectricMultiblockMachine furnace;
    private final IRecipeStatus status;
    private final Predicate<GTRecipe> canHandle;
    private GTRecipe next;
    private GTRecipe last;
    private Set<GTRecipe> rejected;
    private boolean exhausted;

    public CoilRecipeCandidates(CoilWorkableElectricMultiblockMachine furnace, IRecipeStatus status,
                                Predicate<GTRecipe> canHandle, GTRecipe first) {
        this.furnace = furnace;
        this.status = status;
        this.canHandle = canHandle;
        this.next = first;
    }

    @Override
    public boolean hasNext() {
        if (this.next != null) {
            return true;
        }
        if (this.exhausted) {
            return false;
        }

        RecipeResult failure = this.status.getRecipeStatus();
        if (this.rejected == null) {
            if (failure != RecipeResult.FAIL_NO_ENOUGH_TEMPERATURE) {
                this.exhausted = true;
                return false;
            }
            this.rejected = Collections.newSetFromMap(new IdentityHashMap<>());
        }

        this.rejected.add(this.last);
        RecipeIterator candidates = this.furnace.getRecipeType().getLookup()
                .getRecipeIterator(this.furnace, recipe -> !this.rejected.contains(recipe) && this.canHandle.test(recipe));
        while (candidates.hasNext()) {
            this.next = candidates.next();
            if (this.next != null) {
                return true;
            }
        }

        this.status.setRecipeStatus(failure != null && !failure.isSuccess() ? failure : RecipeResult.FAIL_NO_ENOUGH_TEMPERATURE);
        this.exhausted = true;
        return false;
    }

    @Override
    public GTRecipe next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        if (this.status.getRecipeStatus() == RecipeResult.FAIL_NO_ENOUGH_TEMPERATURE) {
            this.status.setRecipeStatus(null);
        }
        this.last = this.next;
        this.next = null;
        return this.last;
    }
}
