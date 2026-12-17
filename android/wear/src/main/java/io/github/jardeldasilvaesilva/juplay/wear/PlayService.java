package io.github.jardeldasilvaesilva.juplay.wear;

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
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Reproducao de verdade em segundo plano no relogio.
 * O ExoPlayer mora AQUI (servico em primeiro plano), nao na tela:
 * apagar a tela, minimizar ou fechar a tela do app nao para a musica.
 * Notificacao fixa com anterior / pausar-tocar / proxima / fechar,
 * MediaSession para controles do sistema/fone e wake lock parcial
 * enquanto toca (streaming nao dorme com a tela).
 */
public class PlayService extends Service {
    static final String ACT_PLAY_QUEUE = "juplay.wear.PLAY_QUEUE";
    static final String ACT_TOGGLE = "juplay.wear.TOGGLE";
    static final String ACT_NEXT = "juplay.wear.NEXT";
    static final String ACT_PREV = "juplay.wear.PREV";
    static final String ACT_STOP = "juplay.wear.STOP";
    static final String ACT_BACK15 = "juplay.wear.BACK15";
    static final String ACT_FWD30 = "juplay.wear.FWD30";

    interface Listener { void onState(String status); }

    // Estado compartilhado com a tela (mesmo processo).
    static PlayService instance;
    static List<MainActivity.Song> queue = new ArrayList<>();
    static int idx = -1;
    static String status = "";
    static Listener listener;

    private ExoPlayer player;
    private boolean usingLocal = false;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focusReq;
    private int hostIdx = 0;
    private boolean noisyRegistered = false;

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) pause();
        }
    };

    static boolean isPlaying() {
        return instance != null && instance.player != null && instance.player.isPlaying();
    }
    static MainActivity.Song current() {
        return (idx >= 0 && idx < queue.size()) ? queue.get(idx) : null;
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
            "juplay_wear", "Ju Play", NotificationManager.IMPORTANCE_LOW));
        session = new MediaSession(this, "JuPlayWear");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { next(); }
            @Override public void onSkipToPrevious() { prev(); }
            @Override public void onStop() { stopAll(); }
        });
        session.setActive(true);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : null;
        if (ACT_PLAY_QUEUE.equals(act)) {
            String[] ids = intent.getStringArrayExtra("ids");
            String[] titles = intent.getStringArrayExtra("titles");
            String[] artists = intent.getStringArrayExtra("artists");
            String[] urls = intent.getStringArrayExtra("urls");
            if (ids != null && titles != null) {
                queue = new ArrayList<>();
                for (int i = 0; i < ids.length; i++) {
                    queue.add(new MainActivity.Song(ids[i], titles[i],
                        artists != null && i < artists.length ? artists[i] : "",
                        urls != null && i < urls.length ? urls[i] : ""));
                }
                idx = Math.max(0, Math.min(intent.getIntExtra("idx", 0), queue.size() - 1));
            }
            // Primeiro plano JA (regra dos 5s), depois carrega a musica.
            startForegroundNow();
            hostIdx = 0;
            startPlayback();
        } else if (ACT_TOGGLE.equals(act)) {
            startForegroundNow();
            if (player == null) { if (current() != null) { hostIdx = 0; startPlayback(); } }
            else if (player.isPlaying()) pause(); else resume();
        } else if (ACT_NEXT.equals(act)) {
            startForegroundNow(); next();
        } else if (ACT_PREV.equals(act)) {
            startForegroundNow(); prev();
        } else if (ACT_BACK15.equals(act)) {
            startForegroundNow(); seekBy(-15000);
        } else if (ACT_FWD30.equals(act)) {
            startForegroundNow(); seekBy(30000);
        } else if (ACT_STOP.equals(act)) {
            stopAll();
            return START_NOT_STICKY;
        } else {
            // Reinicio pelo sistema sem fila: nao segura servico vazio.
            if (current() == null) { stopSelf(); return START_NOT_STICKY; }
            startForegroundNow();
        }
        return START_STICKY;
    }

    private void startForegroundNow() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(3, n);
        }
    }

    private PendingIntent actionIntent(String act, int req) {
        Intent i = new Intent(this, PlayService.class).setAction(act);
        return PendingIntent.getService(this, req, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        MainActivity.Song s = current();
        boolean playing = isPlaying();
        Intent open = new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, "juplay_wear")
            .setContentTitle(s != null ? s.title : "Ju Play")
            .setContentText(s != null && !s.artist.isEmpty() ? s.artist : "Ju Play by Jardel")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openPi)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_previous, "Anterior", actionIntent(ACT_PREV, 1)).build())
            .addAction(new Notification.Action.Builder(
                playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? "Pausar" : "Tocar", actionIntent(ACT_TOGGLE, 2)).build())
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_next, "Próxima", actionIntent(ACT_NEXT, 3)).build())
            .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Fechar", actionIntent(ACT_STOP, 4)).build());
        if (session != null) {
            b.setStyle(new Notification.MediaStyle()
                .setMediaSession(session.getSessionToken())
                .setShowActionsInCompactView(0, 1, 2));
        }
        return b.build();
    }

    private void refresh() {
        MainActivity.Song s = current();
        if (session != null) {
            session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, s != null ? s.title : "Ju Play")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, s != null ? s.artist : "")
                .build());
            long pos = 0;
            try { if (player != null) pos = player.getCurrentPosition(); } catch (Exception ignored) {}
            session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP)
                .setState(isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                    pos, isPlaying() ? 1f : 0f)
                .build());
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(3, buildNotification());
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
                        || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause();
            })
            .build();
        return audio.requestAudioFocus(focusReq) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private File songFile(MainActivity.Song s) {
        return new File(getFilesDir(), s.id.replaceAll("[^A-Za-z0-9_-]", "_") + ".m4a");
    }
    private String streamUrl(MainActivity.Song s, int host) {
        return MainActivity.HOSTS[host] + "/latest_version?id=" + s.id + "&itag=140&local=true";
    }

    private void startPlayback() {
        MainActivity.Song s = current();
        if (s == null) return;
        try {
            if (player != null) { player.release(); player = null; }
            // Media3/ExoPlayer (mesmo motor do Ju Radios Wear): abre o
            // MP4 fragmentado (DASH, ftypdash) que o download salva.
            // O MediaPlayer antigo nao abria esse arquivo local, por
            // isso musica baixada nao tocava no relogio.
            player = new ExoPlayer.Builder(this).build();
            player.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false);
            // Tela apagada/minimizado nao corta: servico em primeiro
            // plano + wake lock de rede/local enquanto toca.
            player.setWakeMode(C.WAKE_MODE_NETWORK);
            File f = songFile(s);
            usingLocal = !s.isPodcast() && f.exists() && f.length() > 10000;
            String uri = s.isPodcast() ? s.url
                : usingLocal ? Uri.fromFile(f).toString()
                : streamUrl(s, hostIdx);
            player.setMediaItem(MediaItem.fromUri(uri));
            player.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_READY) {
                        requestFocus(); registerNoisy();
                        if (player != null && player.isPlaying()) setStatus("Tocando");
                        refresh();
                    } else if (state == Player.STATE_ENDED) {
                        next();
                    }
                }
                @Override public void onIsPlayingChanged(boolean playing) {
                    if (playing) setStatus("Tocando");
                    refresh();
                }
                @Override public void onPlayerError(PlaybackException e) {
                    if (usingLocal) {
                        // Arquivo baixado corrompido/incompleto: apaga
                        // (senao fica "baixada" pra sempre sem tocar) e
                        // toca online na hora, sem travar.
                        usingLocal = false;
                        try { songFile(current()).delete(); } catch (Exception ignored) {}
                        hostIdx = 0;
                        setStatus("Baixada com erro. Tocando online…");
                        startPlayback();
                    } else {
                        tryNextHost();
                    }
                }
            });
            setStatus("Carregando…");
            refresh();
            player.prepare();
            player.play();
        } catch (Exception e) {
            tryNextHost();
        }
    }

    private void tryNextHost() {
        MainActivity.Song s = current();
        if (s == null || s.isPodcast()) {
            setStatus("Não deu pra tocar. Tente de novo."); refresh(); return;
        }
        if (hostIdx >= MainActivity.HOSTS.length - 1) {
            setStatus("Demorou. Baixe pra ouvir offline."); refresh(); return;
        }
        hostIdx++;
        setStatus("Carregando… caminho mais rápido");
        startPlayback();
    }

    private void registerNoisy() {
        if (noisyRegistered) return;
        try {
            registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyRegistered = true;
        } catch (Exception ignored) {}
    }

    void resume() {
        if (player == null) { if (current() != null) { hostIdx = 0; startPlayback(); } return; }
        requestFocus();
        player.play();
        registerNoisy();
        setStatus("Tocando");
        refresh();
    }
    void pause() {
        if (player != null && player.isPlaying()) player.pause();
        setStatus("Pausado");
        refresh();
    }
    void next() {
        if (idx + 1 < queue.size()) { idx++; hostIdx = 0; startPlayback(); }
        else { setStatus("Fim da fila"); refresh(); }
    }
    void prev() {
        if (idx > 0) { idx--; hostIdx = 0; startPlayback(); }
        else if (player != null) { player.seekTo(0); }
    }
    void seekBy(int ms) {
        if (player == null) return;
        try {
            long pos = Math.max(0, player.getCurrentPosition() + ms);
            long dur = player.getDuration();
            if (dur > 0) pos = Math.min(pos, dur - 1000);
            player.seekTo(pos); refresh();
        } catch (Exception ignored) {}
    }
    void stopAll() {
        if (player != null) { try { player.stop(); } catch (Exception ignored) {} player.release(); player = null; }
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
