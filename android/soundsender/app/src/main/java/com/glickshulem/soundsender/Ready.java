package com.glickshulem.soundsender;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.os.ParcelUuid;
import android.util.Log;

/** Tells the watch over Bluetooth that the sounds are finished, so it keeps its Wi-Fi off until then. Only a hint: without it the watch still finds us. */
@SuppressLint("MissingPermission") // asked for when pairing; if it was taken away again, there is just no hint
final class Ready extends AdvertiseCallback {
    private static final ParcelUuid SERVICE = ParcelUuid.fromString("5e0c1a10-7a1b-4c53-9d2e-534c50414952");
    private static final int COMPANY = 0xFFFF; // the number for things that belong to no company
    private BluetoothLeAdvertiser air;

    void open(Context c, Address where) {
        try {
            if (!Pairing.bluetoothOn(c)) return;
            air = c.getSystemService(BluetoothManager.class).getAdapter().getBluetoothLeAdvertiser();
            if (air == null) return;
            AdvertiseData.Builder data = new AdvertiseData.Builder().addServiceUuid(SERVICE).setIncludeDeviceName(false);
            if (where != null) data.addManufacturerData(COMPANY, where.hint());
            air.startAdvertising(new AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).setConnectable(false).setTimeout(0).build(),
                    data.build(), this);
        } catch (RuntimeException e) {
            Log.w("SoundSender", "no hint", e);
        }
    }

    void close() {
        try {
            if (air != null) air.stopAdvertising(this);
        } catch (RuntimeException e) {
            Log.w("SoundSender", "bluetooth went off", e);
        }
        air = null;
    }

    @Override
    public void onStartFailure(int error) {
        Log.w("SoundSender", "no hint, error " + error);
    }
}
