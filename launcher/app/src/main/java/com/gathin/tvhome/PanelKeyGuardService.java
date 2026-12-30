package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Анис ТВ: guard against a faulty front-panel keypad ("MTK TV KEYPAD") that presses MENU on its own.
 *
 * Every key from the panel is swallowed, so phantom presses open nothing. A panel press while the screen is off
 * still wakes the TV: the system decides that before any app sees the key, and an app cannot tell such a wake from
 * the remote's power button. Going straight back to sleep therefore fought the viewer (and flapped every few seconds
 * once the keypad pressed non-stop). So the TV goes back to sleep only when nobody is there: IDLE_MS after it woke,
 * with a panel key seen, no key from any other device, and the launcher still on screen rather than an app.
 */
public class PanelKeyGuardService extends AccessibilityService {
    private static final String TAG = "PanelKeyGuard";
    /** How long the TV stays on, untouched and on the launcher, before a panel wake is undone. */
    static final long IDLE_MS = 5 * 60_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable idleCheck = this::sleepIfNobodyIsThere;
    private boolean remoteSinceScreenOn;
    private boolean panelSinceScreenOn;
    /** One of the launcher's own screens (Home, the clock) is in front; false until one is seen to resume. */
    private boolean launcherInFront;

    private final Application.ActivityLifecycleCallbacks screens = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityResumed(Activity a) { launcherInFront = true; }
        @Override public void onActivityPaused(Activity a) { launcherInFront = false; }
        @Override public void onActivityCreated(Activity a, Bundle b) { }
        @Override public void onActivityStarted(Activity a) { }
        @Override public void onActivityStopped(Activity a) { }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
        @Override public void onActivityDestroyed(Activity a) { }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            handler.removeCallbacks(idleCheck);
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                remoteSinceScreenOn = false;
                panelSinceScreenOn = false;
                handler.postDelayed(idleCheck, IDLE_MS);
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
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_ON);
        screen.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screenReceiver, screen);
        getApplication().registerActivityLifecycleCallbacks(screens);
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
        handler.removeCallbacks(idleCheck);
        getApplication().unregisterActivityLifecycleCallbacks(screens);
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

    private void sleepIfNobodyIsThere() {
        boolean sleep = panelSinceScreenOn && !remoteSinceScreenOn && launcherInFront;
        Log.i(TAG, "idle check: panel=" + panelSinceScreenOn + " remote=" + remoteSinceScreenOn
                + " launcher=" + launcherInFront + " sleep=" + sleep);
        if (sleep) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        InputDevice device = InputDevice.getDevice(event.getDeviceId());
        String name = device != null ? device.getName() : null;
        if (!isPanel(name)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) remoteSinceScreenOn = true;
            return false;
        }
        if (!panelSinceScreenOn) Log.i(TAG, "panel key " + KeyEvent.keyCodeToString(event.getKeyCode()) + " swallowed");
        panelSinceScreenOn = true;
        return true;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }
}
