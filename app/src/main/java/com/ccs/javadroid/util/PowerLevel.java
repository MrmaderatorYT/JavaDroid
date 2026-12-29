package com.ccs.javadroid.util;

/** How much is given up for the battery. Each level has a profile of its own. */
public enum PowerLevel {

    /** Nothing is. */
    PERFORMANCE("perf_"),
    /** Only what costs a lot and is missed little; the code still gets checked, less often. */
    MODERATE("mid_"),
    /** Everything that is not editing. */
    MAXIMUM("ps_");

    final String prefix;

    PowerLevel(String prefix) {
        this.prefix = prefix;
    }

    /** What the device reports about itself at the moment. */
    static final class Device {
        int battery = 100;
        boolean charging;
        /** Android's own Battery Saver, when the user wants it respected. */
        boolean systemSaver;
        boolean warm;
        boolean hot;
    }

    /**
     * The level for a mode chosen in the settings.
     *
     * @param moderateBelow battery percentage under which automatic mode starts to save
     * @param maximumBelow  percentage under which it saves all it can
     */
    static PowerLevel of(int mode, Device device, int moderateBelow, int maximumBelow) {
        switch (mode) {
            case PowerSavingManager.MODE_DISABLED:
            case PowerSavingManager.MODE_ALWAYS_PERFORMANCE:
                return PERFORMANCE;
            case PowerSavingManager.MODE_MODERATE:
                return MODERATE;
            case PowerSavingManager.MODE_ALWAYS_SAVING:
                return MAXIMUM;
            default:
                break;
        }
        if (device.hot) return MAXIMUM;
        if (!device.charging && device.battery < maximumBelow) return MAXIMUM;
        if (device.systemSaver || device.warm) return MODERATE;
        return !device.charging && device.battery < moderateBelow ? MODERATE : PERFORMANCE;
    }
}
