package org.gtlcore.gtlcore.api.recipe;

import org.gtlcore.gtlcore.api.machine.trait.IRecipeStatus;

import com.gregtechceu.gtceu.api.capability.recipe.IRecipeCapabilityHolder;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.lookup.RecipeIterator;

import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 同一输入组的候选配方迭代器。
 * <p>
 * 配方查找原本只把第一条候选交给配方逻辑，只要这一条因为炉温、并行、条件等原因无法成立，整轮查找就直接失败，后面的候选永远没机会。
 * 这里把候选做成按需拉取：先用已经找到的第一条，之后<b>只有在当前这一条被配方逻辑确认不可用后</b>（{@code handleSearchingRecipes}
 * 只有在 {@code checkMatchedRecipeAvailable} 返回 false 时才会继续取下一个），才重新按同一输入组查询下一条候选，并跳过已经试过的配方。
 * <p>
 * 因此不会出现“跳过本来能跑的配方”：可用的配方一旦被取到就会被立刻装配并结束查找。
 */
public final class RecipeCandidates implements Iterator<GTRecipe> {

    /**
     * 单轮查找最多再追加候选的次数，避免大批量同输入组配方反复查询。
     */
    private static final int MAX_ADDITIONAL_CANDIDATES = 32;

    private final IRecipeCapabilityHolder holder;
    private final GTRecipeType recipeType;
    private final Predicate<GTRecipe> canHandle;
    private final @Nullable IRecipeStatus status;
    private final Set<GTRecipe> rejected = Collections.newSetFromMap(new IdentityHashMap<>());

    private GTRecipe pending;
    private @Nullable RecipeResult lastFailure;
    private int rounds;
    private boolean exhausted;

    public RecipeCandidates(IRecipeCapabilityHolder holder, @Nullable GTRecipeType recipeType,
                            Predicate<GTRecipe> canHandle, @Nullable IRecipeStatus status, GTRecipe first) {
        this.holder = holder;
        this.recipeType = recipeType;
        this.canHandle = canHandle;
        this.status = status;
        this.pending = first;
    }

    @Override
    public boolean hasNext() {
        if (this.pending != null) {
            return true;
        }
        if (this.exhausted) {
            return false;
        }

        // 能走到这里说明上一条候选已经被配方逻辑判定不可用，这时才去查下一条。
        if (this.recipeType == null || this.rounds >= MAX_ADDITIONAL_CANDIDATES) {
            this.exhausted = true;
            restoreFailure();
            return false;
        }
        this.rounds++;

        RecipeIterator candidates = this.recipeType.getLookup()
                .getRecipeIterator(this.holder, recipe -> !this.rejected.contains(recipe) && this.canHandle.test(recipe));
        while (candidates.hasNext()) {
            GTRecipe candidate = candidates.next();
            if (candidate != null) {
                this.pending = candidate;
                return true;
            }
        }

        this.exhausted = true;
        restoreFailure();
        return false;
    }

    @Override
    public GTRecipe next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        GTRecipe result = this.pending;
        this.pending = null;
        this.rejected.add(result);

        // 上一条候选的失败原因不再适用于本次尝试，先清空，避免可用的配方被上一次失败的原因标记。
        if (this.status != null) {
            RecipeResult current = this.status.getRecipeStatus();
            if (current != null && !current.isSuccess()) {
                this.lastFailure = current;
                this.status.setRecipeStatus(null);
            }
        }
        return result;
    }

    /**
     * 所有候选都不可用时，把最后一个失败原因放回去，保证界面仍然显示真实的失败原因。
     */
    private void restoreFailure() {
        if (this.status != null && this.lastFailure != null && this.status.getRecipeStatus() == null) {
            this.status.setRecipeStatus(this.lastFailure);
        }
    }
}
