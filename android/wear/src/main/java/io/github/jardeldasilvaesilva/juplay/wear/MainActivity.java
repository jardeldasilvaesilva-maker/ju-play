package io.github.jardeldasilvaesilva.juplay.wear;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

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

    static class Song { String id, title, artist, url="";
        Song(String i,String t,String a){id=i;title=t;artist=a;}
        Song(String i,String t,String a,String u){id=i;title=t;artist=a;url=u==null?"":u;}
        boolean isPodcast(){ return url!=null && !url.isEmpty(); } }

    LinearLayout root;
    TextView status, nowTitle, nowMeta, volumeLabel, coverView, clockView;
    Button playBtn;
    AudioManager audio;
    List<Song> queue = new ArrayList<>();
    int idx = -1;
    SharedPreferences prefs;
    Presenca presenca;
    boolean emHome = true;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("juplay_wear", MODE_PRIVATE);
        presenca = new Presenca(this);
        audio = getSystemService(AudioManager.class);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 9);
        }
        // Tela acompanha o servico (notificacao/fone podem pausar, trocar de faixa).
        PlayService.listener = st -> runOnUiThread(() -> {
            syncFromService();
            if (clockView != null) clockView.setText(clockNow());
            if (status != null) status.setText(PlayService.status);
            updatePlayBtn();
            MainActivity.Song cur = PlayService.current();
            if (cur != null) {
                if (nowTitle != null) nowTitle.setText(cur.title);
                if (nowMeta != null) nowMeta.setText(
                    (cur.artist == null || cur.artist.isEmpty() ? "" : cur.artist + "  •  ")
                    + PlayService.status);
                if (coverView != null) {
                    coverView.setText(initials(cur.title));
                    GradientDrawable g = grad(coverColors(cur.title), 14);
                    g.setShape(GradientDrawable.OVAL); coverView.setBackground(g);
                }
            }
        });
        showHome();
        ApkUpdater.checkAndPrompt(this,"https://jardeldasilvaesilva-maker.github.io/ju-play/version.json","wearApkVersionCode","https://jardeldasilvaesilva-maker.github.io/ju-play/Ju-Play-Wear.apk","Ju Play relógio");
    }

    int dp(int v){ return Math.round(v * getResources().getDisplayMetrics().density); }
    GradientDrawable grad(int[] colors, int radius){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors);
        g.setCornerRadius(dp(radius)); return g;
    }
    GradientDrawable cardBg(){
        GradientDrawable g=new GradientDrawable();
        g.setColor(Color.parseColor("#232323")); g.setCornerRadius(dp(999));
        g.setStroke(dp(1), Color.parseColor("#2e2e2e")); return g;
    }
    LinearLayout screen() {
        emHome = false;
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setScrollbarFadingEnabled(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(16), dp(22), dp(16), dp(44));
root.setBackgroundColor(Color.BLACK);
        sv.addView(root);
        setContentView(sv);
        return root;
    }
    TextView label(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(6), dp(5), dp(6), dp(5));
        root.addView(t);
        return t;
    }
    TextView muted(String s,int sp){
        TextView t=label(s,sp,false); t.setTextColor(Color.parseColor("#a7a7a7")); return t;
    }
    void logoHeader(){
        TextView logo=new TextView(this);
        logo.setText("JU"); logo.setTextSize(26); logo.setTextColor(Color.WHITE);
        logo.setTypeface(Typeface.DEFAULT_BOLD); logo.setGravity(Gravity.CENTER);
        GradientDrawable g=grad(new int[]{Color.parseColor("#7b2ff7"),Color.parseColor("#ff5e8a"),Color.parseColor("#ff9a3d")},999);
        g.setShape(GradientDrawable.OVAL); logo.setBackground(g);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(72),dp(72));
        lp.setMargins(0,dp(4),0,dp(6)); logo.setLayoutParams(lp); root.addView(logo);
        label("Ju Play",26,true);
        TextView by=muted("by Jardel",13); by.setPadding(0,0,0,dp(10));
    }
    Button btn(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(16); b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setAllCaps(false);
        b.setBackground(grad(new int[]{Color.parseColor("#7b2ff7"),Color.parseColor("#ff5e8a"),Color.parseColor("#ff9a3d")},999));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        lp.setMargins(0, dp(6), 0, dp(6));
        b.setLayoutParams(lp); b.setOnClickListener(l); root.addView(b); return b;
    }
    Button btnDark(String s, View.OnClickListener l){
        Button b=new Button(this); b.setText(s); b.setTextSize(15);
        b.setTextColor(Color.WHITE); b.setAllCaps(false); b.setBackground(cardBg());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(54));
        lp.setMargins(0,dp(5),0,dp(5)); b.setLayoutParams(lp);
        b.setOnClickListener(l); root.addView(b); return b;
    }
    // Linha de menu: icone circular + titulo + subtitulo, alvo grande de toque.
    void menuRow(String icon,String title,String sub,View.OnClickListener l){
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6),dp(8),dp(6),dp(8));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0,dp(5),0,dp(5)); row.setLayoutParams(lp);
        TextView ic=new TextView(this); ic.setText(icon); ic.setTextSize(20);
        ic.setGravity(Gravity.CENTER);
        GradientDrawable g=new GradientDrawable(); g.setColor(Color.parseColor("#232323"));
        g.setShape(GradientDrawable.OVAL); ic.setBackground(g);
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48))); row.addView(ic);
        LinearLayout texts=new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(9),0,dp(2),0);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        TextView t=new TextView(this); t.setText(title); t.setTextSize(14); t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTextColor(Color.WHITE); t.setTypeface(Typeface.DEFAULT_BOLD); texts.addView(t);
        TextView st=new TextView(this); st.setText(sub); st.setTextSize(11); st.setMaxLines(2); st.setEllipsize(TextUtils.TruncateAt.END);
        st.setTextColor(Color.parseColor("#a7a7a7")); texts.addView(st);
        row.addView(texts);
        TextView chev=new TextView(this); chev.setText("›"); chev.setTextSize(18);
        chev.setTextColor(Color.parseColor("#a7a7a7")); row.addView(chev);
        row.setOnClickListener(l); root.addView(row);
    }
    String initials(String title){
        if(title==null||title.trim().isEmpty()) return "♪";
        String[] w=title.trim().split("\\s+");
        String a=w[0].substring(0,1).toUpperCase();
        return w.length>1 ? a+w[1].substring(0,1).toUpperCase() : a;
    }
    int[] coverColors(String seed){
        int[][] palettes={
            {Color.parseColor("#7b2ff7"),Color.parseColor("#ff5e8a")},
            {Color.parseColor("#ff5e8a"),Color.parseColor("#ff9a3d")},
            {Color.parseColor("#5b2ee5"),Color.parseColor("#00b4db")},
            {Color.parseColor("#f857a6"),Color.parseColor("#ff5858")},
            {Color.parseColor("#8e2de2"),Color.parseColor("#ff6a00")},
            {Color.parseColor("#11998e"),Color.parseColor("#38ef7d")}};
        int h=seed==null?0:Math.abs(seed.hashCode());
        return palettes[h%palettes.length];
    }
    TextView cover(String title,int sizeDp){
        TextView c=new TextView(this); c.setText(initials(title));
        c.setTextSize(sizeDp>=90?30:16); c.setTextColor(Color.WHITE);
        c.setTypeface(Typeface.DEFAULT_BOLD); c.setGravity(Gravity.CENTER);
        GradientDrawable g=grad(coverColors(title),999); g.setShape(GradientDrawable.OVAL);
        c.setBackground(g);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp));
        lp.setMargins(0,dp(6),0,dp(6)); c.setLayoutParams(lp); return c;
    }
    // Cartao de musica: capa circular, titulo (2 linhas), artista, play.
    void songRow(Song s, View.OnClickListener l){
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6),dp(7),dp(6),dp(7));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0,dp(5),0,dp(5)); row.setLayoutParams(lp);
        row.addView(cover(s.title,52));
        LinearLayout texts=new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(11),0,dp(6),0);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        TextView t=new TextView(this); t.setText(s.title); t.setTextSize(15);
        t.setTextColor(Color.WHITE); t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END); texts.addView(t);
        String sub=(s.artist==null?"":s.artist)+(songFile(s).exists()?"  ✓ baixada":"");
        if(!sub.trim().isEmpty()){
            TextView st=new TextView(this); st.setText(sub); st.setTextSize(11); st.setMaxLines(2); st.setEllipsize(TextUtils.TruncateAt.END);
            st.setTextColor(Color.parseColor("#a7a7a7"));
            st.setMaxLines(1); st.setEllipsize(TextUtils.TruncateAt.END); texts.addView(st);
        }
        row.addView(texts);
        row.setOnClickListener(l); root.addView(row);
    }
    void toast(String s){ Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    // Voltar visivel no topo de toda tela interna. So navega:
    // a musica continua em segundo plano no PlayService.
    void backTop(Runnable destino){
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Button b=new Button(this); b.setText("‹ Voltar"); b.setTextSize(13);
        b.setTextColor(Color.WHITE); b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setBackground(cardBg());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(92),dp(38));
        lp.setMargins(0,0,0,dp(4)); b.setLayoutParams(lp);
        b.setOnClickListener(v -> destino.run());
        row.addView(b); root.addView(row);
    }

    // Home simples padrao dos grandes apps de relogio (sem copiar marca):
    // cabecalho pequeno, busca em pilula, biblioteca em blocos 2x2.
    void tileRow(String[][] tiles, View.OnClickListener[] actions) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < tiles.length; i++) {
            final View.OnClickListener act = actions[i];
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(4), dp(10), dp(4), dp(10));
            GradientDrawable g = grad(new int[]{
                Color.parseColor(tiles[i][2]), Color.parseColor(tiles[i][3])}, 18);
            tile.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(76), 1f);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            tile.setLayoutParams(lp);
            TextView ic = new TextView(this);
            ic.setText(tiles[i][0]); ic.setTextSize(20); ic.setGravity(Gravity.CENTER);
            tile.addView(ic);
            TextView t = new TextView(this);
            t.setText(tiles[i][1]); t.setTextSize(13); t.setTextColor(Color.WHITE);
            t.setTypeface(Typeface.DEFAULT_BOLD); t.setGravity(Gravity.CENTER);
            t.setMaxLines(1); t.setEllipsize(TextUtils.TruncateAt.END);
            tile.addView(t);
            tile.setOnClickListener(act);
            row.addView(tile);
        }
        root.addView(row);
    }

    String clockNow(){
        return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(new java.util.Date());
    }
    // Pilula Buscar/Biblioteca (padrao das fotos, identidade Ju Play).
    Button pillBtn(String text, View.OnClickListener l){
        Button b=new Button(this); b.setText(text); b.setTextSize(20);
        b.setTextColor(Color.WHITE); b.setAllCaps(false);
        GradientDrawable g=new GradientDrawable();
        g.setColor(Color.parseColor("#232323")); g.setCornerRadius(dp(999));
        b.setBackground(g);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(52),1f);
        lp.setMargins(dp(4),dp(4),dp(4),dp(2)); b.setLayoutParams(lp);
        b.setOnClickListener(l); return b;
    }
    void pillLabel(String text){
        TextView t=new TextView(this); t.setText(text); t.setTextSize(13);
        t.setTextColor(Color.WHITE); t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        root.addView(t);
    }
    boolean isSaved(String key,Song s){
        JSONArray a=savedArray(key);
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i);
            if(o!=null && s.id.equals(o.optString("id"))) return true;
        }
        return false;
    }
    void removeSong(String key,Song s){
        JSONArray a=savedArray(key), out=new JSONArray();
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i);
            if(o!=null && !s.id.equals(o.optString("id"))) out.put(o);
        }
        prefs.edit().putString(key,out.toString()).apply();
    }
    void toggleFavorite(Song s){
        String key=s.isPodcast()?"podFavs":"favs";
        if(isSaved(key,s)){ removeSong(key,s); toast("Removido das favoritas"); }
        else { saveSong(key,s); toast("Adicionado ❤️"); }
    }
    void addToMyPlaylist(Song s){
        if(isSaved("minhaPlaylist",s)) toast("Já está na sua playlist");
        else { saveSong("minhaPlaylist",s); toast("Adicionado à playlist ✓"); }
    }
    void showLibrary(){
        screen(); backTop(this::showHome);
        label("Biblioteca",20,true);
        menuRow("⬇","Downloads","Baixadas, toca offline",v -> showSaved(false));
        menuRow("📃","Playlists","Prontas e a sua",v -> showPlaylists());
        menuRow("🎙️","Podcasts","Episódios",v -> showPodcasts());
        menuRow("🎤","Artistas","Gêneros e artistas",v -> showPresets());
        menuRow("❤️","Favoritas","Suas músicas do coração",v -> showSaved(true));
    }
    void showSavedKey(String key,String title){
        screen(); backTop(this::showPlaylists); label(title,20,true);
        List<Song> songs=savedSongs(key);
        if(songs.isEmpty()) label("Nada aqui ainda",15,false);
        else menuRow("▶","Tocar tudo",songs.size()+" músicas na fila",
            v -> { queue=songs; idx=0; playCurrent(); });
        for(int i=0;i<songs.size();i++){
            final int pos=i;
            songRow(songs.get(i),v -> { queue=songs; idx=pos; playCurrent(); });
        }
    }
    void showHome() {
        screen(); emHome = true;
        root.setPadding(dp(12), dp(10), dp(12), dp(40));
        // Casa pequena no topo, como nas fotos.
        TextView casa = new TextView(this);
        casa.setText("⌂"); casa.setTextSize(20); casa.setTextColor(Color.WHITE);
        casa.setGravity(Gravity.CENTER); root.addView(casa);
        // Buscar / Biblioteca em pilulas lado a lado.
        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);
        pills.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(pills);
        LinearLayout rootSave = root;
        pills.addView(pillBtn("🔍", v -> showSearch()));
        pills.addView(pillBtn("▦", v -> showLibrary()));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.HORIZONTAL);
        labels.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(labels);
        root = labels; pillLabel("Buscar"); pillLabel("Biblioteca"); root = rootSave;
        syncFromService();
        if (PlayService.current() != null)
            menuRow("▶", "Tocando agora", PlayService.current().title, v -> showPlayer());
        label("Seus artistas favoritos", 15, true);
        for (int i = 1; i <= 4 && i < PRESETS.length; i++) {
            final String[] pr = PRESETS[i];
            menuRow("🎤", pr[0], "Toque e ouça", v -> search(pr[1]));
        }
        label("Playlists pra você", 15, true);
        menuRow("📃", "Playlists prontas", "Pagode, forró, sertanejo…", v -> showPlaylists());
        menuRow("⬇", "Baixadas", "Toca sem internet", v -> showSaved(false));
        menuRow("🎤", "Buscar por voz", "Fale o artista ou a música", v -> voiceSearch());
        menuRow("🎙️", "Podcasts", "Buscar e ouvir episódios", v -> showPodcasts());
    }

    void showSearch() {
        screen(); backTop(this::showHome);
        label("Buscar música", 20, true);
        EditText e = new EditText(this);
        e.setHint("Nome da música ou artista");
        e.setTextColor(Color.WHITE); e.setHintTextColor(Color.LTGRAY);
        e.setSingleLine(true);
        e.setBackground(cardBg()); e.setPadding(dp(18),dp(14),dp(18),dp(14));
        LinearLayout.LayoutParams elp=new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.setMargins(0,dp(8),0,dp(8)); e.setLayoutParams(elp);
        root.addView(e);
        btn("Buscar", v -> { String q = e.getText().toString().trim(); if (!q.isEmpty()) search(q); });
        menuRow("🎤","Buscar por voz","Fale o artista ou a música",v -> voiceSearch());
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
        if ((req == 7 || req == 8) && res == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) {
                if (req == 8) searchPodcasts(r.get(0)); else search(r.get(0));
            }
        }
    }
    void voiceSearchPodcast() {
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Fale o podcast");
            startActivityForResult(i, 8);
        } catch (Exception ex) { toast("Voz não disponível, use o teclado"); showPodcasts(); }
    }

    // ---------- Podcasts (leve: so carrega ao abrir, iTunes + RSS publico) ----------
    void showPodcasts() {
        screen(); backTop(this::showHome);
        label("🎙️ Podcasts", 20, true);
        muted("Buscar e ouvir episódios",13);
        EditText e = new EditText(this);
        e.setHint("Nome do podcast");
        e.setTextColor(Color.WHITE); e.setHintTextColor(Color.LTGRAY);
        e.setSingleLine(true); e.setBackground(cardBg());
        e.setPadding(dp(18),dp(14),dp(18),dp(14));
        LinearLayout.LayoutParams elp=new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.setMargins(0,dp(8),0,dp(8)); e.setLayoutParams(elp); root.addView(e);
        btn("Buscar podcast", v -> { String q=e.getText().toString().trim(); if(!q.isEmpty()) searchPodcasts(q); });
        menuRow("🎤","Buscar por voz","Fale o nome do podcast",v -> voiceSearchPodcast());
        if (!savedSongs("podRecentes").isEmpty())
            menuRow("🕘","Recentes","Episódios que você ouviu",v -> showPodcastSaved("podRecentes","🕘 Recentes"));
        if (!savedSongs("podFavs").isEmpty())
            menuRow("❤️","Favoritos","Episódios do coração",v -> showPodcastSaved("podFavs","❤️ Favoritos"));
        label("Pra começar",15,true);
        String[] sug={"notícias","comédia","futebol","história","saúde","negócios"};
        for (String q: sug) btnDark(q, v -> searchPodcasts(q));
    }
    void searchPodcasts(String q) {
        screen(); backTop(this::showPodcasts); label("Buscando podcasts…",18,true); label(q,14,false);
        new Thread(() -> {
            try {
                String url="https://itunes.apple.com/search?term="+URLEncoder.encode(q,"UTF-8")
                    +"&media=podcast&entity=podcast&limit=20&country=BR";
                JSONObject rootJson=new JSONObject(httpGet(url));
                JSONArray arr=rootJson.optJSONArray("results");
                List<Song> pods=new ArrayList<>();
                if (arr!=null) for(int i=0;i<arr.length();i++){
                    JSONObject o=arr.optJSONObject(i); if(o==null) continue;
                    String feed=o.optString("feedUrl"); if(feed.isEmpty()) continue;
                    pods.add(new Song(feed,o.optString("collectionName","Podcast"),o.optString("artistName","")));
                }
                runOnUiThread(() -> {
                    screen(); backTop(this::showPodcasts); label("🎙️ "+q,18,true);
                    if(pods.isEmpty()) label("Nada encontrado",15,false);
                    for(Song pod: pods) songRow(pod, v -> showEpisodes(pod));
                });
            } catch(Exception ex){
                runOnUiThread(() -> { toast("Sem internet ou busca lenta. Tente de novo."); showPodcasts(); });
            }
        }).start();
    }
    void showEpisodes(Song pod) {
        screen(); backTop(this::showPodcasts); label("Carregando episódios…",18,true); label(pod.title,14,false);
        new Thread(() -> {
            List<Song> eps=new ArrayList<>();
            try {
                HttpURLConnection c=(HttpURLConnection)new URL(pod.id).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(25000);
                c.setRequestProperty("User-Agent","JuPlayWear/1.3");
                c.setRequestProperty("Accept-Encoding","identity");
                try(InputStream in=c.getInputStream()){
                    XmlPullParser x=Xml.newPullParser();
                    x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,false);
                    x.setInput(in,"UTF-8");
                    boolean inItem=false; String tag="", title="", enc="";
                    int ev=x.getEventType();
                    while(ev!=XmlPullParser.END_DOCUMENT && eps.size()<30){
                        if(ev==XmlPullParser.START_TAG){
                            tag=x.getName();
                            if("item".equals(tag)){ inItem=true; title=""; enc=""; }
                            else if(inItem && "enclosure".equals(tag)){
                                String u=x.getAttributeValue(null,"url");
                                if(u!=null) enc=u;
                            }
                        } else if(ev==XmlPullParser.TEXT && inItem && "title".equals(tag)){
                            title+=x.getText();
                        } else if(ev==XmlPullParser.END_TAG && "item".equals(x.getName())){
                            if(!enc.isEmpty() && !title.trim().isEmpty())
                                eps.add(new Song("pod"+Math.abs(enc.hashCode()),title.trim(),pod.title,enc));
                            inItem=false;
                        }
                        ev=x.next();
                    }
                }
            } catch(Exception ignored){}
            runOnUiThread(() -> {
                screen(); backTop(this::showPodcasts); label(pod.title,18,true);
                if(eps.isEmpty()) label("Episódios não carregaram. Tente outro podcast.",15,false);
                for(int i=0;i<eps.size();i++){
                    final int pos=i;
                    songRow(eps.get(i), v -> { queue=eps; idx=pos; saveRecentPodcast(eps.get(pos)); playCurrent(); });
                }
            });
        }).start();
    }
    void saveRecentPodcast(Song s){
        JSONArray a=savedArray("podRecentes"); JSONArray out=new JSONArray();
        try{
            JSONObject o=new JSONObject();
            o.put("id",s.id); o.put("title",s.title); o.put("artist",s.artist); o.put("url",s.url);
            out.put(o);
            for(int i=0;i<a.length() && out.length()<20;i++){
                JSONObject old=a.optJSONObject(i);
                if(old!=null && !s.id.equals(old.optString("id"))) out.put(old);
            }
            prefs.edit().putString("podRecentes",out.toString()).apply();
        }catch(Exception ignored){}
    }
    void showPodcastSaved(String key,String title){
        screen(); backTop(this::showPodcasts); label(title,20,true);
        List<Song> eps=savedSongs(key);
        if(eps.isEmpty()) label("Nada aqui ainda",15,false);
        for(int i=0;i<eps.size();i++){
            final int pos=i;
            songRow(eps.get(i), v -> { queue=eps; idx=pos; saveRecentPodcast(eps.get(pos)); playCurrent(); });
        }
    }

    void showPresets() {
        screen(); backTop(this::showHome);
        label("Gêneros e artistas", 20, true);
        muted("Toque e ouça agora",13);
        for (int i = 0; i < PRESETS.length; i += 2) {
            LinearLayout row=new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            for (int j = i; j < Math.min(i+2, PRESETS.length); j++) {
                final String[] p = PRESETS[j];
                Button b=new Button(this); b.setText(p[0]); b.setTextSize(14);
                b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD);
                b.setAllCaps(false); b.setMaxLines(2);
                b.setBackground(grad(coverColors(p[0]),22));
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(62),1f);
                lp.setMargins(dp(4),dp(4),dp(4),dp(4)); b.setLayoutParams(lp);
                b.setOnClickListener(v -> search(p[1]));
                row.addView(b);
            }
            root.addView(row);
        }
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
        screen(); backTop(this::showHome);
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
        screen(); backTop(this::showHome);
        label(q, 18, true);
        if (songs.isEmpty()) label("Nada encontrado", 15, false);
        else menuRow("▶","Tocar tudo",songs.size()+" músicas na fila",v -> { queue=songs; idx=0; playCurrent(); });
        for (int i = 0; i < songs.size(); i++) {
            final int pos = i;
            Song s = songs.get(i);
            songRow(s, v -> { queue = songs; idx = pos; playCurrent(); });
        }
    }

    // ---------- playlists (sem login: prontas + baixadas/favoritas) ----------
    void showPlaylists() {
        screen(); backTop(this::showHome);
        label("📃 Playlists", 20, true);
        menuRow("⬇","Minhas baixadas","Toca sem internet",v -> showSaved(false));
        menuRow("❤️","Minhas favoritas","Suas músicas do coração",v -> showSaved(true));
        menuRow("➕","Minha playlist","Músicas que você adicionou",v -> showSavedKey("minhaPlaylist","Minha playlist"));
        label("Playlists prontas", 16, true);
        muted("Toque, abre e toca a fila inteira",13);
        for (String[] preset : PRESETS) {
            final String[] pr = preset;
            menuRow("▶","Playlist de " + pr[0],"Pronta pra ouvir",v -> searchPlaylists(pr[1], pr[0]));
        }
    }
    void searchPlaylists(String q, String labelText) {
        screen(); backTop(this::showPlaylists); label("Buscando playlists…", 18, true); label(labelText, 14, false);
        new Thread(() -> {
            try {
                String url = INV + "/api/v1/search?q=" + URLEncoder.encode(q, "UTF-8") + "&type=playlist";
                JSONArray arr = new JSONArray(httpGet(url));
                List<String[]> pls = new ArrayList<>();
                for (int i = 0; i < arr.length() && pls.size() < 15; i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String pid = o.optString("playlistId");
                    if (pid.isEmpty()) continue;
                    pls.add(new String[]{pid, o.optString("title","Playlist"),
                        o.optString("author",""), String.valueOf(o.optInt("videoCount",0))});
                }
                runOnUiThread(() -> {
                    screen(); backTop(this::showPlaylists); label("Playlists de " + labelText, 18, true);
                    if (pls.isEmpty()) label("Nenhuma playlist encontrada", 15, false);
                    for (String[] pl : pls) {
                        final String[] item = pl;
                        String sub = (item[2].isEmpty() ? "" : item[2] + " • ")
                            + ("0".equals(item[3]) ? "toque pra abrir" : item[3] + " músicas");
                        menuRow("▶", item[1], sub, v -> openPlaylist(item[0], item[1]));
                    }
                });
            } catch (Exception ex) {
                runOnUiThread(() -> { toast("Sem internet ou servidor lento. Tente de novo."); showPlaylists(); });
            }
        }).start();
    }
    void openPlaylist(String pid, String title) {
        screen(); backTop(this::showPlaylists); label("Abrindo playlist…", 18, true); label(title, 14, false);
        new Thread(() -> {
            try {
                JSONObject o = new JSONObject(httpGet(INV + "/api/v1/playlists/" + pid));
                JSONArray vids = o.optJSONArray("videos");
                List<Song> songs = new ArrayList<>();
                if (vids != null) for (int i = 0; i < vids.length() && songs.size() < 50; i++) {
                    JSONObject v = vids.optJSONObject(i);
                    if (v == null) continue;
                    String id = v.optString("videoId");
                    if (id.isEmpty() || v.optBoolean("liveNow", false)) continue;
                    songs.add(new Song(id, v.optString("title","Sem título"), v.optString("author","")));
                }
                runOnUiThread(() -> {
                    if (songs.isEmpty()) { toast("Playlist vazia. Tente outra."); showPlaylists(); }
                    else { queue = songs; idx = 0; playCurrent(); }
                });
            } catch (Exception ex) {
                runOnUiThread(() -> { toast("Playlist não abriu. Tente outra."); showPlaylists(); });
            }
        }).start();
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
            o.put("id", s.id); o.put("title", s.title); o.put("artist", s.artist); o.put("url", s.url);
            a.put(o);
            prefs.edit().putString(key, a.toString()).apply();
        } catch (Exception ignored) {}
    }
    List<Song> savedSongs(String key) {
        List<Song> out = new ArrayList<>();
        JSONArray a = savedArray(key);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(new Song(o.optString("id"), o.optString("title"), o.optString("artist"), o.optString("url")));
        }
        return out;
    }
    File songFile(Song s){ return new File(getFilesDir(), s.id.replaceAll("[^A-Za-z0-9_-]", "_") + ".m4a"); }

    void showSaved(boolean fav) {
        screen(); backTop(this::showHome);
        label(fav ? "❤️ Favoritas" : "⬇ Baixadas", 20, true);
        List<Song> songs = savedSongs(fav ? "favs" : "downloads");
        if (!fav) songs.removeIf(s -> !songFile(s).exists());
        if (songs.isEmpty()) label(fav ? "Nenhuma favorita ainda" : "Nada baixado ainda", 15, false);
        for (int i = 0; i < songs.size(); i++) {
            final int pos = i;
            songRow(songs.get(i), v -> { queue = songs; idx = pos; playCurrent(); });
        }
    }

    // ---------- player (musica mora no PlayService: segundo plano de verdade) ----------
    String streamUrl(Song s, int host) {
        return HOSTS[host] + "/latest_version?id=" + s.id + "&itag=140&local=true";
    }
    void syncFromService() {
        if (!PlayService.queue.isEmpty()) { queue = PlayService.queue; idx = PlayService.idx; }
    }
    void sendService(String act) {
        Intent i = new Intent(this, PlayService.class).setAction(act);
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }
    void playCurrent() {
        if (idx < 0 || idx >= queue.size()) return;
        int n = queue.size();
        String[] ids = new String[n], titles = new String[n], artists = new String[n], urls = new String[n];
        for (int i = 0; i < n; i++) {
            ids[i] = queue.get(i).id; titles[i] = queue.get(i).title;
            artists[i] = queue.get(i).artist; urls[i] = queue.get(i).url;
        }
        Intent i = new Intent(this, PlayService.class).setAction(PlayService.ACT_PLAY_QUEUE)
            .putExtra("ids", ids).putExtra("titles", titles).putExtra("artists", artists)
            .putExtra("urls", urls)
            .putExtra("idx", idx);
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        showPlayer();
    }
    void setStatus(String s){ if (status != null) runOnUiThread(() -> status.setText(s)); }
    void updatePlayBtn(){
        if (playBtn != null) playBtn.setText(PlayService.wantPlay ? "⏸" : "▶");
    }
    void next(){ sendService(PlayService.ACT_NEXT); }
    void prev(){ sendService(PlayService.ACT_PREV); }

    // Volume do sistema (STREAM_MUSIC): vale pro alto-falante e pro fone conectado.
    int volumePercent() {
        if (audio == null) return 0;
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        return max <= 0 ? 0 : Math.round(cur * 100f / max);
    }
    void changeVolume(int direction) {
        if (audio == null) return;
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0);
        updateVolumeLabel();
    }
    void updateVolumeLabel() {
        if (volumeLabel != null) volumeLabel.setText("🔊 " + volumePercent() + "%");
    }
    Button volumeBtn(String text, int direction) {
        Button b = new Button(this);
        b.setText(text); b.setTextSize(18); b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{Color.parseColor("#7b2ff7"), Color.parseColor("#ff5e8a")});
        g.setCornerRadius(60);
        b.setBackground(g);
        int h = Math.round(36 * getResources().getDisplayMetrics().density);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, h, 1f);
        lp.setMargins(dp(4), dp(2), dp(4), dp(2));
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> changeVolume(direction));
        return b;
    }
    void addVolumeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.addView(volumeBtn("−", AudioManager.ADJUST_LOWER));
        volumeLabel = new TextView(this);
        volumeLabel.setTextSize(14); volumeLabel.setTextColor(Color.WHITE);
        volumeLabel.setTypeface(Typeface.DEFAULT_BOLD);
        volumeLabel.setGravity(Gravity.CENTER);
        volumeLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f));
        row.addView(volumeLabel);
        row.addView(volumeBtn("+", AudioManager.ADJUST_RAISE));
        root.addView(row);
        updateVolumeLabel();
    }

    Button circleBtn(String text,int sizeDp,boolean primary,View.OnClickListener l){
        Button b=new Button(this); b.setText(text);
        b.setTextSize(primary?22:17); b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setAllCaps(false);
        GradientDrawable g=primary
            ? grad(new int[]{Color.parseColor("#ff5e8a"),Color.parseColor("#ff9a3d")},999)
            : cardBg();
        g.setShape(GradientDrawable.OVAL); b.setBackground(g);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp));
        lp.setMargins(dp(4),dp(4),dp(4),dp(4)); b.setLayoutParams(lp);
        b.setOnClickListener(l); return b;
    }
    Button iconBtn(String text,int sizeDp,int sp,boolean active,View.OnClickListener l){
        Button b=new Button(this); b.setText(text); b.setTextSize(sp);
        b.setTextColor(active?Color.parseColor("#ff5e8a"):Color.WHITE);
        b.setAllCaps(false); b.setBackgroundColor(Color.TRANSPARENT);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp));
        lp.setMargins(dp(2),dp(2),dp(2),dp(2)); b.setLayoutParams(lp);
        b.setOnClickListener(l); return b;
    }
    String repeatLabel(){
        return PlayService.repeatMode==2?"uma":PlayService.repeatMode==1?"tudo":"desligado";
    }
    void showPlayer() {
        syncFromService();
        if (idx < 0 || idx >= queue.size()) { showHome(); return; }
        Song s = queue.get(idx);
        screen();
        // Player das fotos: hora no topo, titulo, anterior/play/proxima
        // grandes, aparelho/fila/adicionar abaixo. Fundo preto.
        root.setPadding(dp(10), dp(4), dp(10), dp(36));
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        topo.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        topo.addView(iconBtn("‹",36,22,false,v -> showHome()));
        clockView = new TextView(this);
        clockView.setText(clockNow()); clockView.setTextSize(13);
        clockView.setTextColor(Color.WHITE); clockView.setGravity(Gravity.CENTER);
        clockView.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        topo.addView(clockView);
        topo.addView(iconBtn("⋮",36,20,false,v -> showPlayerMenu()));
        root.addView(topo);
        coverView = null; // player das fotos: sem capa, titulo direto
        nowTitle = label(s.title, 15, true);
        nowTitle.setMaxLines(2); nowTitle.setEllipsize(TextUtils.TruncateAt.END);
        nowTitle.setPadding(dp(4), dp(1), dp(4), 0);
        String st = PlayService.status.isEmpty()
            ? (PlayService.isPlaying() ? "Tocando" : "Carregando…") : PlayService.status;
        nowMeta = muted((s.artist == null || s.artist.isEmpty() ? "" : s.artist + "  •  ") + st, 11);
        nowMeta.setMaxLines(1); nowMeta.setEllipsize(TextUtils.TruncateAt.END);
        nowMeta.setPadding(dp(4), 0, dp(4), dp(2));
        status = nowMeta;
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.addView(iconBtn("⏮",52,24,false,v -> prev()));
        playBtn = circleBtn(PlayService.wantPlay ? "⏸" : "▶", 64, true, v -> {
            if (PlayService.instance == null) playCurrent();
            else sendService(PlayService.ACT_TOGGLE);
        });
        controls.addView(playBtn);
        controls.addView(iconBtn("⏭",52,24,false,v -> next()));
        root.addView(controls);
        // Aparelho / fila / adicionar, como nas fotos.
        LinearLayout abaixo = new LinearLayout(this);
        abaixo.setOrientation(LinearLayout.HORIZONTAL);
        abaixo.setGravity(Gravity.CENTER);
        abaixo.addView(iconBtn("⌚",48,20,false,v -> showDevice()));
        abaixo.addView(iconBtn("☰",48,20,false,v -> showQueue()));
        boolean fav = isSaved(s.isPodcast()?"podFavs":"favs", s);
        abaixo.addView(iconBtn(fav?"✓":"⊕",48,22,fav,v -> { toggleFavorite(s); showPlayer(); }));
        root.addView(abaixo);
        // Volume e acoes extras na rolagem, sem apertar o player.
        addVolumeRow();
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL); actions.setGravity(Gravity.CENTER);
        if (s.isPodcast()) {
            actions.addView(circleBtn("⏪", 50, false, v -> sendService(PlayService.ACT_BACK15)));
            actions.addView(circleBtn("⏩", 50, false, v -> sendService(PlayService.ACT_FWD30)));
        } else {
            actions.addView(circleBtn(songFile(s).exists() ? "✓" : "⬇", 50, false, v -> download(s)));
        }
        actions.addView(circleBtn("⌂", 50, false, v -> showHome()));
        root.addView(actions);
        muted(s.isPodcast() ? "⏪ volta 15s • ⏩ avança 30s"
            : (songFile(s).exists() ? "✓ Baixada — toca offline" : "⬇ baixa pra ouvir offline"), 12);
    }
    void toggleShuffle(){
        PlayService.shuffle=!PlayService.shuffle;
        Intent it=new Intent(this,PlayService.class).setAction(PlayService.ACT_SHUFFLE)
            .putExtra("value",PlayService.shuffle);
        if(android.os.Build.VERSION.SDK_INT>=26) startForegroundService(it); else startService(it);
    }
    void cycleRepeat(){
        PlayService.repeatMode=(PlayService.repeatMode+1)%3;
        Intent it=new Intent(this,PlayService.class).setAction(PlayService.ACT_REPEAT)
            .putExtra("mode",PlayService.repeatMode);
        if(android.os.Build.VERSION.SDK_INT>=26) startForegroundService(it); else startService(it);
    }
    void showDevice(){
        screen(); backTop(this::showPlayer);
        label("⌚ Este relógio",18,true);
        muted("Tocando neste aparelho",12);
        label("Volume",15,true);
        addVolumeRow();
        muted("O volume vale pro alto-falante e pro fone conectado.",12);
    }
    void showQueue(){
        syncFromService();
        screen(); backTop(this::showPlayer);
        label("Fila",18,true);
        Song cur=PlayService.current();
        if(cur!=null) muted("Tocando "+cur.title,12);
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER);
        row.addView(iconBtn("🔀",52,20,PlayService.shuffle,
            v -> { toggleShuffle(); showQueue(); }));
        row.addView(iconBtn("🔁",52,20,PlayService.repeatMode!=0,
            v -> { cycleRepeat(); showQueue(); }));
        row.addView(iconBtn("⏱",52,20,PlayService.sleepEndsAt>System.currentTimeMillis(),
            v -> showTimer()));
        root.addView(row);
        muted("Aleatório "+(PlayService.shuffle?"ligado":"desligado")
            +"  •  Repetir "+repeatLabel(),12);
        if(queue.isEmpty()) label("Fila vazia",15,false);
        for(int i=0;i<queue.size();i++){
            final int pos=i;
            Song q=queue.get(i);
            songRow(q,v -> {
                Intent it=new Intent(this,PlayService.class)
                    .setAction(PlayService.ACT_JUMP).putExtra("idx",pos);
                if(android.os.Build.VERSION.SDK_INT>=26) startForegroundService(it);
                else startService(it);
                idx=pos; showPlayer();
            });
        }
    }
    void showTimer(){
        screen(); backTop(this::showQueue);
        label("⏱ Timer de sono",18,true);
        muted("Pausa a música sozinho",12);
        int[] mins={0,5,10,15,30,45,60};
        for(int m: mins){
            final int mm=m;
            btnDark(mm==0?"Desligado":mm+" minutos",v -> {
                Intent it=new Intent(this,PlayService.class)
                    .setAction(PlayService.ACT_TIMER).putExtra("minutes",mm);
                if(android.os.Build.VERSION.SDK_INT>=26) startForegroundService(it);
                else startService(it);
                PlayService.sleepEndsAt=mm==0?0:System.currentTimeMillis()+mm*60000L;
                toast(mm==0?"Timer desligado":"Timer: "+mm+" min ⏱");
                showQueue();
            });
        }
    }
    void showPlayerMenu(){
        syncFromService();
        if(idx<0||idx>=queue.size()){ showHome(); return; }
        Song s=queue.get(idx);
        screen(); backTop(this::showPlayer);
        label("⋮ Opções",18,true);
        muted(s.title,12);
        menuRow("❤️",isSaved(s.isPodcast()?"podFavs":"favs",s)?"Remover das favoritas":"Adicionar às favoritas",
            "Coração",v -> { toggleFavorite(s); showPlayer(); });
        menuRow("➕","Adicionar à playlist","Minha playlist",v -> { addToMyPlaylist(s); showPlayer(); });
        if(!s.isPodcast())
            menuRow("⬇",songFile(s).exists()?"Já baixada ✓":"Baixar","Ouvir offline",v -> download(s));
        menuRow("☰","Fila","Ver o que vem depois",v -> showQueue());
        menuRow("🔀","Aleatório: "+(PlayService.shuffle?"ligado":"desligado"),
            "Mistura a fila",v -> { toggleShuffle(); showPlayerMenu(); });
        menuRow("🔁","Repetir: "+repeatLabel(),
            "Desligado → tudo → uma",v -> { cycleRepeat(); showPlayerMenu(); });
        menuRow("⏱","Timer de sono","Pausa sozinho",v -> showTimer());
        menuRow("⌚","Aparelho e volume","Este relógio",v -> showDevice());
    }

    boolean isMp4(File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] head = new byte[8];
            return in.read(head) == 8 && head[4] == 'f' && head[5] == 't'
                && head[6] == 'y' && head[7] == 'p';
        } catch (Exception e) { return false; }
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
                    String type = c.getContentType();
                    if (type == null || !type.startsWith("audio/")) continue;
                    long expected = c.getContentLengthLong();
                    File tmp = new File(getFilesDir(),
                        s.id.replaceAll("[^A-Za-z0-9_-]", "_") + ".tmp");
                    long got = 0;
                    try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); got += n; }
                        out.getFD().sync();
                    }
                    // So vira "baixada" se veio inteira e e audio MP4
                    // (ftyp). Antes, download cortado >10KB era salvo e
                    // ficava baixada pra sempre sem tocar.
                    boolean complete = got > 100000 && (expected <= 0 || got == expected)
                        && isMp4(tmp);
                    if (complete && tmp.renameTo(songFile(s))) ok = true;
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

    // Botao/gesto voltar: volta pra home sem parar a musica.
    @Override public void onBackPressed() {
        if (!emHome) showHome(); else super.onBackPressed();
    }
    @Override protected void onResume() {
        super.onResume();
        ApkUpdater.checkAndPrompt(this,"https://jardeldasilvaesilva-maker.github.io/ju-play/version.json","wearApkVersionCode","https://jardeldasilvaesilva-maker.github.io/ju-play/Ju-Play-Wear.apk","Ju Play relógio");
        if (presenca != null) presenca.start();
        updateVolumeLabel();
        updatePlayBtn();
    }

    @Override protected void onPause() {
        if (presenca != null) presenca.stop();
        super.onPause();
    }

    @Override protected void onDestroy() {
        // Fechar a tela NAO para a musica: quem toca e o PlayService.
        // Para parar de verdade: botao Fechar na notificacao.
        if (PlayService.listener != null) PlayService.listener = null;
        super.onDestroy();
    }
}
