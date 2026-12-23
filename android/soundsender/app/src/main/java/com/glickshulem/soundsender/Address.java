package com.glickshulem.soundsender;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.util.Log;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Where the watch can reach this tablet: on its own hotspot, or on the Wi-Fi the tablet is on. */
final class Address {
    static final int HOTSPOT = 0, WIFI = 1;
    final int kind;
    final byte[] ip;

    private Address(int kind, InetAddress ip) {
        this.kind = kind;
        this.ip = ip.getAddress();
    }

    /** The hotspot if it is on, otherwise the Wi-Fi, otherwise null. Android has no question for "my hotspot's address", so it is what is left over. */
    @SuppressWarnings("deprecation") // the only way to see every network at once
    static Address now(Context c) {
        InetAddress wifi = null;
        Set<String> known = new HashSet<>();
        try {
            ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
            for (Network n : m.getAllNetworks()) {
                LinkProperties p = m.getLinkProperties(n);
                NetworkCapabilities can = m.getNetworkCapabilities(n);
                if (p == null || can == null) continue;
                if (p.getInterfaceName() != null) known.add(p.getInterfaceName());
                if (!can.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || can.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                for (LinkAddress a : p.getLinkAddresses()) if (a.getAddress() instanceof Inet4Address) wifi = a.getAddress();
            }
            for (NetworkInterface i : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (known.contains(i.getName()) || !i.getName().matches("(ap|swlan|wlan|softap)[_a-z]*\\d*") || !i.isUp()) continue;
                for (InetAddress a : Collections.list(i.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return new Address(HOTSPOT, a);
            }
        } catch (SocketException | RuntimeException e) {
            Log.w("SoundSender", "addresses", e);
        }
        return wifi == null ? null : new Address(WIFI, wifi);
    }

    /** For the hint: the kind, then the address. */
    byte[] hint() {
        return new byte[]{(byte) kind, ip[0], ip[1], ip[2], ip[3]};
    }
}
