package com.glickshulem.soundlock;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import java.util.ArrayList;
import java.util.List;

/** One place to play a sound: the watch itself, or a Bluetooth device the watch knows. */
final class Where {
    final String name, address;      // address "" = the watch's own speaker
    final AudioDeviceInfo out;       // null = known but not connected now

    private Where(String name, String address, AudioDeviceInfo out) { this.name = name; this.address = address; this.out = out; }

    boolean speaker() { return address.isEmpty(); }

    static boolean bluetooth(AudioDeviceInfo d) {
        int t = d.getType();
        return t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_BLE_HEADSET || t == AudioDeviceInfo.TYPE_BLE_SPEAKER;
    }

    /** The speaker first, then what is connected, then the rest of the watch's Bluetooth sound devices. */
    @SuppressLint("MissingPermission")               // not allowed = only what is connected shows
    static List<Where> all(Context c) {
        List<Where> l = new ArrayList<>(), off = new ArrayList<>();
        AudioDeviceInfo own = null;
        List<AudioDeviceInfo> on = new ArrayList<>();
        for (AudioDeviceInfo d : c.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) own = d;
            else if (bluetooth(d)) {
                boolean twice = false;                // earbuds can show up once for each kind of Bluetooth sound
                for (AudioDeviceInfo o : on) twice |= o.getAddress().equals(d.getAddress()) || String.valueOf(o.getProductName()).contentEquals(d.getProductName());
                if (!twice) on.add(d);
            }
        }
        l.add(new Where("Watch speaker", "", own));
        for (AudioDeviceInfo d : on) l.add(new Where(String.valueOf(d.getProductName()), d.getAddress().isEmpty() ? "?" : d.getAddress(), d));
        try {
            BluetoothManager m = c.getSystemService(BluetoothManager.class);
            BluetoothAdapter a = m == null ? null : m.getAdapter();
            if (a != null) for (BluetoothDevice d : a.getBondedDevices()) {
                BluetoothClass k = d.getBluetoothClass();
                if (k == null || k.getMajorDeviceClass() != BluetoothClass.Device.Major.AUDIO_VIDEO) continue;
                String n = d.getAlias() != null ? d.getAlias() : d.getName();
                if (n == null) n = "Bluetooth device";
                boolean here = false;
                for (Where w : l) here |= w.address.equalsIgnoreCase(d.getAddress()) || w.name.equals(n) || w.name.equals(d.getName());
                if (!here) off.add(new Where(n, d.getAddress(), null));
            }
        } catch (SecurityException e) { /* not allowed */ }
        l.addAll(off);
        return l;
    }
}
