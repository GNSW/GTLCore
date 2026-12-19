package org.gtlcore.gtlcore.integration.ae2.pattern;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.ae2.manipulator.ManipulatorPatternSharing;
import org.gtlcore.gtlcore.integration.ae2.pattern.PatternQuickUploadService.Target;

import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.IO;
import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.feature.IRecipeLogicMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiPart;
import com.gregtechceu.gtceu.api.machine.multiblock.PartAbility;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;

import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

import appeng.api.crafting.IPatternDetails;
import appeng.api.implementations.blockentities.ICraftingMachine;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionHost;
import appeng.blockentity.crafting.IMolecularAssemblerSupportedPattern;
import appeng.blockentity.crafting.MolecularAssemblerBlockEntity;
import appeng.helpers.patternprovider.PatternProviderLogicHost;
import appeng.menu.me.common.MEStorageMenu;
import appeng.parts.AEBasePart;
import com.glodblock.github.extendedae.common.tileentities.TileExMolecularAssembler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class PatternProviderTargets {

    public static final ResourceLocation MANUAL = GTLCore.id("manual");

    private PatternProviderTargets() {}

    // Addresses stay server-side. A cable bus can host several independent providers.
    public record Address(@Nullable Direction side) {

        @Nullable
        PatternProviderLogicHost resolve(ServerPlayer player, Target target) {
            if (!(player.containerMenu instanceof MEStorageMenu menu)) return null;
            var node = menu.getNetworkNode();
            var level = player.server.getLevel(target.levelKey());
            if (node == null || level == null || !level.hasChunkAt(target.bufferPos())) return null;
            var provider = ManipulatorPatternSharing.host(level.getBlockEntity(target.bufferPos()), side);
            if (!(provider instanceof IActionHost host)) return null;
            var providerNode = host.getActionableNode();
            return providerNode != null && providerNode.isActive() && providerNode.getGrid() == node.getGrid() ? provider : null;
        }
    }

    static PatternQuickUploadMatch<Target> find(IGrid grid, ItemStack stack, IPatternDetails pattern,
                                                Set<ResourceLocation> types) {
        List<PatternProviderLogicHost> available = new ArrayList<>();
        List<Target> matches = new ArrayList<>();
        boolean boundFull = false;
        for (Class<?> type : grid.getMachineClasses()) {
            if (!PatternProviderLogicHost.class.isAssignableFrom(type)) continue;
            for (var host : grid.getActiveMachines(type.asSubclass(PatternProviderLogicHost.class))) {
                if (!host.isVisibleInTerminal()) continue;
                var bindings = ((PatternProviderBindings) host.getLogic()).gtlcore$bindings();
                ResourceLocation bound = bindings.isEmpty() ? null : types.stream().filter(bindings::contains).findFirst().orElse(null);
                if (bound == null) {
                    available.add(host);
                } else if (PatternQuickUploadService.canAcceptPattern(host, stack)) {
                    matches.add(target(host, bound, "bound"));
                } else {
                    boundFull = true;
                }
            }
        }
        if (!matches.isEmpty()) return PatternQuickUploadMatch.select(matches);

        available.removeIf(host -> !PatternQuickUploadService.canAcceptPattern(host, stack));
        List<Candidate> choices = new ArrayList<>();
        for (var host : available) {
            var settings = (PatternProviderBindings) host.getLogic();
            Candidate candidate;
            if (boundFull) {
                // A full explicit destination must not silently reroute the pattern.
                candidate = new Candidate(host, null, "full");
            } else if (types.isEmpty()) {
                candidate = new Candidate(host, null, "unknown_type");
            } else if (!settings.gtlcore$bindings().isEmpty()) {
                candidate = new Candidate(host, null, "other_binding");
            } else {
                candidate = detect(host, settings, pattern, types);
            }
            if (candidate.type() != null) matches.add(candidate.target());
            else choices.add(candidate);
            GTLCore.LOGGER.debug("[PatternQuickUpload] provider={} {} side={} requested={} bindings={} result={} matched={}",
                    host.getBlockEntity().getLevel().dimension().location(), host.getBlockEntity().getBlockPos(),
                    host instanceof AEBasePart part ? part.getSide() : null, types, settings.gtlcore$bindings(), candidate.mode(), candidate.type());
        }
        if (!matches.isEmpty() || choices.isEmpty()) return PatternQuickUploadMatch.select(matches);
        return new PatternQuickUploadMatch<>(PatternQuickUploadMatch.Status.MANUAL, choices.stream().map(Candidate::target).toList());
    }

    private record Candidate(PatternProviderLogicHost host, @Nullable ResourceLocation type, String mode) {

        Target target() {
            return PatternProviderTargets.target(host, type, mode);
        }
    }

    private static Candidate detect(PatternProviderLogicHost host, PatternProviderBindings settings,
                                    IPatternDetails pattern, Set<ResourceLocation> types) {
        var block = host.getBlockEntity();
        var level = block.getLevel();
        boolean molecular = pattern instanceof IMolecularAssemblerSupportedPattern;
        String reason = molecular ? "no_assembler" : "no_input";
        Set<GTRecipeType> supported = new LinkedHashSet<>();
        for (var side : settings.gtlcore$outputSides()) {
            var pos = block.getBlockPos().relative(side);
            if (!level.hasChunkAt(pos)) continue;
            if (molecular) {
                var adjacent = level.getBlockEntity(pos);
                if (!(adjacent instanceof MolecularAssemblerBlockEntity || adjacent instanceof TileExMolecularAssembler)) continue;
                if (((ICraftingMachine) adjacent).acceptsPlans()) {
                    return new Candidate(host, types.iterator().next(), "automatic");
                }
                reason = "assembler_locked";
                continue;
            }
            var machine = MetaMachine.getMachine(level, pos);
            if (machine instanceof IMultiPart part && isRecipeInput(part)) {
                var controllers = PatternQuickUploadService.formedControllers(part);
                if (GTLCore.LOGGER.isDebugEnabled()) {
                    GTLCore.LOGGER.debug("[PatternQuickUpload] input={} {} controllers={}", pos, machine.getDefinition().getId(),
                            controllers.stream().map(controller -> controller.self().getPos()).toList());
                }
                reason = controllers.isEmpty() ? "no_controller" : "no_recipe_map";
                supported.addAll(PatternQuickUploadService.getSupportedRecipeTypes(controllers));
            } else if (machine instanceof IRecipeLogicMachine single && !(machine instanceof IMultiController)) {
                var active = single.getRecipeType();
                if (active != null) PatternQuickUploadService.addExpandedRecipeType(supported, active);
            }
        }
        for (var recipe : supported) {
            if (recipe.registryName != null && PatternQuickUploadService.recipeTypeMatches(recipe, types)) {
                return new Candidate(host, recipe.registryName, "automatic");
            }
        }
        if (!supported.isEmpty()) {
            reason = "wrong_type";
            GTLCore.LOGGER.debug("[PatternQuickUpload] provider={} supported={} requested={}", block.getBlockPos(), supported, types);
        }
        return new Candidate(host, null, reason);
    }

    private static boolean isRecipeInput(IMultiPart part) {
        Block block = part.self().getBlockState().getBlock();
        if (PartAbility.IMPORT_ITEMS.isApplicable(block) || PartAbility.IMPORT_FLUIDS.isApplicable(block)) return true;
        return part.getRecipeHandlers().stream().anyMatch(handler -> handler.getHandlerIO().support(IO.IN) &&
                (handler.getCapability() == ItemRecipeCapability.CAP || handler.getCapability() == FluidRecipeCapability.CAP));
    }

    private static Target target(PatternProviderLogicHost host, @Nullable ResourceLocation type, String mode) {
        var block = host.getBlockEntity();
        var pos = block.getBlockPos();
        var group = host.getTerminalGroup();
        Direction side = host instanceof AEBasePart part ? part.getSide() : null;
        Component name = group.name();
        if (side != null) name = name.copy().append(" · ").append(Component.translatable("direction.gtlcore." + side.getName()));
        var label = Component.translatable("gui.gtlcore.provider." + mode);
        if (type != null) label.append(" · ").append(PatternQuickUploadMetadata.recipeTypeName(type));
        var inventory = host.getTerminalPatternInventory();
        int occupied = 0;
        for (int slot = 0; slot < inventory.size(); slot++) {
            if (!inventory.getStackInSlot(slot).isEmpty()) occupied++;
        }
        label.append(" · " + occupied + "/" + inventory.size());
        return new Target(block.getLevel().dimension(), pos, name, type == null ? MANUAL : type,
                label, group.icon(), null, List.of(pos), new Address(side));
    }
}
