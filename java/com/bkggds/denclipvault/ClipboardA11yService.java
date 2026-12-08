package com.bkggds.denclipvault;

import android.accessibilityservice.AccessibilityService;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.accessibility.AccessibilityEvent;

/**
 * Optional but recommended on Xiaomi: accessibility services are exempt from the
 * Android 10 background clipboard restriction, so copies made in other apps are saved
 * while DenClipVault is in the background. Only the clipboard is read.
 */
public class ClipboardA11yService extends AccessibilityService {

    private ClipStore store;
    private ClipboardManager clipboard;
    private long lastCaptureAt;

    private final ClipboardManager.OnPrimaryClipChangedListener listener =
            new ClipboardManager.OnPrimaryClipChangedListener() {
                @Override
                public void onPrimaryClipChanged() {
                    capture();
                }
            };

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        store = ClipStore.get(this);
        clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            try {
                clipboard.addPrimaryClipChangedListener(listener);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            capture();
        }
    }

    private void capture() {
        long now = System.currentTimeMillis();
        if (now - lastCaptureAt < 400L) return;
        lastCaptureAt = now;
        final Context ctx = this;
        store.io.execute(() -> {
            try {
                Thread.sleep(150L);
            } catch (InterruptedException ignored) {
            }
            String text = U.readClipboard(ctx);
            if (text != null) store.capture(text);
        });
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        if (clipboard != null && listener != null) {
            try {
                clipboard.removePrimaryClipChangedListener(listener);
            } catch (Throwable ignored) {
            }
        }
        super.onDestroy();
    }
}
