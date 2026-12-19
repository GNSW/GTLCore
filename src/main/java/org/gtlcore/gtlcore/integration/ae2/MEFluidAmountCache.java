package org.gtlcore.gtlcore.integration.ae2;

public final class MEFluidAmountCache {

    private long cachedAmount;
    private String cachedText;
    private boolean hasValue;

    public String format(long amountMb) {
        if (!hasValue || cachedAmount != amountMb) {
            cachedAmount = amountMb;
            cachedText = MEFluidUnits.formatDisplayAmount(amountMb);
            hasValue = true;
        }
        return cachedText;
    }
}
