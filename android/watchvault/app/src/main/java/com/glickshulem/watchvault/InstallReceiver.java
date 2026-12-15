package com.glickshulem.watchvault;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Puts a downloaded APK into an install session, and hears how it went. */
public class InstallReceiver extends BroadcastReceiver {

    /** Where results go: the main screen, while it is open. */
    interface Listener { void onInstall(String id, String what, String message); }
    static Listener listener;

    static void install(Context c, String id, String pkg, File apk) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(pkg);
        p.setSize(apk.length());
        // updates of apps Watch Vault installed itself need no tap (Android 12+)
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        if (Build.VERSION.SDK_INT >= 33) p.setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE);
        int sid = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(sid)) {
            try (InputStream in = new FileInputStream(apk); OutputStream o = s.openWrite("app.apk", 0, apk.length())) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                s.fsync(o);
            }
            Intent i = new Intent(c, InstallReceiver.class).putExtra("id", id);
            PendingIntent pend = PendingIntent.getBroadcast(c, sid, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            s.commit(pend.getIntentSender());
        }
    }

    @Override public void onReceive(Context c, Intent intent) {
        String id = intent.getStringExtra("id");
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { c.startActivity(confirm); } catch (Exception e) { tell(id, "failed", "The watch did not show the install question."); return; }
            }
            tell(id, "confirm", null);
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            tell(id, "done", null);
        } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            tell(id, "cancelled", null);
        } else {
            String m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (status == PackageInstaller.STATUS_FAILURE_CONFLICT || (m != null && m.contains("INCOMPATIBLE")))
                m = "This copy was made with a different key. Uninstall it first, then install again.";
            else if (status == PackageInstaller.STATUS_FAILURE_STORAGE) m = "The watch is full. Free some space.";
            else if (status == PackageInstaller.STATUS_FAILURE_BLOCKED) m = "The watch blocked it. Allow Watch Vault to install apps.";
            tell(id, "failed", m == null ? "Install failed." : m);
        }
    }

    private static void tell(String id, String what, String message) {
        Listener l = listener;
        if (l != null) l.onInstall(id, what, message);
    }
}
