package com.glickshulem.soundsender;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.UUID;

/** Hands the hotspot's name and password to the watch over Bluetooth, while the 4 numbers show. Everything runs on the main thread. */
@SuppressLint("MissingPermission") // MainActivity asks before anything here runs
final class Pairing extends BluetoothGattServerCallback {
    interface Listener {
        void onReady();

        /** The watch is connected, or it has gone again. */
        void onHere(boolean here);

        void onWrong();

        void onTooManyWrong();

        void onPaired();

        void onFail(String why);
    }

    private static final String TAG = "SoundSender";
    private static final UUID SERVICE = uuid("5e0c1a00"), HELLO = uuid("5e0c1a01"), PROOF = uuid("5e0c1a02"), GIFT = uuid("5e0c1a03");
    private static final int WRONG = 0x80, TRIES = 5;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BluetoothManager manager;
    private final Context app;
    private final Listener listener;
    private final String giftText;
    private final AdvertiseCallback advertising = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings s) {
            main.post(() -> {
                if (!closed) listener.onReady();
            });
        }

        @Override
        public void onStartFailure(int error) {
            fail("Bluetooth didn't start (" + error + ")");
        }
    };
    private String code;
    private Handshake shake;
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser air;
    private BluetoothDevice friend, guest;
    private ByteArrayOutputStream parts;
    private BluetoothDevice partsFrom;
    private byte[] gift;
    private int wrong;
    private boolean closed, given;

    private static UUID uuid(String head) {
        return UUID.fromString(head + "-7a1b-4c53-9d2e-534c50414952");
    }

    Pairing(Context app, String code, String giftText, Listener listener) {
        this.app = app;
        this.code = code;
        this.giftText = giftText;
        this.listener = listener;
        manager = app.getSystemService(BluetoothManager.class);
    }

    static boolean bluetoothOn(Context c) {
        BluetoothManager m = c.getSystemService(BluetoothManager.class);
        return m != null && m.getAdapter() != null && m.getAdapter().isEnabled();
    }

    void open() {
        BluetoothAdapter adapter = manager.getAdapter();
        air = adapter.getBluetoothLeAdvertiser();
        if (air == null) {
            fail("This tablet can't call the watch");
            return;
        }
        try {
            shake = new Handshake();
        } catch (GeneralSecurityException e) {
            Log.w(TAG, "key", e);
            fail("Couldn't make a key");
            return;
        }
        server = manager.openGattServer(app, this);
        if (server == null) {
            fail("Bluetooth is busy, try again");
            return;
        }
        BluetoothGattService s = new BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        s.addCharacteristic(new BluetoothGattCharacteristic(HELLO, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ));
        s.addCharacteristic(new BluetoothGattCharacteristic(PROOF, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE));
        s.addCharacteristic(new BluetoothGattCharacteristic(GIFT, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ));
        if (!server.addService(s)) fail("Bluetooth is busy, try again");
    }

    /** New numbers after too many wrong ones. */
    void newCode(String c) {
        code = c;
        wrong = 0;
    }

    void close() {
        if (closed) return;
        closed = true;
        try {
            if (air != null) air.stopAdvertising(advertising);
            if (server != null) server.close();
        } catch (RuntimeException e) {
            Log.w(TAG, "bluetooth went off", e);
        }
    }

    private void fail(String why) {
        main.post(() -> {
            if (closed) return;
            close();
            listener.onFail(why);
        });
    }

    @Override
    public void onServiceAdded(int status, BluetoothGattService service) {
        main.post(() -> {
            if (closed) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("Bluetooth is busy, try again");
                return;
            }
            air.startAdvertising(new AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(true).setTimeout(0).build(),
                    new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(SERVICE)).setIncludeDeviceName(false).build(), advertising);
        });
    }

    @Override
    public void onConnectionStateChange(BluetoothDevice device, int status, int state) {
        main.post(() -> {
            if (state != BluetoothProfile.STATE_DISCONNECTED) return; // the tablet has other Bluetooth things too: only who reads our key is the watch
            if (!closed && !given && device.equals(guest)) listener.onHere(false);
            if (device.equals(partsFrom)) parts = null;
            if (device.equals(friend) && !given) {
                friend = null; // it left before it had everything: it may start again
                gift = null;
            }
        });
    }

    @Override
    public void onCharacteristicReadRequest(BluetoothDevice device, int id, int offset, BluetoothGattCharacteristic c) {
        main.post(() -> {
            if (closed) return;
            boolean isGift = c.getUuid().equals(GIFT);
            byte[] all = c.getUuid().equals(HELLO) ? shake.hello : isGift && device.equals(friend) ? gift : null;
            if (all == null || given) {
                server.sendResponse(device, id, WRONG, 0, null);
                return;
            }
            if (!isGift && offset == 0) {
                guest = device;
                listener.onHere(true);
            }
            if (offset > all.length) {
                server.sendResponse(device, id, BluetoothGatt.GATT_INVALID_OFFSET, 0, null);
                return;
            }
            // Android cuts this to what fits; the watch asks for the rest with a higher offset.
            byte[] rest = Arrays.copyOfRange(all, offset, all.length);
            server.sendResponse(device, id, BluetoothGatt.GATT_SUCCESS, offset, rest);
            if (isGift && rest.length < mtu(device)) {
                given = true;
                // A moment for the last piece to arrive before Bluetooth closes.
                main.postDelayed(() -> {
                    if (!closed) listener.onPaired();
                }, 1000);
            }
        });
    }

    private final java.util.Map<BluetoothDevice, Integer> sizes = new java.util.HashMap<>();

    @Override
    public void onMtuChanged(BluetoothDevice device, int mtu) {
        main.post(() -> sizes.put(device, mtu));
    }

    /** One answer carries at most MTU - 1 bytes, so a shorter rest is the last piece. */
    private int mtu(BluetoothDevice device) {
        Integer m = sizes.get(device);
        return m == null ? 23 : m;
    }

    @Override
    public void onCharacteristicWriteRequest(BluetoothDevice device, int id, BluetoothGattCharacteristic c, boolean prepared, boolean respond, int offset, byte[] value) {
        main.post(() -> {
            if (closed) return;
            if (!c.getUuid().equals(PROOF) || given) {
                if (respond) server.sendResponse(device, id, WRONG, 0, null);
                return;
            }
            if (prepared) { // a long write arrives in pieces
                if (offset == 0) {
                    parts = new ByteArrayOutputStream();
                    partsFrom = device;
                }
                boolean fits = parts != null && device.equals(partsFrom) && offset == parts.size() && offset + value.length <= 512;
                if (fits) parts.write(value, 0, value.length);
                if (respond) server.sendResponse(device, id, fits ? BluetoothGatt.GATT_SUCCESS : BluetoothGatt.GATT_INVALID_OFFSET, offset, value);
                return;
            }
            boolean right = check(device, value);
            if (respond) server.sendResponse(device, id, right ? BluetoothGatt.GATT_SUCCESS : WRONG, 0, null);
        });
    }

    @Override
    public void onExecuteWrite(BluetoothDevice device, int id, boolean execute) {
        main.post(() -> {
            if (closed) return;
            byte[] all = parts != null && device.equals(partsFrom) ? parts.toByteArray() : null;
            parts = null;
            boolean fine = !execute || all != null && !given && check(device, all);
            server.sendResponse(device, id, fine ? BluetoothGatt.GATT_SUCCESS : WRONG, 0, null);
        });
    }

    private boolean check(BluetoothDevice device, byte[] message) {
        byte[] sealed = shake.answer(message, code, giftText);
        if (sealed != null) {
            friend = device;
            gift = sealed;
            return true;
        }
        boolean tooMany = ++wrong >= TRIES;
        main.post(() -> {
            if (closed) return;
            listener.onWrong();
            if (tooMany) listener.onTooManyWrong();
        });
        return false;
    }
}
