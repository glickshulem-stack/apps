package com.glickshulem.soundlock;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;
import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The first hello, once, over Bluetooth: gets the tablet's hotspot name and password. The watch can't join the hotspot before it knows them. */
@SuppressLint("MissingPermission")                       // asked for by MainActivity before this starts
final class Hello extends BluetoothGattCallback {
    static final class Wrong extends Exception { }
    static final class Off extends Exception { }
    static final class Nobody extends Exception { }

    private static final String ID = "-7a1b-4c53-9d2e-534c50414952";
    private static final UUID SERVICE = UUID.fromString("5e0c1a00" + ID), HELLO = UUID.fromString("5e0c1a01" + ID),
        PROOF = UUID.fromString("5e0c1a02" + ID), GIFT = UUID.fromString("5e0c1a03" + ID);
    private static final int DROPPED = -1, CONNECTED = 1, MTU = 2, FOUND = 3, READ = 4, WRITTEN = 5;

    private static final class Event { final int what, status; final byte[] data; Event(int w, int s, byte[] d) { what = w; status = s; data = d; } }
    private final BlockingQueue<Event> events = new LinkedBlockingQueue<>();

    /** Blocks; the answer is the tablet's note. */
    static byte[] ask(Context c, String code) throws Exception {
        BluetoothManager m = c.getSystemService(BluetoothManager.class);
        BluetoothAdapter a = m == null ? null : m.getAdapter();
        BluetoothLeScanner s = a == null || !a.isEnabled() ? null : a.getBluetoothLeScanner();
        if (s == null) throw new Off();
        BluetoothDevice d = find(s);
        for (int i = 0; ; i++) {                         // the first try of a Bluetooth connection fails now and then
            try { return new Hello().talk(c, d, code); } catch (IOException e) { if (i >= 2) throw e; Thread.sleep(700); }
        }
    }

    private static BluetoothDevice find(BluetoothLeScanner s) throws Exception {
        BlockingQueue<BluetoothDevice> seen = new LinkedBlockingQueue<>();
        ScanCallback cb = new ScanCallback() { @Override public void onScanResult(int t, ScanResult r) { seen.offer(r.getDevice()); } };
        s.startScan(Collections.singletonList(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build()),
            new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
        try {
            BluetoothDevice d = seen.poll(20, TimeUnit.SECONDS);
            if (d == null) throw new Nobody();
            return d;
        } finally { try { s.stopScan(cb); } catch (IllegalStateException e) { /* Bluetooth was just turned off */ } }
    }

    private byte[] talk(Context c, BluetoothDevice d, String code) throws Exception {
        BluetoothGatt g = d.connectGatt(c, false, this, BluetoothDevice.TRANSPORT_LE);
        if (g == null) throw new IOException("connect");
        try {
            wait(CONNECTED, true);
            go(g.requestMtu(247));
            wait(MTU, true);
            go(g.discoverServices());
            wait(FOUND, true);
            BluetoothGattService s = g.getService(SERVICE);
            if (s == null) {                             // an old list of the tablet's services is remembered: forget it, then try again
                try { BluetoothGatt.class.getMethod("refresh").invoke(g); } catch (ReflectiveOperationException e) { /* not on this watch */ }
                throw new IOException("service");
            }
            go(g.readCharacteristic(s.getCharacteristic(HELLO)));
            Secret k = new Secret(code, wait(READ, true).data);
            BluetoothGattCharacteristic p = s.getCharacteristic(PROOF);
            p.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            p.setValue(k.proof());
            go(g.writeCharacteristic(p));
            Event w = wait(WRITTEN, false);
            if (w.status == 0x80) throw new Wrong();
            if (w.status != 0) throw new IOException("proof " + w.status);
            go(g.readCharacteristic(s.getCharacteristic(GIFT)));
            return k.open(wait(READ, true).data);
        } finally { g.disconnect(); g.close(); }
    }

    private static void go(boolean started) throws IOException { if (!started) throw new IOException("bluetooth busy"); }

    private Event wait(int what, boolean fine) throws Exception {
        while (true) {
            Event e = events.poll(12, TimeUnit.SECONDS);
            if (e == null || e.what == DROPPED) throw new IOException("dropped");
            if (e.what != what) continue;
            if (fine && e.status != 0) throw new IOException("bluetooth " + e.status);
            return e;
        }
    }

    @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
        events.add(new Event(state == BluetoothProfile.STATE_CONNECTED && status == 0 ? CONNECTED : DROPPED, status, null));
    }
    @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) { events.add(new Event(MTU, status, null)); }
    @Override public void onServicesDiscovered(BluetoothGatt g, int status) { events.add(new Event(FOUND, status, null)); }
    @SuppressWarnings("deprecation")
    @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) { events.add(new Event(READ, status, c.getValue())); }
    @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) { events.add(new Event(WRITTEN, status, null)); }
}
