package org.gtlcore.gtlcore.config;

import dev.toma.configuration.config.Configurable;

/** Client-local rendering settings; never synchronized from a server. */
public class BloomOptions {

    public enum Mode {

        OFF,
        AUTO,
        FORCE_LOCAL,
        FORCE_PBR;

        public boolean local(boolean shaders) {
            return this == FORCE_LOCAL || this == AUTO && !shaders;
        }

        public boolean pbr() {
            return this == AUTO || this == FORCE_PBR;
        }
    }

    @Configurable
    @Configurable.Comment("config.gtlcore.option.bloomMode.comment")
    public Mode bloomMode = Mode.AUTO;

    @Configurable
    public Local local = new Local();

    @Configurable
    public Pbr pbr = new Pbr();

    public enum Quality {
        PERFORMANCE,
        QUALITY
    }

    public static class Local {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.bloomQuality.comment")
        public Quality bloomQuality = Quality.PERFORMANCE;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.glowStyle.comment")
        public GlowStyle glowStyle = GlowStyle.NATURAL;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.glowStyleStrength.comment")
        public double glowStyleStrength = 1.0;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.bloomOcclusion.comment")
        public double bloomOcclusion = 0.85;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 6)
        @Configurable.Comment("config.gtlcore.option.bloomStrength.comment")
        public double bloomStrength = 1.7;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.bloomRadius.comment")
        public double bloomRadius = 1.0;

        @Configurable
        @Configurable.DecimalRange(min = 0.1, max = 16)
        @Configurable.Comment("config.gtlcore.option.bloomBuildBudgetMs.comment")
        public double bloomBuildBudgetMs = 1.5;
    }

    public static class Pbr {

        @Configurable
        @Configurable.Comment("config.gtlcore.option.emissiveOnly.comment")
        public boolean emissiveOnly = false;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.materialStyle.comment")
        public PbrStyle materialStyle = PbrStyle.BALANCED;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.emissionContrast.comment")
        public double emissionContrast = 0.65;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.indicatorEmission.comment")
        public double indicatorEmission = 0.9;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.screenEmission.comment")
        public double screenEmission = 1.0;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.coreEmission.comment")
        public double coreEmission = 1.0;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.defaultEmission.comment")
        public double defaultEmission = 1.0;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.generateSurfaceMaterials.comment")
        public boolean generateSurfaceMaterials = true;

        @Configurable
        @Configurable.Comment("config.gtlcore.option.generateSurfaceNormals.comment")
        public boolean generateSurfaceNormals = true;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.surfaceVariation.comment")
        public double surfaceVariation = 0.65;

        @Configurable
        @Configurable.DecimalRange(min = 0, max = 1)
        @Configurable.Comment("config.gtlcore.option.surfaceNormalStrength.comment")
        public double surfaceNormalStrength = 0.6;
    }
}
