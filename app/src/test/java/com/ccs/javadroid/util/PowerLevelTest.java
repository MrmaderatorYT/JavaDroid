package com.ccs.javadroid.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** When the app starts to save the battery, and how hard. */
public class PowerLevelTest {

    private static PowerLevel auto(int battery, boolean charging, boolean saver, boolean warm, boolean hot) {
        PowerLevel.Device d = new PowerLevel.Device();
        d.battery = battery;
        d.charging = charging;
        d.systemSaver = saver;
        d.warm = warm;
        d.hot = hot;
        return PowerLevel.of(PowerSavingManager.MODE_AUTO, d, 40, 15);
    }

    @Test
    public void automaticFollowsTheBattery() {
        assertEquals(PowerLevel.PERFORMANCE, auto(40, false, false, false, false));
        assertEquals(PowerLevel.MODERATE, auto(39, false, false, false, false));
        assertEquals(PowerLevel.MODERATE, auto(15, false, false, false, false));
        assertEquals(PowerLevel.MAXIMUM, auto(14, false, false, false, false));
        assertEquals("on the charger the percentage does not matter",
                PowerLevel.PERFORMANCE, auto(5, true, false, false, false));
    }

    @Test
    public void heatAndAndroidsOwnSaverCount() {
        assertEquals(PowerLevel.MODERATE, auto(90, false, true, false, false));
        assertEquals(PowerLevel.MODERATE, auto(90, true, false, true, false));
        assertEquals(PowerLevel.MAXIMUM, auto(90, true, false, false, true));
    }

    @Test
    public void aChosenLevelStaysWhateverTheDeviceSays() {
        PowerLevel.Device d = new PowerLevel.Device();
        d.battery = 1;
        d.hot = true;
        assertEquals(PowerLevel.PERFORMANCE, PowerLevel.of(PowerSavingManager.MODE_DISABLED, d, 40, 15));
        assertEquals(PowerLevel.MODERATE, PowerLevel.of(PowerSavingManager.MODE_MODERATE, d, 40, 15));
        d.battery = 100;
        d.hot = false;
        assertEquals(PowerLevel.MAXIMUM, PowerLevel.of(PowerSavingManager.MODE_ALWAYS_SAVING, d, 40, 15));
    }
}
