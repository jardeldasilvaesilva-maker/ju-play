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
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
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
    static final String ACT_SHUFFLE = "juplay.wear.SHUFFLE";
    static final String ACT_REPEAT = "juplay.wear.REPEAT";
    static final String ACT_TIMER = "juplay.wear.TIMER";
    static final String ACT_JUMP = "juplay.wear.JUMP";
    static final String ACT_SEEK = "juplay.wear.SEEK";

    interface Listener { void onState(String status); }

    // Estado compartilhado com a tela (mesmo processo).
    static PlayService instance;
    static List<MainActivity.Song> queue = new ArrayList<>();
    static int idx = -1;
    static String status = "";
    static Listener listener;
    // Intencao da pessoa: true = quer ouvir. Sistema/foco nao muda isso
    // sozinho; so pausar no botao, fone desconectado ou erro final.
    static boolean wantPlay = false;
    static boolean shuffle = false;
    static int repeatMode = 0; // 0 desligado, 1 tudo, 2 uma
    static long sleepEndsAt = 0;

    private ExoPlayer player;
    private boolean usingLocal = false;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focusReq;
    private int hostIdx = 0;
    private boolean noisyRegistered = false;
    private int generation = 0;
    private Bitmap largeArt; private String largeArtUrl="", largeArtTried="";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tickRunnable = new Runnable(){
        @Override public void run(){
            notifyUi();
            handler.postDelayed(this,1000);
        }};
    private final Runnable sleepRunnable = () -> {
        sleepEndsAt = 0;
        pause();
        setStatus("Timer de sono: pausado ⏱");
        refresh();
    };

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) {
                wantPlay = false;
                if (player != null) player.pause();
                setStatus("Fone desconectou. Toque ▶");
                refresh();
            }
        }
    };

    static long position(){
        try{ return instance!=null&&instance.player!=null?Math.max(0,instance.player.getCurrentPosition()):0; }
        catch(Exception e){ return 0; }
    }
    static long duration(){
        try{ return instance!=null&&instance.player!=null?Math.max(0,instance.player.getDuration()):0; }
        catch(Exception e){ return 0; }
    }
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
        android.content.SharedPreferences pr =
            getSharedPreferences("juplay_wear", MODE_PRIVATE);
        shuffle = pr.getBoolean("shuffle", false);
        repeatMode = pr.getInt("repeatMode", 0);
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
            @Override public void onSeekTo(long pos) {
                if (player != null) { player.seekTo(Math.max(0,pos)); refresh(); }
            }
        });
        session.setActive(true);
        handler.postDelayed(tickRunnable,1000);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : null;
        if (ACT_PLAY_QUEUE.equals(act)) {
            String[] ids = intent.getStringArrayExtra("ids");
            String[] titles = intent.getStringArrayExtra("titles");
            String[] artists = intent.getStringArrayExtra("artists");
            String[] urls = intent.getStringArrayExtra("urls");
            String[] arts = intent.getStringArrayExtra("arts");
            String[] albums = intent.getStringArrayExtra("albums");
            if (ids != null && titles != null) {
                queue = new ArrayList<>();
                for (int i = 0; i < ids.length; i++) {
                    queue.add(new MainActivity.Song(ids[i], titles[i],
                        artists != null && i < artists.length ? artists[i] : "",
                        urls != null && i < urls.length ? urls[i] : "",
                        arts != null && i < arts.length ? arts[i] : "",
                        albums != null && i < albums.length ? albums[i] : ""));
                }
                idx = Math.max(0, Math.min(intent.getIntExtra("idx", 0), queue.size() - 1));
            }
            // Primeiro plano JA (regra dos 5s), depois carrega a musica.
            startForegroundNow();
            hostIdx = 0;
            startPlayback();
        } else if (ACT_TOGGLE.equals(act)) {
            startForegroundNow();
            if (player == null || player.getPlaybackState() == Player.STATE_IDLE
                    || player.getPlaybackState() == Player.STATE_ENDED) {
                if (current() != null) { hostIdx = 0; startPlayback(); }
            } else if (wantPlay) pause(); else resume();
        } else if (ACT_NEXT.equals(act)) {
            startForegroundNow(); next();
        } else if (ACT_PREV.equals(act)) {
            startForegroundNow(); prev();
        } else if (ACT_BACK15.equals(act)) {
            startForegroundNow(); seekBy(-15000);
        } else if (ACT_FWD30.equals(act)) {
            startForegroundNow(); seekBy(30000);
        } else if (ACT_SHUFFLE.equals(act)) {
            startForegroundNow();
            shuffle = intent.hasExtra("value") ? intent.getBooleanExtra("value", shuffle) : !shuffle;
            getSharedPreferences("juplay_wear", MODE_PRIVATE).edit()
                .putBoolean("shuffle", shuffle).apply();
            setStatus("Aleatório " + (shuffle ? "ligado 🔀" : "desligado"));
            refresh();
        } else if (ACT_REPEAT.equals(act)) {
            startForegroundNow();
            repeatMode = intent.hasExtra("mode") ? intent.getIntExtra("mode", repeatMode) % 3 : (repeatMode + 1) % 3;
            getSharedPreferences("juplay_wear", MODE_PRIVATE).edit()
                .putInt("repeatMode", repeatMode).apply();
            setStatus("Repetir: " + (repeatMode == 2 ? "uma 🔁"
                : repeatMode == 1 ? "tudo 🔁" : "desligado"));
            refresh();
        } else if (ACT_TIMER.equals(act)) {
            startForegroundNow();
            int minutes = intent.getIntExtra("minutes", 0);
            handler.removeCallbacks(sleepRunnable);
            if (minutes > 0) {
                sleepEndsAt = System.currentTimeMillis() + minutes * 60000L;
                handler.postDelayed(sleepRunnable, minutes * 60000L);
                setStatus("Timer de sono: " + minutes + " min ⏱");
            } else {
                sleepEndsAt = 0;
                setStatus("Timer de sono desligado");
            }
            refresh();
        } else if (ACT_JUMP.equals(act)) {
            startForegroundNow();
            int pos = intent.getIntExtra("idx", -1);
            if (pos >= 0 && pos < queue.size()) { idx = pos; hostIdx = 0; startPlayback(); }
        } else if (ACT_SEEK.equals(act)) {
            startForegroundNow();
            if(player!=null){ player.seekTo(Math.max(0,intent.getLongExtra("pos",0))); refresh(); }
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
        Notification.Builder b = new Notification.Builder(this, "juplay_wear");
        Bitmap artBmp=artBitmap(s);
        if(artBmp!=null) b.setLargeIcon(artBmp);
        b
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

    private Bitmap artBitmap(MainActivity.Song s){
        if(s==null) return null;
        String url=s.artUrl();
        if(url==null||url.isEmpty()) return null;
        if(url.equals(largeArtUrl)&&largeArt!=null) return largeArt;
        File f=new File(new File(getCacheDir(),"encartes"),Math.abs(url.hashCode())+".jpg");
        if(f.exists()&&f.length()>1000){
            Bitmap bmp=BitmapFactory.decodeFile(f.getAbsolutePath());
            if(bmp!=null){ largeArt=bmp; largeArtUrl=url; return bmp; }
        }
        if(url.equals(largeArtTried)) return null;
        largeArtTried=url;
        final String wanted=url;
        new Thread(() -> {
            try{
                java.net.HttpURLConnection c=(java.net.HttpURLConnection)new java.net.URL(wanted).openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(12000);
                try(java.io.InputStream in=c.getInputStream()){
                    Bitmap bmp=BitmapFactory.decodeStream(in);
                    if(bmp!=null) handler.post(() -> {
                        MainActivity.Song cur=current();
                        if(cur!=null&&wanted.equals(cur.artUrl())){
                            largeArt=bmp; largeArtUrl=wanted; refresh();
                        }});
                }
            }catch(Exception ignored){}
        }).start();
        return null;
    }
    private void refresh() {
        MainActivity.Song s = current();
        if (session != null) {
            session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, s != null ? s.title : "Ju Play")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, s != null ? s.artist : "")
                .putString(MediaMetadata.METADATA_KEY_ALBUM, s != null ? s.album : "")
                .putString(MediaMetadata.METADATA_KEY_ART_URI, s != null ? s.artUrl() : "")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration())
                .build());
            long pos = 0;
            try { if (player != null) pos = player.getCurrentPosition(); } catch (Exception ignored) {}
            session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SKIP_TO_NEXT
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
                if (change == AudioManager.AUDIOFOCUS_GAIN) {
                    if (wantPlay && player != null) { player.play(); setStatus("Tocando"); refresh(); }
                } else if (change == AudioManager.AUDIOFOCUS_LOSS
                        || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    // Outro app pegou o som: pausa, mas volta sozinho
                    // quando o foco voltar (wantPlay continua true).
                    if (player != null) player.pause();
                    if (wantPlay) setStatus("Outro app pegou o som…");
                    refresh();
                }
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

    private String errorReason(PlaybackException e) {
        String code = e != null ? e.getErrorCodeName() : "";
        if (code.contains("NETWORK") || code.contains("IO_")) return "sem internet/servidor";
        if (code.contains("DECODER") || code.contains("PARSING")) return "formato nao abriu";
        if (code.contains("SOURCE")) return "servidor recusou";
        return code.isEmpty() ? "erro desconhecido" : code;
    }
    private void startPlayback() {
        MainActivity.Song s = current();
        if (s == null) return;
        wantPlay = true;
        final int gen = ++generation;
        final boolean localAtStart;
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
            localAtStart = usingLocal;
            String uri = s.isPodcast() ? s.url
                : usingLocal ? Uri.fromFile(f).toString()
                : streamUrl(s, hostIdx);
            player.setMediaItem(MediaItem.fromUri(uri));
            final ExoPlayer mine = player;
            mine.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (gen != generation) return;
                    if (state == Player.STATE_READY) {
                        registerNoisy();
                        if (wantPlay) mine.play();
                        if (mine.isPlaying()) setStatus("Tocando");
                        refresh();
                    } else if (state == Player.STATE_ENDED) {
                        if (s.id != null && s.id.startsWith("radio:")) {
                            if (wantPlay) { setStatus("Rádio reconectando…");
                                handler.postDelayed(() -> { if (wantPlay) startPlayback(); }, 1200); }
                        } else nextInternal(true);
                    }
                }
                @Override public void onIsPlayingChanged(boolean playing) {
                    if (gen != generation) return;
                    if (playing) setStatus("Tocando");
                    else if (wantPlay && mine.getPlaybackState() == Player.STATE_READY) {
                        // Pausou sem a pessoa pedir: retoma na hora.
                        setStatus("Retomando…");
                        handler.postDelayed(() -> {
                            if (gen == generation && wantPlay && player == mine
                                    && !mine.isPlaying()) mine.play();
                        }, 600);
                    }
                    refresh();
                }
                @Override public void onPlayerError(PlaybackException e) {
                    if (gen != generation) return;
                    String motivo = errorReason(e);
                    if (localAtStart) {
                        usingLocal = false;
                        try { songFile(s).delete(); } catch (Exception ignored) {}
                        hostIdx = 0;
                        setStatus("Baixada com erro (" + motivo + "). Tocando online…");
                        startPlayback();
                    } else if (s.id != null && s.id.startsWith("radio:")) {
                        // Radio ao vivo: reconecta sozinha, sem desistir,
                        // ate a pessoa pausar.
                        if (wantPlay) { setStatus("Rádio reconectando…");
                            handler.postDelayed(() -> { if (wantPlay) startPlayback(); }, 2500); }
                    } else if (s.isPodcast()) {
                        wantPlay = false;
                        setStatus("Não tocou: " + motivo + ". Toque ▶ de novo");
                        refresh();
                    } else {
                        setStatus("Falhou (" + motivo + "). Tentando outro caminho…");
                        tryNextHost();
                    }
                }
            });
            setStatus(localAtStart ? "Tocando baixada…" : "Carregando…");
            refresh();
            requestFocus();
            player.setPlayWhenReady(true);
            player.prepare();
            player.play();
            // Vigia: se em 12s nao tocou (buffer eterno/sem erro),
            // troca de caminho sozinho em vez de ficar parado.
            handler.postDelayed(() -> {
                if (gen != generation || !wantPlay || player == null) return;
                if (player.isPlaying()) return;
                if (localAtStart) {
                    usingLocal = false;
                    try { songFile(s).delete(); } catch (Exception ignored) {}
                    hostIdx = 0;
                    setStatus("Baixada nao abriu. Tocando online…");
                    startPlayback();
                } else if (s.id != null && s.id.startsWith("radio:")) {
                    setStatus("Rádio reconectando…"); startPlayback();
                } else if (!s.isPodcast()) {
                    setStatus("Demorando… tentando outro caminho");
                    tryNextHost();
                } else {
                    wantPlay = false;
                    setStatus("Não tocou: demorou demais. Toque ▶ de novo");
                    refresh();
                }
            }, 12000);
        } catch (Exception e) {
            if (s.isPodcast()) {
                wantPlay = false;
                setStatus("Não tocou. Toque ▶ de novo"); refresh();
            } else tryNextHost();
        }
    }

    private void tryNextHost() {
        MainActivity.Song s = current();
        if (s == null || s.isPodcast()) {
            wantPlay = false;
            setStatus("Não deu pra tocar. Toque ▶ de novo"); refresh(); return;
        }
        if (hostIdx >= MainActivity.HOSTS.length - 1) {
            wantPlay = false;
            setStatus("Nenhum caminho tocou. Toque ▶ pra tentar de novo"); refresh(); return;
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
        wantPlay = true;
        if (player == null || player.getPlaybackState() == Player.STATE_IDLE
                || player.getPlaybackState() == Player.STATE_ENDED) {
            if (current() != null) { hostIdx = 0; startPlayback(); }
            return;
        }
        requestFocus();
        player.setPlayWhenReady(true);
        player.play();
        registerNoisy();
        setStatus(player.isPlaying() ? "Tocando" : "Carregando…");
        refresh();
    }
    void pause() {
        wantPlay = false;
        if (player != null) player.pause();
        setStatus("Pausado");
        refresh();
    }
    void next() { nextInternal(false); }
    void nextInternal(boolean auto) {
        if (queue.isEmpty()) return;
        if (auto && repeatMode == 2) { hostIdx = 0; startPlayback(); return; }
        if (shuffle && queue.size() > 1) {
            int pos;
            do { pos = new java.util.Random().nextInt(queue.size()); } while (pos == idx);
            idx = pos; hostIdx = 0; startPlayback(); return;
        }
        if (idx + 1 < queue.size()) { idx++; hostIdx = 0; startPlayback(); }
        else if (repeatMode == 1) { idx = 0; hostIdx = 0; startPlayback(); }
        else { wantPlay = false; setStatus("Fim da fila"); refresh(); }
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
        wantPlay = false;
        generation++;
        if (player != null) { try { player.stop(); } catch (Exception ignored) {} player.release(); player = null; }
        if (audio != null && focusReq != null) audio.abandonAudioFocusRequest(focusReq);
        setStatus("");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
handler.removeCallbacks(tickRunnable);
        if (noisyRegistered) { try { unregisterReceiver(noisy); } catch (Exception ignored) {} }
        if (player != null) { player.release(); player = null; }
        if (session != null) { session.setActive(false); session.release(); }
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
