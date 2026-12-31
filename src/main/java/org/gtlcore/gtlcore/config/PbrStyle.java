package org.gtlcore.gtlcore.config;

/** Art direction for generated LabPBR channels. Material identity comes from the resource pack. */
public enum PbrStyle {

    CLASSIC(0, 0, 1, 1),
    SOFT(0.25, -14, 0.6, 0.55),
    BALANCED(0.60, 0, 1, 1),
    CRISP(1, 14, 1.45, 1.55);

    public final double emissionContrast;
    public final int polish;
    public final double detail;
    public final double relief;

    PbrStyle(double emissionContrast, int polish, double detail, double relief) {
        this.emissionContrast = emissionContrast;
        this.polish = polish;
        this.detail = detail;
        this.relief = relief;
    }
}
