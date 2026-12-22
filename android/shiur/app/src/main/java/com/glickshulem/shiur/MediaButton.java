package com.glickshulem.shiur;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

/** The headphone button when the player is not running: starts it again at the saved spot. */
public class MediaButton extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent in) {
        if (!Intent.ACTION_MEDIA_BUTTON.equals(in.getAction())) return;
        KeyEvent k = in.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (k == null || k.getAction() != KeyEvent.ACTION_DOWN || k.getRepeatCount() > 0) return;
        int code = k.getKeyCode();
        boolean toggle = code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_HEADSETHOOK;
        if (!toggle && code != KeyEvent.KEYCODE_MEDIA_PLAY) return;
        if (PlayerService.live == null && Store.last(c, "Id") == null) return;
        try {
            c.startForegroundService(new Intent(c, PlayerService.class).setAction(toggle ? PlayerService.TOGGLE : PlayerService.RESUME));
        } catch (IllegalStateException ignored) {} // Android did not allow a start from the background
    }
}
