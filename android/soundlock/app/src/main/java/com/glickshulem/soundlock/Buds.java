package com.glickshulem.soundlock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

/** The button of the earbuds when the player was not running any more: starts it again and hands the button on. */
public class Buds extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        KeyEvent k = i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (!Intent.ACTION_MEDIA_BUTTON.equals(i.getAction()) || k == null || k.getAction() != KeyEvent.ACTION_DOWN) return;
        try { c.startForegroundService(new Intent(c, PlayService.class).putExtra(Intent.EXTRA_KEY_EVENT, k)); } catch (IllegalStateException e) { /* Android did not allow it now */ }
    }
}
