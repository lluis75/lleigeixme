package cat.samyama.llegeixme;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;

/**
 * Servei en primer pla: manté viva la lectura amb la pantalla bloquejada
 * i mostra els controls a la notificació i a la pantalla de bloqueig.
 */
public class TtsService extends Service {

    static TtsService inst;
    private static final String CH = "lectura";
    private MediaSession ms;
    private boolean fg = false;

    static void start(Context c) {
        Intent i = new Intent(c, TtsService.class);
        try {
            c.startForegroundService(i);
        } catch (Exception e) {
            try { c.startService(i); } catch (Exception ignored) { }
        }
    }

    static void refresh(Context c) {
        if (inst != null) inst.update();
    }

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) {
                Lector L = Lector.get(c);
                if (L.playing) L.pause();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, "Lectura", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setDescription("Controls de la lectura en veu alta");
        nm.createNotificationChannel(ch);

        ms = new MediaSession(this, "Llegeixme");
        ms.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { Lector.get(TtsService.this).resume(); }
            @Override public void onPause() { Lector.get(TtsService.this).pause(); }
            @Override public void onStop() { Lector.get(TtsService.this).pause(); }
            @Override public void onSkipToNext() { Lector.get(TtsService.this).skip(3); }
            @Override public void onSkipToPrevious() { Lector.get(TtsService.this).skip(-3); }
            @Override public void onFastForward() { Lector.get(TtsService.this).skip(3); }
            @Override public void onRewind() { Lector.get(TtsService.this).skip(-3); }
        });
        ms.setActive(true);

        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(noisy, f);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null ? intent.getAction() : null;
        Lector L = Lector.get(this);
        if ("toggle".equals(a)) L.toggle();
        else if ("next".equals(a)) L.skip(3);
        else if ("prev".equals(a)) L.skip(-3);
        else if ("close".equals(a)) {
            L.pause();
            update();
            stopForeground(STOP_FOREGROUND_REMOVE);
            fg = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        update();
        return START_NOT_STICKY;
    }

    private PendingIntent action(String a, int code) {
        Intent i = new Intent(this, TtsService.class).setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    void update() {
        Lector L = Lector.get(this);
        String text = L.current();
        if (text.length() > 140) text = text.substring(0, 138) + "…";

        ms.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, L.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, L.author.isEmpty() ? "Llegeix-me" : L.author)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Llegeix-me")
                .build());
        ms.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_STOP)
                .setState(L.playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, L.playing ? L.rate : 0f)
                .build());

        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(L.title)
                .setContentText(text)
                .setSubText(L.percent() + "%")
                .setContentIntent(content)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setColor(0xFFFF6A3D)
                .setDeleteIntent(action("close", 4))
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_prev), "Enrere", action("prev", 1)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, L.playing ? R.drawable.ic_pause : R.drawable.ic_play), L.playing ? "Pausa" : "Reprodueix", action("toggle", 2)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_next), "Endavant", action("next", 3)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_close), "Tanca", action("close", 4)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(ms.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
                .build();

        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(1, n);
            fg = true;
        } catch (Exception e) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(1, n);
        }
    }

    @Override
    public void onDestroy() {
        inst = null;
        try { unregisterReceiver(noisy); } catch (Exception ignored) { }
        if (ms != null) ms.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
