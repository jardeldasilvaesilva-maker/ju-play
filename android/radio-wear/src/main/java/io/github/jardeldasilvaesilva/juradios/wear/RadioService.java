package io.github.jardeldasilvaesilva.juradios.wear;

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
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * Radio ao vivo em segundo plano no relogio.
 * O MediaPlayer mora AQUI (servico em primeiro plano): apagar a tela,
 * minimizar ou fechar a tela do app nao para a radio.
 * Notificacao fixa pausar-tocar / fechar, MediaSession e wake lock.
 * Pausar radio ao vivo = parar o stream; tocar de novo reconecta ao vivo.
 */
public class RadioService extends Service {
    static final String ACT_PLAY = "juradios.wear.PLAY";
    static final String ACT_TOGGLE = "juradios.wear.TOGGLE";
    static final String ACT_STOP = "juradios.wear.STOP";

    interface Listener { void onState(String status); }

    static RadioService instance;
    static String stationName = "";
    static String stationMeta = "";
    static String stationUrl = "";
    static String status = "";
    static Listener listener;

    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focusReq;
    private boolean noisyRegistered = false;
    private int retries = 0;

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) pauseLive();
        }
    };

    static boolean isPlaying() {
        return instance != null && instance.player != null && instance.player.isPlaying();
    }
    private static void notifyUi() {
        Listener l = listener;
        if (l != null) l.onState(status);
    }
    private void setStatus(String s) { status = s; notifyUi(); }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        audio = getSystemService(AudioManager.class);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
            "juradios_wear", "Ju Rádios", NotificationManager.IMPORTANCE_LOW));
        session = new MediaSession(this, "JuRadiosWear");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { playLive(); }
            @Override public void onPause() { pauseLive(); }
            @Override public void onStop() { stopAll(); }
        });
        session.setActive(true);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : null;
        if (ACT_PLAY.equals(act)) {
            stationName = intent.getStringExtra("name");
            stationMeta = intent.getStringExtra("meta");
            stationUrl = intent.getStringExtra("url");
            if (stationName == null) stationName = "Rádio";
            if (stationMeta == null) stationMeta = "";
            retries = 0;
            startForegroundNow();
            playLive();
        } else if (ACT_TOGGLE.equals(act)) {
            startForegroundNow();
            if (isPlaying()) pauseLive(); else playLive();
        } else if (ACT_STOP.equals(act)) {
            stopAll();
            return START_NOT_STICKY;
        } else {
            if (stationUrl == null || stationUrl.isEmpty()) { stopSelf(); return START_NOT_STICKY; }
            startForegroundNow();
        }
        return START_STICKY;
    }

    private void startForegroundNow() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(7, n);
        }
    }

    private PendingIntent actionIntent(String act, int req) {
        Intent i = new Intent(this, RadioService.class).setAction(act);
        return PendingIntent.getService(this, req, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        boolean playing = isPlaying();
        Intent open = new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, "juradios_wear")
            .setContentTitle(stationName.isEmpty() ? "Ju Rádios" : stationName)
            .setContentText(stationMeta.isEmpty() ? "Ao vivo • Ju Rádios by Jardel" : stationMeta)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openPi)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(new Notification.Action.Builder(
                playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? "Pausar" : "Tocar", actionIntent(ACT_TOGGLE, 2)).build())
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Fechar", actionIntent(ACT_STOP, 4)).build());
        if (session != null) {
            b.setStyle(new Notification.MediaStyle()
                .setMediaSession(session.getSessionToken())
                .setShowActionsInCompactView(0, 1));
        }
        return b.build();
    }

    private void refresh() {
        if (session != null) {
            session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, stationName)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, stationMeta)
                .build());
            session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP)
                .setState(isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                    0, isPlaying() ? 1f : 0f)
                .build());
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(7, buildNotification());
        notifyUi();
    }

    private boolean requestFocus() {
        if (audio == null) return true;
        AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(change -> {
                if (change == AudioManager.AUDIOFOCUS_LOSS
                        || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pauseLive();
            })
            .build();
        return audio.requestAudioFocus(focusReq) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    void playLive() {
        if (stationUrl == null || stationUrl.isEmpty()) return;
        try {
            if (player != null) { player.release(); player = null; }
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            player.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            player.setDataSource(stationUrl);
            player.setOnPreparedListener(mp -> {
                requestFocus();
                mp.start();
                registerNoisy();
                retries = 0;
                setStatus("Ao vivo");
                refresh();
            });
            player.setOnErrorListener((mp, what, extra) -> { retryOrFail(); return true; });
            player.setOnInfoListener((mp, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) setStatus("Carregando…");
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END && isPlaying()) setStatus("Ao vivo");
                return false;
            });
            setStatus("Conectando…");
            refresh();
            player.prepareAsync();
        } catch (Exception e) {
            retryOrFail();
        }
    }

    private void retryOrFail() {
        if (retries < 2) {
            retries++;
            setStatus("Reconectando…");
            refresh();
            playLive();
        } else {
            setStatus("Essa rádio não respondeu. Tente outra.");
            refresh();
        }
    }

    private void registerNoisy() {
        if (noisyRegistered) return;
        try {
            registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyRegistered = true;
        } catch (Exception ignored) {}
    }

    void pauseLive() {
        // Ao vivo: parar o stream; tocar de novo reconecta no ponto atual.
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            player.release(); player = null;
        }
        setStatus("Pausado");
        refresh();
    }

    void stopAll() {
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            player.release(); player = null;
        }
        if (audio != null && focusReq != null) audio.abandonAudioFocusRequest(focusReq);
        setStatus("");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        if (noisyRegistered) { try { unregisterReceiver(noisy); } catch (Exception ignored) {} }
        if (player != null) { player.release(); player = null; }
        if (session != null) { session.setActive(false); session.release(); }
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
