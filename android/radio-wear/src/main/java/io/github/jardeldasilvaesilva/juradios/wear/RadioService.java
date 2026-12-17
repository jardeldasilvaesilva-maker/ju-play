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
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.LinkedHashSet;

/**
 * Radio ao vivo em segundo plano no relogio.
 * O MediaPlayer mora AQUI (servico em primeiro plano): apagar a tela,
 * minimizar ou fechar a tela do app nao para a radio.
 * Notificacao fixa pausar-tocar / fechar, MediaSession e wake lock.
 * Pausar radio ao vivo = parar o stream; tocar de novo reconecta ao vivo.
 *
 * Reconexao sem desistir (1.5.0): enquanto a pessoa quer ouvir
 * (wantPlay), erro do MediaPlayer, fim do stream (completion), stall
 * (buffering longo, posicao travada ou conexao que nao prepara) e
 * pausa do sistema (perda de foco de audio, fone desconectado)
 * reconectam sozinhos, com espera crescente curta, teto 10s e rodizio
 * pelos streams reserva (candidatos da mesma radio + variante
 * http/https). So para de verdade quando a pessoa pausa, fecha ou
 * troca de radio. A intencao fica salva: se o sistema matar o
 * processo, o servico reinicia (START_STICKY) e volta a tocar.
 */
public class RadioService extends Service {
    static final String ACT_PLAY = "juradios.wear.PLAY";
    static final String ACT_TOGGLE = "juradios.wear.TOGGLE";
    static final String ACT_STOP = "juradios.wear.STOP";

    // Espera crescente entre tentativas, teto de 30s, sem limite de tentativas.
    private static final long[] BACKOFF_MS = {0, 400, 900, 1800, 3500, 6000, 10000};
    private static final long WATCHDOG_MS = 2000;
    private static final long PREPARE_TIMEOUT_MS = 12000;
    private static final long BUFFERING_TIMEOUT_MS = 7000;
    private static final long POSITION_STALL_MS = 8000;
    private static final long STABLE_RESET_MS = 10000;

    interface Listener { void onState(String status); }

    static RadioService instance;
    static String stationName = "";
    static String stationMeta = "";
    static String stationUrl = "";
    // Streams reserva da mesma radio (principal primeiro).
    static ArrayList<String> stationUrls = new ArrayList<>();
    static String status = "";
    // A pessoa quer ouvir: so muda com pausar/fechar/trocar/tocar dela.
    static boolean wantPlay = false;
    static Listener listener;

    private ExoPlayer player;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focusReq;
    private boolean noisyRegistered = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int attempt = 0;
    private int candidateIndex = 0;
    private int generation = 0;
    private boolean reconnectPending = false;
    private boolean watchdogRunning = false;
    private boolean connecting = false;
    private long connectStartedAt = 0;
    private long bufferingSince = 0;
    private long playingSince = 0;
    private long lastProgressAt = 0;
    private long lastPosition = -1;
    private boolean sawProgress = false;

    private final Runnable reconnectRunnable = () -> {
        reconnectPending = false;
        if (wantPlay) attemptConnect();
    };

    private final Runnable watchdogRunnable = new Runnable() {
        @Override public void run() {
            if (!wantPlay) { watchdogRunning = false; return; }
            checkStall();
            if (wantPlay) handler.postDelayed(this, WATCHDOG_MS);
            else watchdogRunning = false;
        }
    };

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            // Fone/Bluetooth caiu: pausa do sistema, nao da pessoa.
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())
                    && wantPlay) {
                scheduleReconnect(false);
            }
        }
    };

    static boolean isPlaying() {
        return instance != null && instance.player != null && instance.player.isPlaying();
    }
    // Tocando, conectando ou reconectando: o botao mostra pausar.
    static boolean isWantPlay() { return wantPlay; }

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
        android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(change -> {
                if (!wantPlay) return;
                if (change == AudioManager.AUDIOFOCUS_GAIN) {
                    // O sistema devolveu o audio: volta na hora.
                    if (!isPlaying()) {
                        cancelPendingReconnect();
                        attempt = 0;
                        attemptConnect();
                    }
                } else if (change == AudioManager.AUDIOFOCUS_LOSS
                        || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                        || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                    // Ligacao/outro app tomou o audio: nao desiste,
                    // reconecta com espera crescente ate conseguir.
                    scheduleReconnect(false);
                }
            })
            .build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : null;
        if (ACT_PLAY.equals(act)) {
            stationName = intent.getStringExtra("name");
            stationMeta = intent.getStringExtra("meta");
            stationUrl = intent.getStringExtra("url");
            ArrayList<String> urls = intent.getStringArrayListExtra("urls");
            if (stationName == null) stationName = "Rádio";
            if (stationMeta == null) stationMeta = "";
            if (stationUrl == null) stationUrl = "";
            stationUrls = buildCandidates(stationUrl, urls);
            attempt = 0;
            candidateIndex = 0;
            wantPlay = true;
            saveState();
            startForegroundNow();
            cancelPendingReconnect();
            attemptConnect();
        } else if (ACT_TOGGLE.equals(act)) {
            startForegroundNow();
            // Reconectando tambem e "quer ouvir": tocar de novo pausa.
            if (wantPlay) pauseLive(); else playLive();
        } else if (ACT_STOP.equals(act)) {
            stopAll();
            return START_NOT_STICKY;
        } else {
            // Reinicio pelo sistema (processo morto): retoma o que a
            // pessoa estava ouvindo, se ela nao tinha pausado/fechado.
            restoreState();
            if (stationUrl == null || stationUrl.isEmpty()) {
                stopSelf();
                return START_NOT_STICKY;
            }
            startForegroundNow();
            if (wantPlay && !isPlaying() && !reconnectPending) {
                attemptConnect();
            } else {
                refresh();
            }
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
        boolean active = wantPlay;
        Intent open = new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, "juradios_wear")
            .setContentTitle(stationName.isEmpty() ? "Ju Rádios" : stationName)
            .setContentText(stationMeta.isEmpty() ? "Ao vivo • Ju Rádios by Jardel" : stationMeta)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openPi)
            .setOngoing(active)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(new Notification.Action.Builder(
                active ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                active ? "Pausar" : "Tocar", actionIntent(ACT_TOGGLE, 2)).build())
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
            int state = isPlaying() ? PlaybackState.STATE_PLAYING
                : wantPlay ? PlaybackState.STATE_BUFFERING
                : PlaybackState.STATE_PAUSED;
            session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP)
                .setState(state, 0, isPlaying() ? 1f : 0f)
                .build());
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(7, buildNotification());
        notifyUi();
    }

    private boolean requestFocus() {
        if (audio == null || focusReq == null) return true;
        return audio.requestAudioFocus(focusReq)
            == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    // Candidatos: principal, reservas da mesma radio e a variante
    // http<->https de cada um (muito stream so responde num esquema).
    static ArrayList<String> buildCandidates(String primary, ArrayList<String> extras) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (primary != null && !primary.isEmpty()) set.add(primary);
        if (extras != null) {
            for (String u : extras) {
                if (u != null && !u.isEmpty()) set.add(u);
            }
        }
        ArrayList<String> base = new ArrayList<>(set);
        for (String u : base) {
            if (u.startsWith("https://")) set.add("http://" + u.substring(8));
            else if (u.startsWith("http://")) set.add("https://" + u.substring(7));
        }
        return new ArrayList<>(set);
    }

    private String currentCandidate() {
        if (stationUrls.isEmpty()) return stationUrl;
        if (candidateIndex < 0 || candidateIndex >= stationUrls.size()) candidateIndex = 0;
        return stationUrls.get(candidateIndex);
    }

    // Tocar pedido pela pessoa (botao, notificacao, MediaSession).
    void playLive() {
        if (stationUrl == null || stationUrl.isEmpty()) return;
        if (stationUrls.isEmpty()) stationUrls = buildCandidates(stationUrl, null);
        wantPlay = true;
        attempt = 0;
        saveState();
        cancelPendingReconnect();
        attemptConnect();
    }

    private void attemptConnect() {
        if (!wantPlay) return;
        startWatchdog();
        if (!requestFocus()) { scheduleReconnect(false); return; }
        final int gen = ++generation;
        releasePlayer();
        connecting = true;
        connectStartedAt = SystemClock.elapsedRealtime();
        bufferingSince = 0; playingSince = 0; lastProgressAt = 0;
        lastPosition = -1; sawProgress = false;
        try {
            // Media3/ExoPlayer: toca AAC cru (ADTS, ex. FC FM 96.5) e MP3;
            // o MediaPlayer do Wear ficava em "Reconectando..." no AAC cru.
            player = new ExoPlayer.Builder(this).build();
            player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(), false);
            player.setWakeMode(C.WAKE_MODE_NETWORK);
            player.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (gen != generation || !wantPlay) return;
                    if (state == Player.STATE_READY) {
                        connecting = false; bufferingSince = 0;
                        if (playingSince == 0) playingSince = SystemClock.elapsedRealtime();
                        lastProgressAt = SystemClock.elapsedRealtime();
                        setStatus("Ao vivo"); refresh();
                    } else if (state == Player.STATE_BUFFERING) {
                        if (bufferingSince == 0) bufferingSince = SystemClock.elapsedRealtime();
                        setStatus(connecting ? "Conectando…" : "Carregando…");
                    } else if (state == Player.STATE_ENDED) {
                        scheduleReconnect(true);
                    }
                }
                @Override public void onPlayerError(PlaybackException e) {
                    if (gen == generation && wantPlay) scheduleReconnect(true);
                }
            });
            player.setMediaItem(MediaItem.fromUri(currentCandidate()));
            setStatus(attempt == 0 ? "Conectando…" : "Reconectando…");
            refresh();
            player.prepare();
            player.play();
            registerNoisy();
        } catch (Exception e) {
            if (gen == generation && wantPlay) scheduleReconnect(true);
        }
    }

    // Nunca desiste enquanto wantPlay: espera crescente ate 10s e,
    // quando o stream falhou, roda pro proximo candidato/reserva.
    private void scheduleReconnect(boolean rotateCandidate) {
        if (!wantPlay) return;
        generation++;
        connecting = false;
        releasePlayer();
        if (rotateCandidate && stationUrls.size() > 1) {
            candidateIndex = (candidateIndex + 1) % stationUrls.size();
        }
        long delay = BACKOFF_MS[Math.min(attempt, BACKOFF_MS.length - 1)];
        if (attempt < 1000) attempt++;
        setStatus("Reconectando…");
        refresh();
        cancelPendingReconnect();
        reconnectPending = true;
        handler.postDelayed(reconnectRunnable, delay);
        startWatchdog();
    }

    private void cancelPendingReconnect() {
        handler.removeCallbacks(reconnectRunnable);
        reconnectPending = false;
    }

    private void startWatchdog() {
        if (watchdogRunning || !wantPlay) return;
        watchdogRunning = true;
        handler.postDelayed(watchdogRunnable, WATCHDOG_MS);
    }

    private void stopWatchdog() {
        handler.removeCallbacks(watchdogRunnable);
        watchdogRunning = false;
    }

    // Stall: conectando sem preparar, buffering longo ou posicao
    // travada tocando. So cobra posicao se ela ja avancou uma vez
    // (tem stream ao vivo que mantem a posicao em 0 tocando bem).
    private void checkStall() {
        if (!wantPlay || reconnectPending) return;
        long now = SystemClock.elapsedRealtime();
        if (player == null) {
            scheduleReconnect(true);
            return;
        }
        if (connecting) {
            if (now - connectStartedAt > PREPARE_TIMEOUT_MS) scheduleReconnect(true);
            return;
        }
        if (bufferingSince != 0 && now - bufferingSince > BUFFERING_TIMEOUT_MS) {
            scheduleReconnect(true);
            return;
        }
        if (isPlaying()) {
            if (playingSince != 0 && now - playingSince > STABLE_RESET_MS) {
                attempt = 0;
            }
            try {
                long pos = player.getCurrentPosition();
                if (pos != lastPosition) {
                    if (lastPosition != -1) sawProgress = true;
                    lastPosition = pos;
                    lastProgressAt = now;
                } else if (sawProgress && lastProgressAt != 0
                        && now - lastProgressAt > POSITION_STALL_MS) {
                    scheduleReconnect(true);
                }
            } catch (Exception ignored) {}
        } else if (playingSince != 0 && bufferingSince == 0) {
            // Parou sem a pessoa pausar (sistema/stream): reconecta.
            scheduleReconnect(true);
        }
    }

    private void registerNoisy() {
        if (noisyRegistered) return;
        try {
            registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyRegistered = true;
        } catch (Exception ignored) {}
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
    }

    // Pausa da pessoa: para de verdade, sem reconectar.
    void pauseLive() {
        wantPlay = false;
        generation++;
        connecting = false;
        cancelPendingReconnect();
        stopWatchdog();
        releasePlayer();
        saveState();
        setStatus("Pausado");
        refresh();
    }

    // Fechar da pessoa: para de verdade e encerra o servico.
    void stopAll() {
        wantPlay = false;
        generation++;
        connecting = false;
        cancelPendingReconnect();
        stopWatchdog();
        releasePlayer();
        if (audio != null && focusReq != null) audio.abandonAudioFocusRequest(focusReq);
        saveState();
        setStatus("");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private SharedPreferences statePrefs() {
        return getSharedPreferences("juradios_service", MODE_PRIVATE);
    }

    private void saveState() {
        StringBuilder sb = new StringBuilder();
        for (String u : stationUrls) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(u);
        }
        statePrefs().edit()
            .putString("name", stationName)
            .putString("meta", stationMeta)
            .putString("url", stationUrl)
            .putString("urls", sb.toString())
            .putBoolean("wantPlay", wantPlay)
            .apply();
    }

    private void restoreState() {
        if (stationUrl != null && !stationUrl.isEmpty()) return;
        SharedPreferences p = statePrefs();
        stationName = p.getString("name", "");
        stationMeta = p.getString("meta", "");
        stationUrl = p.getString("url", "");
        wantPlay = p.getBoolean("wantPlay", false);
        ArrayList<String> urls = new ArrayList<>();
        String joined = p.getString("urls", "");
        if (joined != null && !joined.isEmpty()) {
            for (String u : joined.split("\n")) {
                if (!u.isEmpty()) urls.add(u);
            }
        }
        stationUrls = buildCandidates(stationUrl, urls);
        candidateIndex = 0;
        attempt = 0;
    }

    @Override public void onDestroy() {
        cancelPendingReconnect();
        stopWatchdog();
        if (noisyRegistered) { try { unregisterReceiver(noisy); } catch (Exception ignored) {} }
        releasePlayer();
        if (session != null) { session.setActive(false); session.release(); }
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
