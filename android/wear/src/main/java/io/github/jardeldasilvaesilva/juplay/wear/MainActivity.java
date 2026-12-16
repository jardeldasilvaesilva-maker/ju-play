package io.github.jardeldasilvaesilva.juplay.wear;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.PowerManager;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    static final String INV = "https://yt.chocolatemoo53.com";
    static final String[] HOSTS = {INV,
        "https://yt-comp1.chocolatemoo53.com/companion",
        "https://yt-comp2.chocolatemoo53.com/companion",
        "https://yt-comp3.chocolatemoo53.com/companion"};
    static final String[][] PRESETS = {
        {"Pagode", "pagode"}, {"Thiaguinho", "Thiaguinho"}, {"Jeito Moleque", "Jeito Moleque"},
        {"Jorge Aragão", "Jorge Aragão"}, {"Fundo de Quintal", "Fundo de Quintal"},
        {"Axé", "axé"}, {"Bell Marques", "Bell Marques"}, {"Sertanejo", "sertanejo"},
        {"Forró", "forró"}, {"MPB", "MPB"}, {"Rock", "rock brasileiro"}, {"Gospel", "gospel"}};

    static class Song { String id, title, artist; Song(String i,String t,String a){id=i;title=t;artist=a;} }

    LinearLayout root;
    TextView status, nowTitle;
    Button playBtn;
    MediaPlayer player;
    List<Song> queue = new ArrayList<>();
    int idx = -1, hostIdx = 0;
    SharedPreferences prefs;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("juplay_wear", MODE_PRIVATE);
        showHome();
    }

    LinearLayout screen() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(48, 40, 48, 56);
        root.setBackgroundColor(Color.parseColor("#160a24"));
        sv.addView(root);
        setContentView(sv);
        return root;
    }
    TextView label(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(8, 10, 8, 10);
        root.addView(t);
        return t;
    }
    Button btn(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(15); b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{Color.parseColor("#7b2ff7"), Color.parseColor("#ff5e8a"), Color.parseColor("#ff9a3d")});
        g.setCornerRadius(60);
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 7, 0, 7);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        root.addView(b);
        return b;
    }
    void toast(String s){ Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void showHome() {
        screen();
        label("🎧 Ju Play", 24, true);
        label("by Jardel", 13, false);
        btn("🔍 Buscar", v -> showSearch());
        btn("🎤 Buscar por voz", v -> voiceSearch());
        btn("🎵 Gêneros e artistas", v -> showPresets());
        btn("⬇ Baixadas (offline)", v -> showSaved(false));
        btn("❤️ Favoritas", v -> showSaved(true));
        if (idx >= 0 && idx < queue.size()) btn("▶ Tocando agora", v -> showPlayer());
    }

    void showSearch() {
        screen();
        label("Buscar música", 20, true);
        EditText e = new EditText(this);
        e.setHint("Nome da música ou artista");
        e.setTextColor(Color.WHITE); e.setHintTextColor(Color.LTGRAY);
        e.setSingleLine(true);
        root.addView(e);
        btn("Buscar", v -> { String q = e.getText().toString().trim(); if (!q.isEmpty()) search(q); });
        btn("🎤 Por voz", v -> voiceSearch());
        btn("← Voltar", v -> showHome());
    }

    void voiceSearch() {
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Fale a música ou artista");
            startActivityForResult(i, 7);
        } catch (Exception ex) { toast("Voz não disponível, use o teclado"); showSearch(); }
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 7 && res == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) search(r.get(0));
        }
    }

    void showPresets() {
        screen();
        label("Gêneros e artistas", 20, true);
        for (String[] p : PRESETS) btn(p[0], v -> search(p[1]));
        btn("← Voltar", v -> showHome());
    }

    String httpGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "JuPlayWear/1.0");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder(); String line;
            while ((line = r.readLine()) != null) sb.append(line);
            return sb.toString();
        }
    }

    void search(String q) {
        screen();
        label("Buscando…", 18, true);
        label(q, 14, false);
        new Thread(() -> {
            try {
                String url = INV + "/api/v1/search?q=" + URLEncoder.encode(q, "UTF-8") + "&type=video";
                JSONArray arr = new JSONArray(httpGet(url));
                List<Song> songs = new ArrayList<>();
                for (int i = 0; i < arr.length() && songs.size() < 20; i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String id = o.optString("videoId");
                    if (id.isEmpty()) continue;
                    songs.add(new Song(id, o.optString("title", "Sem título"), o.optString("author", "")));
                }
                runOnUiThread(() -> showResults(q, songs));
            } catch (Exception ex) {
                runOnUiThread(() -> { toast("Sem internet ou servidor lento. Tente de novo."); showHome(); });
            }
        }).start();
    }

    void showResults(String q, List<Song> songs) {
        screen();
        label(q, 18, true);
        if (songs.isEmpty()) label("Nada encontrado", 15, false);
        for (int i = 0; i < songs.size(); i++) {
            final int pos = i;
            Song s = songs.get(i);
            btn("▶ " + s.title, v -> { queue = songs; idx = pos; playCurrent(); });
        }
        btn("← Voltar", v -> showHome());
    }

    // ---------- saved: favorites + downloads ----------
    JSONArray savedArray(String key) {
        try { return new JSONArray(prefs.getString(key, "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    void saveSong(String key, Song s) {
        JSONArray a = savedArray(key);
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null && s.id.equals(a.optJSONObject(i).optString("id"))) return;
        try {
            JSONObject o = new JSONObject();
            o.put("id", s.id); o.put("title", s.title); o.put("artist", s.artist);
            a.put(o);
            prefs.edit().putString(key, a.toString()).apply();
        } catch (Exception ignored) {}
    }
    List<Song> savedSongs(String key) {
        List<Song> out = new ArrayList<>();
        JSONArray a = savedArray(key);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(new Song(o.optString("id"), o.optString("title"), o.optString("artist")));
        }
        return out;
    }
    File songFile(Song s){ return new File(getFilesDir(), s.id.replaceAll("[^A-Za-z0-9_-]", "_") + ".m4a"); }

    void showSaved(boolean fav) {
        screen();
        label(fav ? "❤️ Favoritas" : "⬇ Baixadas", 20, true);
        List<Song> songs = savedSongs(fav ? "favs" : "downloads");
        if (!fav) songs.removeIf(s -> !songFile(s).exists());
        if (songs.isEmpty()) label(fav ? "Nenhuma favorita ainda" : "Nada baixado ainda", 15, false);
        for (int i = 0; i < songs.size(); i++) {
            final int pos = i;
            btn("▶ " + songs.get(i).title, v -> { queue = songs; idx = pos; playCurrent(); });
        }
        btn("← Voltar", v -> showHome());
    }

    // ---------- player ----------
    String streamUrl(Song s, int host) {
        return HOSTS[host] + "/latest_version?id=" + s.id + "&itag=140&local=true";
    }
    void playCurrent() {
        if (idx < 0 || idx >= queue.size()) return;
        hostIdx = 0;
        startPlayback();
        showPlayer();
    }
    void startPlayback() {
        Song s = queue.get(idx);
        try {
            if (player != null) { player.release(); }
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            player.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            File f = songFile(s);
            if (f.exists() && f.length() > 10000) player.setDataSource(f.getAbsolutePath());
            else player.setDataSource(streamUrl(s, hostIdx));
            player.setOnPreparedListener(mp -> { mp.start(); updatePlayBtn(); setStatus("Tocando"); });
            player.setOnCompletionListener(mp -> next());
            player.setOnErrorListener((mp, what, extra) -> { tryNextHost(); return true; });
            setStatus("Carregando…");
            player.prepareAsync();
            startService(new Intent(this, PlayService.class).putExtra("title", s.title));
        } catch (Exception e) { tryNextHost(); }
    }
    void tryNextHost() {
        Song s = (idx >= 0 && idx < queue.size()) ? queue.get(idx) : null;
        if (s == null || songFile(s).exists()) { setStatus("Não deu pra tocar. Tente de novo."); return; }
        if (hostIdx >= HOSTS.length - 1) { setStatus("Demorou. Baixe pra ouvir offline."); return; }
        hostIdx++;
        setStatus("Carregando… caminho mais rápido");
        startPlayback();
    }
    void setStatus(String s){ if (status != null) runOnUiThread(() -> status.setText(s)); }
    void updatePlayBtn(){ if (playBtn != null && player != null) playBtn.setText(player.isPlaying() ? "⏸ Pausar" : "▶ Tocar"); }
    void next(){ if (idx + 1 < queue.size()) { idx++; playCurrent(); } }
    void prev(){ if (idx > 0) { idx--; playCurrent(); } }

    void showPlayer() {
        if (idx < 0 || idx >= queue.size()) { showHome(); return; }
        Song s = queue.get(idx);
        screen();
        nowTitle = label(s.title, 17, true);
        label(s.artist, 13, false);
        status = label(player != null && player.isPlaying() ? "Tocando" : "Carregando…", 13, false);
        btn("⏮ Anterior", v -> prev());
        playBtn = btn(player != null && player.isPlaying() ? "⏸ Pausar" : "▶ Tocar", v -> {
            if (player == null) { playCurrent(); return; }
            if (player.isPlaying()) player.pause(); else player.start();
            updatePlayBtn();
        });
        btn("⏭ Próxima", v -> next());
        btn("❤️ Favoritar", v -> { saveSong("favs", s); toast("Favoritada ❤️"); });
        btn(songFile(s).exists() ? "✓ Baixada (offline)" : "⬇ Baixar no relógio", v -> download(s));
        btn("⌂ Início", v -> showHome());
    }

    void download(Song s) {
        if (songFile(s).exists()) { toast("Já está baixada"); return; }
        toast("Baixando…");
        new Thread(() -> {
            boolean ok = false;
            for (int h = 0; h < HOSTS.length && !ok; h++) {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(streamUrl(s, h)).openConnection();
                    c.setInstanceFollowRedirects(true);
                    c.setConnectTimeout(15000); c.setReadTimeout(60000);
                    c.setRequestProperty("User-Agent", "JuPlayWear/1.0");
                    if (c.getResponseCode() / 100 != 2) continue;
                    File tmp = new File(getFilesDir(), s.id + ".tmp");
                    try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    if (tmp.length() > 10000 && tmp.renameTo(songFile(s))) ok = true;
                    else tmp.delete();
                } catch (Exception ignored) {}
            }
            final boolean done = ok;
            runOnUiThread(() -> {
                if (done) { saveSong("downloads", s); toast("Baixada ✓ toca offline"); showPlayer(); }
                else toast("Download falhou. Tente de novo.");
            });
        }).start();
    }

    @Override protected void onDestroy() {
        // Keep playing via foreground service notification; release only when service stopped by user.
        super.onDestroy();
    }
}
