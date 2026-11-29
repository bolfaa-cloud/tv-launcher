package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Анис ТВ: guard against a faulty front-panel keypad ("MTK TV KEYPAD") that presses MENU on its own.
 *
 * Every key from the panel is swallowed, so phantom presses open nothing. A panel press while the screen is off
 * still wakes the TV (the system decides that before any app sees the key), so when the TV has just woken up and
 * the first thing to arrive is a panel key rather than one from the remote, the guard puts the TV straight back to
 * sleep. The panel's power button is unaffected: the system handles power itself and never passes it here.
 */
public class PanelKeyGuardService extends AccessibilityService {
    private static final String TAG = "PanelKeyGuard";
    /** How long after the screen comes on a panel key still counts as the one that woke the TV. */
    static final long WAKE_WINDOW_MS = 20_000L;

    private long screenOnAt;
    private boolean remoteSinceScreenOn;

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                screenOnAt = SystemClock.elapsedRealtime();
                remoteSinceScreenOn = false;
                Log.i(TAG, "screen on");
            }
        }
    };

    /**
     * adb shell am broadcast -a com.bolfaa.anistv.PANEL_GUARD_TEST_SLEEP: runs the same back-to-sleep action as a
     * panel wake, to check it on a TV whose panel cannot be pressed on demand. Only senders holding DUMP (the adb
     * shell, not ordinary apps) can trigger it.
     */
    static final String ACTION_TEST_SLEEP = "com.bolfaa.anistv.PANEL_GUARD_TEST_SLEEP";

    private final BroadcastReceiver testReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            Log.i(TAG, "test: back to sleep");
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        registerReceiver(screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
        IntentFilter test = new IntentFilter(ACTION_TEST_SLEEP);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(testReceiver, test, android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(testReceiver, test, android.Manifest.permission.DUMP, null);
        }
        Log.i(TAG, "connected");
    }

    @Override
    public void onDestroy() {
        for (BroadcastReceiver r : new BroadcastReceiver[]{screenReceiver, testReceiver}) {
            try {
                unregisterReceiver(r);
            } catch (IllegalArgumentException ignored) {
                // never registered
            }
        }
        super.onDestroy();
    }

    /** The panel buttons on the TV itself, by the name the driver gives them. */
    static boolean isPanel(String deviceName) {
        return deviceName != null && deviceName.toUpperCase(java.util.Locale.ROOT).contains("KEYPAD");
    }

    /** True when a panel key arriving now should put the TV back to sleep. */
    static boolean shouldSleep(long now, long screenOnAt, boolean remoteSinceScreenOn) {
        return screenOnAt > 0 && !remoteSinceScreenOn && now - screenOnAt >= 0 && now - screenOnAt < WAKE_WINDOW_MS;
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        InputDevice device = InputDevice.getDevice(event.getDeviceId());
        String name = device != null ? device.getName() : null;
        if (!isPanel(name)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) remoteSinceScreenOn = true;
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        Log.i(TAG, "panel key " + KeyEvent.keyCodeToString(event.getKeyCode()) + " action=" + event.getAction()
                + " " + (now - screenOnAt) + " ms after screen on, remote=" + remoteSinceScreenOn);
        if (shouldSleep(now, screenOnAt, remoteSinceScreenOn)) {
            Log.i(TAG, "woken by the panel: back to sleep");
            screenOnAt = 0;   // once per wake-up
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
        return true;   // swallowed either way
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }
}
