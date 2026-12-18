package com.qiyuanq05.cube;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        String action = intent.getAction();
        ToolboxPrefs prefs = new ToolboxPrefs(context);
        prefs.addLog("收到系统广播: " + shortAction(action));
        CarLogForegroundService.ensureStarted(context);

        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
        if (svc != null) {
            svc.onSystemBootOrWakeBroadcast(action);
        } else {
            prefs.markPendingBootTrigger(shortAction(action));
        }
    }

    private static String shortAction(String action) {
        int idx = action.lastIndexOf('.');
        return idx >= 0 ? action.substring(idx + 1) : action;
    }
}
