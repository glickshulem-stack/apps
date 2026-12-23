package com.glickshulem.soundsender;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Handler;
import android.os.Looper;
import java.net.InetAddress;

/** The tablet's own small Wi-Fi (a Wi-Fi Direct group with our name and password). Main thread only. */
@SuppressLint("MissingPermission") // MainActivity asks before anything here runs
final class Link {
    interface Listener {
        void onOpen(InetAddress address);

        void onFail(String why);
    }

    private final Context app;
    private final WifiP2pManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WifiP2pManager.Channel channel;
    private Listener listener;
    private int turn;
    private boolean open;

    Link(Context app) {
        this.app = app;
        manager = app.getSystemService(WifiP2pManager.class);
        app.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                int s = i.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, WifiP2pManager.WIFI_P2P_STATE_ENABLED);
                if (s == WifiP2pManager.WIFI_P2P_STATE_DISABLED && listener != null) fail(turn, "The tablet's Wi-Fi went off");
            }
        }, new IntentFilter(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION));
    }

    void open(String name, String password, Listener l) {
        close();
        listener = l;
        int me = turn;
        if (manager == null) {
            fail(me, "This tablet can't make its own Wi-Fi");
            return;
        }
        if (channel == null) channel = manager.initialize(app, Looper.getMainLooper(), () -> channel = null);
        // A group left over from before would block ours.
        manager.removeGroup(channel, after(() -> create(me, name, password, 0), why -> create(me, name, password, 0)));
    }

    private void create(int me, String name, String password, int tries) {
        if (me != turn || channel == null) return;
        WifiP2pConfig config = new WifiP2pConfig.Builder().setNetworkName(name).setPassphrase(password).enablePersistentMode(false).build();
        open = true;
        manager.createGroup(channel, config, after(() -> look(me, 0), why -> {
            if (me != turn) return;
            if (why == WifiP2pManager.P2P_UNSUPPORTED) fail(me, "This tablet can't make its own Wi-Fi");
            else if (tries < 3) main.postDelayed(() -> create(me, name, password, tries + 1), 1000);
            else fail(me, "The Wi-Fi for the watch didn't open (" + why + ")");
        }));
    }

    private void look(int me, int tries) {
        if (me != turn || channel == null) return;
        manager.requestConnectionInfo(channel, info -> {
            if (me != turn) return;
            if (info != null && info.groupFormed && info.isGroupOwner && info.groupOwnerAddress != null) listener.onOpen(info.groupOwnerAddress);
            else if (tries < 40) main.postDelayed(() -> look(me, tries + 1), 300);
            else fail(me, "The Wi-Fi for the watch didn't open");
        });
    }

    private void fail(int me, String why) {
        if (me != turn) return;
        Listener l = listener;
        close();
        if (l != null) l.onFail(why);
    }

    void close() {
        turn++;
        listener = null;
        if (open && channel != null) manager.removeGroup(channel, null);
        open = false;
    }

    private interface Why {
        void run(int reason);
    }

    private static WifiP2pManager.ActionListener after(Runnable ok, Why no) {
        return new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                ok.run();
            }

            @Override
            public void onFailure(int reason) {
                no.run(reason);
            }
        };
    }
}
