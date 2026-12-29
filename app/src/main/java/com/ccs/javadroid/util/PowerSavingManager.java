package com.ccs.javadroid.util;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Zero-overhead dynamic power saving and battery monitor.
 *
 * <p>Instead of polling the system or executing expensive IPC binder round-trips
 * on every keystroke, this manager listens to system power/battery broadcasts and
 * thermal status changes. Queries like {@link #isPowerSavingActive()} are instant
 * in-memory O(1) reads with zero IPC latency and zero object allocations.</p>
 */
public final class PowerSavingManager {
    public static final int MODE_AUTO = 0;
    public static final int MODE_DISABLED = 1;
    public static final int MODE_ALWAYS_PERFORMANCE = 2;
    /** Maximum saving, always. */
    public static final int MODE_ALWAYS_SAVING = 3;
    public static final int MODE_MODERATE = 4;

    public interface Listener {
        /** The level changed. */
        void onPowerLevelChanged(PowerLevel level);
    }

    private final AppPreferences prefs;
    private final Context context;
    private final PowerManager powerManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    private volatile PowerLevel announced = PowerLevel.PERFORMANCE;
    private volatile boolean cachedCharging;
    private volatile int cachedBatteryLevel = 100;
    private volatile boolean cachedSystemPowerSave;
    private volatile int cachedThermal;
    private volatile boolean receiverRegistered;

    private final BroadcastReceiver powerReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                updateBatteryFromIntent(intent);
            } else if (PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(action)
                    || Intent.ACTION_POWER_CONNECTED.equals(action)
                    || Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
                recomputeState();
            }
        }
    };

    private Object thermalListener;

    public PowerSavingManager(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new AppPreferences(context);
        this.powerManager = (PowerManager) this.context.getSystemService(Context.POWER_SERVICE);

        // Initial sample
        sampleInitialState();
        registerReceivers();
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    private void registerReceivers() {
        if (receiverRegistered) return;
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_BATTERY_CHANGED);
            filter.addAction(Intent.ACTION_POWER_CONNECTED);
            filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
            filter.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            context.registerReceiver(powerReceiver, filter);
            receiverRegistered = true;
        } catch (Throwable ignored) {}

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            try {
                PowerManager.OnThermalStatusChangedListener tl = status -> {
                    cachedThermal = status;
                    recomputeState();
                };
                powerManager.addThermalStatusListener(tl);
                thermalListener = tl;
            } catch (Throwable ignored) {}
        }
    }

    public void destroy() {
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(powerReceiver);
            } catch (Throwable ignored) {}
            receiverRegistered = false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null && thermalListener != null) {
            try {
                powerManager.removeThermalStatusListener((PowerManager.OnThermalStatusChangedListener) thermalListener);
            } catch (Throwable ignored) {}
            thermalListener = null;
        }
        listeners.clear();
    }

    private void sampleInitialState() {
        try {
            Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                updateBatteryFromIntent(battery);
            } else {
                recomputeState();
            }
        } catch (Throwable t) {
            recomputeState();
        }
    }

    private void updateBatteryFromIntent(Intent battery) {
        int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        cachedCharging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;

        int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level >= 0 && scale > 0) {
            cachedBatteryLevel = (int) ((level / (float) scale) * 100);
        }

        recomputeState();
    }

    private synchronized void recomputeState() {
        if (powerManager != null) {
            try {
                cachedSystemPowerSave = powerManager.isPowerSaveMode();
            } catch (Throwable ignored) {}
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            try {
                cachedThermal = powerManager.getCurrentThermalStatus();
            } catch (Throwable ignored) {}
        }

        PowerLevel now = level();
        if (announced != now) {
            announced = now;
            notifyListeners(now);
        }
    }

    private void notifyListeners(PowerLevel level) {
        mainHandler.post(() -> {
            for (Listener l : listeners) {
                try {
                    l.onPowerLevelChanged(level);
                } catch (Throwable ignored) {}
            }
        });
    }

    public int getMode() {
        return prefs.getPowerSavingMode();
    }

    public void setMode(int mode) {
        prefs.setPowerSavingMode(mode);
        recomputeState();
    }

    public void invalidate() {
        recomputeState();
    }

    /** How much is being given up right now. */
    public PowerLevel level() {
        com.ccs.javadroid.profiler.PerformanceMonitor monitor =
                com.ccs.javadroid.profiler.PerformanceMonitor.get();
        if (monitor != null && monitor.isLowMemoryDevice()) return PowerLevel.MAXIMUM;
        PowerLevel.Device device = new PowerLevel.Device();
        device.battery = cachedBatteryLevel;
        device.charging = cachedCharging;
        device.systemSaver = cachedSystemPowerSave && prefs.isPowerSavingRespectSystem();
        // THERMAL_STATUS_MODERATE and THERMAL_STATUS_SEVERE, which Android 9 does not have.
        device.warm = cachedThermal >= 2;
        device.hot = cachedThermal >= 3;
        return PowerLevel.of(getMode(), device, prefs.getPowerSavingBatteryThreshold(),
                prefs.getPowerSavingCriticalThreshold());
    }

    public boolean isPowerSavingActive() {
        return level() != PowerLevel.PERFORMANCE;
    }

    /**
     * Whether everything is allowed whatever the editor's own switches say.
     * Not so with saving disabled: there the switches decide.
     */
    private boolean byOwnSwitch() {
        return getMode() == MODE_DISABLED && level() == PowerLevel.PERFORMANCE;
    }

    private boolean runs(PowerFeature feature, boolean ownSwitch) {
        return byOwnSwitch() ? ownSwitch : prefs.isInProfile(level(), feature);
    }

    public int getProblemsScanIntervalMs() {
        switch (level()) {
            case MAXIMUM:
                return prefs.getPowerSavingScanIntervalSec() * 1000;
            case MODERATE:
                return Math.max(5, prefs.getPowerSavingScanIntervalSec() / 6) * 1000;
            default:
                return byOwnSwitch() ? 2_500 : 1_200;
        }
    }

    public boolean shouldAutoSave() {
        return runs(PowerFeature.AUTO_SAVE, prefs.isAutoSave());
    }

    public boolean shouldFormatOnSave() {
        return runs(PowerFeature.FORMAT_ON_SAVE, prefs.isFormatOnSave());
    }

    /** Motion that carries no meaning: the gliding cursor and its blinking. */
    public boolean shouldReduceAnimations() {
        return isPowerSavingActive() && prefs.isPowerSavingReduceAnimations();
    }

    public boolean shouldCapRefreshRate() {
        return isPowerSavingActive() && prefs.isPowerSavingCapRefreshRate();
    }

    /** Whether the screen should go black until the battery is better. */
    public boolean shouldUseBlackTheme() {
        return level() == PowerLevel.MAXIMUM && prefs.isPowerSavingBlackTheme();
    }

    public boolean shouldUseMinimap(boolean landscape) {
        return prefs.isMinimap(landscape) && runs(PowerFeature.MINIMAP, true);
    }

    public boolean shouldUseAstHighlighting() {
        return prefs.isAstHighlighting() && runs(PowerFeature.AST_HIGHLIGHTING, true);
    }

    public boolean shouldRunInlayHints() {
        return prefs.isInlayHintsEnabled() && runs(PowerFeature.INLAY_HINTS, true);
    }

    public boolean shouldRunGitGutter() {
        return runs(PowerFeature.GIT_GUTTER, true);
    }

    public int getLiveMetricsIntervalMs() {
        switch (level()) {
            case MAXIMUM:  return 2000;
            case MODERATE: return 1500;
            default:       return byOwnSwitch() ? 1000 : 500;
        }
    }

    public boolean shouldRunTodoScan() {
        return shouldRunLiveProblems();
    }

    public boolean shouldRunLiveProblems() {
        return runs(PowerFeature.LIVE_PROBLEMS, prefs.isLiveProblemsEnabled());
    }
}
