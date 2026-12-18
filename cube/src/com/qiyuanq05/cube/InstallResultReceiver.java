package com.qiyuanq05.cube;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/**
 * Receives Android PackageInstaller.Session callbacks for APKs pushed from 启源助手.
 * - Launches the official system 安装 / 取消 confirmation dialog on STATUS_PENDING_USER_ACTION.
 * - Automatically purges any staged APK files and abandoned PackageInstaller sessions
 *   immediately upon install completion, user cancellation, or failure (zero residue).
 */
public class InstallResultReceiver extends BroadcastReceiver {

    public static final String ACTION_INSTALL_RESULT = "com.qiyuanq05.cube.ACTION_LAN_APK_INSTALL_RESULT";
    public static final String EXTRA_SESSION_ID = "cube_install_session_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        int sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,
                intent.getIntExtra(EXTRA_SESSION_ID, -1));
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);
        ToolboxPrefs prefs = new ToolboxPrefs(context);

        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        context.startActivity(confirm);
                        CubeLanServer.recordInstallStatus(sessionId, "pending", pkg, "已调起系统安装确认窗口");
                        prefs.addLog("已调起系统安装确认窗口 (sid=" + sessionId + ")");
                    } catch (Throwable t) {
                        String err = "调起系统安装界面失败: " + t.getMessage();
                        CubeLanServer.recordInstallStatus(sessionId, "failed", pkg, err);
                        CubeLanServer.cleanupInstallResidue(context, sessionId);
                        P2pPushSessionManager.getInstance().notifyInstallOutcome(false, false, pkg, err);
                        prefs.addLog(err);
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show();
                    }
                }
                break;
            }
            case PackageInstaller.STATUS_SUCCESS: {
                String okText = "应用安装成功" + (pkg != null && !pkg.isEmpty() ? " (" + pkg + ")" : "");
                CubeLanServer.recordInstallStatus(sessionId, "success", pkg, okText);
                CubeLanServer.cleanupInstallResidue(context, -1);
                P2pPushSessionManager.getInstance().notifyInstallOutcome(true, false, pkg, okText);
                prefs.addLog(okText + "，已自动清理安装包与残留");
                Toast.makeText(context, okText, Toast.LENGTH_SHORT).show();
                break;
            }
            case PackageInstaller.STATUS_FAILURE_ABORTED: {
                String cancelText = "已取消安装，安装包与缓存已自动清理";
                CubeLanServer.recordInstallStatus(sessionId, "aborted", pkg, cancelText);
                CubeLanServer.cleanupInstallResidue(context, sessionId);
                P2pPushSessionManager.getInstance().notifyInstallOutcome(false, true, pkg, cancelText);
                prefs.addLog("用户取消了推送 APK 安装，已自动清理残留");
                Toast.makeText(context, cancelText, Toast.LENGTH_SHORT).show();
                break;
            }
            default: {
                String errText = "安装未完成(code=" + status + ")" + (msg != null && !msg.isEmpty() ? ": " + msg : "");
                CubeLanServer.recordInstallStatus(sessionId, "failed", pkg, errText);
                CubeLanServer.cleanupInstallResidue(context, sessionId);
                P2pPushSessionManager.getInstance().notifyInstallOutcome(false, false, pkg, errText);
                prefs.addLog(errText + "，已自动清理残留");
                Toast.makeText(context, errText, Toast.LENGTH_LONG).show();
                break;
            }
        }
    }
}
