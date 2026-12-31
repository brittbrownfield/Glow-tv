package com.glowhome.tv;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Keeps Glow Home as the home screen on Google TV:
 *  - the remote's Home button opens Glow Home, and
 *  - if Google's own home screen pops up anyway (waking from the screensaver,
 *    backing out of an app), Glow Home is brought straight back in front of it.
 * It only sees the Home key and the name of the window that opened; it never
 * reads anything on screen. Turn it off in Settings > System > Accessibility.
 */
public class HomeKeyService extends AccessibilityService {

    private static final String TAG = "GlowHomeKey";
    private static final String GOOGLE_HOME_PKG = "com.google.android.apps.tv.launcherx";

    private long lastLaunch;

    @Override
    protected void onServiceConnected() {
        Log.i(TAG, "connected");
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_HOME) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            if (!openGlowHome("home key")) return false; // let the system handle Home if we couldn't
        }
        return true; // swallow so Google's home doesn't also open
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = event.getPackageName();
        CharSequence cls = event.getClassName();
        if (pkg == null || cls == null) return;
        // Only the main Google home screen, not its side panels or dialogs.
        if (GOOGLE_HOME_PKG.contentEquals(pkg) && cls.toString().endsWith(".home.HomeActivity")) {
            openGlowHome("google home appeared");
        }
    }

    private boolean openGlowHome(String why) {
        long now = System.currentTimeMillis();
        if (now - lastLaunch < 400) return true; // ignore duplicate triggers
        lastLaunch = now;
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(i);
            Log.i(TAG, "opened Glow Home (" + why + ")");
            return true;
        } catch (Exception e) {
            Log.e(TAG, "launch failed", e);
            return false;
        }
    }

    @Override public void onInterrupt() { }
}
