package org.gtlcore.gtlcore.api.utils;

import org.gtlcore.gtlcore.utils.TextUtil;

import com.gregtechceu.gtceu.api.GTValues;
import com.gregtechceu.gtceu.utils.GTUtil;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Locale;

public final class PowerUtils {

    private PowerUtils() {}

    public static MutableComponent ampsText(long absPower) {
        int tier = GTUtil.getTierByVoltage(absPower);
        if (tier < 0 || tier > GTValues.MAX) {
            return Component.literal("");
        }
        double voltage = GTValues.V[tier];
        int extension = 0;
        if (tier == GTValues.MAX) {
            while (extension < 16 && absPower >= voltage * 4.0D) {
                voltage *= 4.0D;
                extension++;
            }
        }
        MutableComponent text = Component.literal(formatAmps((double) absPower / voltage) + "A ").withStyle(ChatFormatting.RED);
        appendTier(text, tier, extension);
        return text;
    }

    /** 按指定电压等级折算实际功率的电流并显示该等级；等级或功率无效时返回 null。 */
    @Nullable
    public static MutableComponent approxAmpsTextAtTier(double absPower, int tier) {
        if (!Double.isFinite(absPower) || absPower <= 0D || tier < 0 || tier > GTValues.MAX) return null;
        double amps = absPower / GTValues.V[tier];
        // 低于 1A 时两位小数会显示成 0A，改用四位有效数字。
        String formatted = amps >= 1D ? formatAmps(amps) :
                BigDecimal.valueOf(amps).round(new MathContext(4)).stripTrailingZeros().toPlainString();
        MutableComponent text = Component.literal(formatted + "A ").withStyle(ChatFormatting.RED);
        appendTier(text, tier, 0);
        return text;
    }

    private static void appendTier(MutableComponent text, int tier, int extension) {
        if (extension > 0) {
            text.append(Component.literal("M").withStyle(ChatFormatting.RED));
            text.append(Component.literal("A").withStyle(ChatFormatting.BLUE));
            text.append(Component.literal("X").withStyle(ChatFormatting.GREEN));
            text.append(Component.literal("+" + extension).withStyle(ChatFormatting.RED));
        } else {
            text.append(Component.literal(GTValues.VN[tier]).withStyle(style -> style.withColor(TextUtil.GTL_CORE$VC[tier])));
        }
    }

    public static String formatAmps(double amps) {
        String text = String.format(Locale.ROOT, "%.2f", amps);
        if (text.endsWith(".00")) {
            return text.substring(0, text.length() - 3);
        }
        if (text.endsWith("0")) {
            return text.substring(0, text.length() - 1);
        }
        return text;
    }
}
