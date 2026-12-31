package org.gtlcore.gtlcore.client.terminal;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.config.ConfigHolder.TerminalOptions.Anchor;

import dev.toma.configuration.config.ConfigHolder;
import dev.toma.configuration.config.io.ConfigIO;
import dev.toma.configuration.config.value.ConfigValue;
import dev.toma.configuration.config.value.IntValue;
import dev.toma.configuration.config.value.ObjectValue;

final class TerminalPreferences {

    private TerminalPreferences() {}

    static float appScale() {
        int percent = org.gtlcore.gtlcore.config.ConfigHolder.INSTANCE.terminal.appScale;
        return Math.max(10, Math.min(200, percent)) / 100f;
    }

    static Anchor anchor() {
        return org.gtlcore.gtlcore.config.ConfigHolder.INSTANCE.terminal.appAnchor;
    }

    static ConfigHolder<?> config() {
        return ConfigHolder.getConfig(GTLCore.MOD_ID).orElseThrow();
    }

    static void save(int percent, Anchor anchor) {
        var config = config();
        var options = ((ObjectValue) config.getValueMap().get("terminal")).get();
        // The config serializer reads its own value objects, not the fields on the mod instance.
        ((IntValue) options.get("appScale")).set(percent);
        setOption(options.get("appAnchor"), anchor);
        ConfigIO.saveClientValues(config);
    }

    static String layout() {
        return org.gtlcore.gtlcore.config.ConfigHolder.INSTANCE.terminal.appLayout;
    }

    static void saveLayout(String layout) {
        var config = config();
        var options = ((ObjectValue) config.getValueMap().get("terminal")).get();
        setOption(options.get("appLayout"), layout);
        ConfigIO.saveClientValues(config);
    }

    private static <T> void setOption(ConfigValue<T> value, Object option) {
        value.set(value.getValueType().cast(option));
    }
}
