package io.github.jardeldasilvaesilva.juplay.wear;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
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
    static final String[] PIPED = {"https://pipedapi.ducks.party", "https://api.piped.private.coffee"};
    static final String[] HOSTS = {INV,
        "https://yt-comp1.chocolatemoo53.com/companion",
        "https://yt-comp2.chocolatemoo53.com/companion",
        "https://yt-comp3.chocolatemoo53.com/companion"};
    static final String[][] PRESETS = {
        {"Pagode", "pagode"}, {"Thiaguinho", "Thiaguinho"}, {"Jeito Moleque", "Jeito Moleque"},
        {"Jorge Aragão", "Jorge Aragão"}, {"Fundo de Quintal", "Fundo de Quintal"},
        {"Axé", "axé"}, {"Bell Marques", "Bell Marques"}, {"Sertanejo", "sertanejo"},
        {"Forró", "forró"}, {"MPB", "MPB"}, {"Rock", "rock brasileiro"}, {"Gospel", "gospel"}};

    static class Song { String id, title, artist, url="", artwork="", album="";
        Song(String i,String t,String a){id=i;title=t;artist=a;}
        Song(String i,String t,String a,String u){id=i;title=t;artist=a;url=u==null?"":u;}
        Song(String i,String t,String a,String u,String art,String alb){
            id=i;title=t;artist=a;url=u==null?"":u;artwork=art==null?"":art;album=alb==null?"":alb;}
        boolean isPodcast(){ return url!=null && !url.isEmpty(); }
        String artUrl(){
            if(artwork!=null && artwork.startsWith("http")) return artwork;
            if(!isPodcast() && id!=null && id.matches("[A-Za-z0-9_-]{6,}"))
                return "https://i.ytimg.com/vi/"+id+"/hqdefault.jpg";
            return "";
        } }

    LinearLayout root;
    TextView status, nowTitle, nowMeta, volumeLabel, coverView, clockView, progressTime;
    SeekBar progressBar; ImageView playerArt; String playerArtKey="";
    TextView lyricBody; List<Long> lyricTimes=new ArrayList<>(); List<String> lyricLines=new ArrayList<>();
    Button playBtn;
    AudioManager audio;
    List<Song> queue = new ArrayList<>();
    int idx = -1;
    SharedPreferences prefs;
    Presenca presenca;
    Sync sync;
    boolean emHome = true;
    long lastPlaylistSyncTry = 0;
    boolean playlistSyncRefresh = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("juplay_wear", MODE_PRIVATE);
        presenca = new Presenca(this);
        sync = new Sync(this);
        // Sincroniza em segundo plano, depois da abertura (so se pareado).
        if (sync.paired()) new android.os.Handler(android.os.Looper.getMainLooper())
            .postDelayed(() -> sync.syncNow(null), 4000);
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
                if (playerArt != null && !cur.id.equals(playerArtKey)) {
                    playerArtKey = cur.id; loadArt(playerArt, cur.artUrl());
                }
                updateProgress(); updateLyricLine();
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
        progressBar=null; progressTime=null; playerArt=null; playBtn=null; clockView=null; lyricBody=null;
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
        GradientDrawable g=grad(new int[]{Color.parseColor("#ff7a00"),Color.parseColor("#ff9a1e"),Color.parseColor("#ffb300")},999);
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
        b.setBackground(grad(new int[]{Color.parseColor("#ff7a00"),Color.parseColor("#ff9a1e"),Color.parseColor("#ffb300")},999));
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
    // Encarte real com cache no relogio; iniciais so enquanto carrega/falha.
    final java.util.Map<String,Bitmap> artCache=new java.util.HashMap<>();
    final java.util.Map<String,List<ImageView>> artLoading=new java.util.HashMap<>();
    void loadArt(ImageView iv,String url){
        if(iv==null) return;
        iv.setTag(url);
        if(url==null||url.isEmpty()){ iv.setImageDrawable(null); return; }
        Bitmap cached=artCache.get(url);
        if(cached!=null){ iv.setImageBitmap(cached); return; }
        synchronized(artLoading){
            List<ImageView> waiting=artLoading.get(url);
            if(waiting!=null){ waiting.add(iv); return; }
            List<ImageView> first=new ArrayList<>(); first.add(iv); artLoading.put(url,first);
        }
        new Thread(() -> {
            try{
                File dir=new File(getCacheDir(),"encartes"); dir.mkdirs();
                File f=new File(dir,Math.abs(url.hashCode())+".jpg");
                Bitmap bmp=null;
                if(f.exists()&&f.length()>1000) bmp=BitmapFactory.decodeFile(f.getAbsolutePath());
                if(bmp==null){
                    HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
                    c.setConnectTimeout(8000); c.setReadTimeout(12000);
                    c.setRequestProperty("User-Agent","JuPlayWear/1.6");
                    try(InputStream in=c.getInputStream()){
                        java.io.ByteArrayOutputStream bos=new java.io.ByteArrayOutputStream();
                        byte[] buf=new byte[16384]; int n;
                        while((n=in.read(buf))>0) bos.write(buf,0,n);
                        byte[] data=bos.toByteArray();
                        bmp=BitmapFactory.decodeByteArray(data,0,data.length);
                        if(bmp!=null) try(FileOutputStream out=new FileOutputStream(f)){out.write(data);}
                    }
                }
                if(bmp==null){ synchronized(artLoading){ artLoading.remove(url); } return; }
                // Relogio nao precisa imagem gigante: limita memoria.
                int max=320;
                if(bmp.getWidth()>max||bmp.getHeight()>max){
                    float k=Math.min((float)max/bmp.getWidth(),(float)max/bmp.getHeight());
                    bmp=Bitmap.createScaledBitmap(bmp,Math.max(1,Math.round(bmp.getWidth()*k)),
                        Math.max(1,Math.round(bmp.getHeight()*k)),true);
                }
                final Bitmap done=bmp;
                runOnUiThread(() -> {
                    artCache.put(url,done);
                    List<ImageView> waiting;
                    synchronized(artLoading){ waiting=artLoading.remove(url); }
                    if(waiting!=null) for(ImageView w: waiting)
                        if(url.equals(w.getTag())) w.setImageBitmap(done);
                });
            }catch(Exception ignored){
                synchronized(artLoading){ artLoading.remove(url); }
            }
        }).start();
    }
    FrameLayout artView(String title,String url,int sizeDp,boolean circle){
        FrameLayout box=new FrameLayout(this);
        TextView fallback=cover(title,sizeDp);
        fallback.setLayoutParams(new FrameLayout.LayoutParams(dp(sizeDp),dp(sizeDp)));
        box.addView(fallback);
        ImageView iv=new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setLayoutParams(new FrameLayout.LayoutParams(dp(sizeDp),dp(sizeDp)));
        iv.setClipToOutline(true);
        iv.setOutlineProvider(new android.view.ViewOutlineProvider(){
            @Override public void getOutline(View v,Outline o){
                if(circle) o.setOval(0,0,v.getWidth(),v.getHeight());
                else o.setRoundRect(0,0,v.getWidth(),v.getHeight(),dp(12));
            }});
        box.addView(iv);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp));
        lp.setMargins(0,dp(4),0,dp(4)); box.setLayoutParams(lp);
        loadArt(iv,url);
        return box;
    }
    // Linha artista/banda: foto/encarte redondo grande + nome grande.
    ImageView artistRow(String name,String sub,String art,View.OnClickListener l){ return artistRow(name,sub,art,true,l); }
    ImageView artistRow(String name,String sub,String art,boolean circle,View.OnClickListener l){
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(4),dp(5),dp(4),dp(5));
        row.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout artBox=artView(name,art,58,circle); row.addView(artBox);
        LinearLayout texts=new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(11),0,dp(4),0);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        TextView t=new TextView(this); t.setText(name); t.setTextSize(16);
        t.setTextColor(Color.WHITE); t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END); texts.addView(t);
        TextView st=new TextView(this); st.setText(sub); st.setTextSize(11);
        st.setTextColor(Color.parseColor("#a7a7a7")); texts.addView(st);
        row.addView(texts);
        TextView chev=new TextView(this); chev.setText("›"); chev.setTextSize(20);
        chev.setTextColor(Color.parseColor("#a7a7a7")); row.addView(chev);
        row.setOnClickListener(l); root.addView(row); return (ImageView)artBox.getChildAt(1);
    }
    // Cartao de musica: encarte quadrado arredondado, titulo, artista.
    void songRow(Song s, View.OnClickListener l){
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6),dp(7),dp(6),dp(7));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0,dp(5),0,dp(5)); row.setLayoutParams(lp);
        row.addView(artView(s.title,s.artUrl(),54,false));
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
        if ("favs".equals(key) || "minhaPlaylist".equals(key)) {
            Sync.touch(prefs, key);
            if (sync != null && sync.paired()) sync.syncNow(null);
        }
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
        label("Sua Biblioteca",20,true);
        List<Song> downs=savedSongs("downloads"); downs.removeIf(x -> !songFile(x).exists());
        List<Song> favs=savedSongs("favs");
        artistRow("Downloads",downs.size()+" baixadas • toca offline",
            downs.isEmpty()?"":downs.get(0).artUrl(),false,v -> showSaved(false));
        artistRow("Playlists","Prontas e a sua",
            favs.isEmpty()?"":favs.get(0).artUrl(),false,v -> showPlaylists());
        List<Song> pods=savedSongs("podRecentes");
        artistRow("Podcasts","Episódios",pods.isEmpty()?"":pods.get(0).artUrl(),false,v -> showPodcasts());
        String aart=prefs.getString("artistArt:"+PRESETS[1][0],"");
        ImageView aiv=artistRow("Artistas","Gêneros e artistas",aart,true,v -> showPresets());
        if(aart.isEmpty()) fetchArtistArt(PRESETS[1][0],aiv);
        artistRow("Favoritas",favs.size()+" músicas do coração",
            favs.isEmpty()?"":favs.get(0).artUrl(),false,v -> showSaved(true));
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
        if (PlayService.current() != null) {
            Song cur=PlayService.current();
            artistRow(cur.title,"Tocando agora • "+cur.artist,cur.artUrl(),false,v -> showPlayer());
        }
        label("Seus artistas favoritos", 15, true);
        for (int i = 1; i <= 4 && i < PRESETS.length; i++) {
            final String[] pr = PRESETS[i];
            String art=prefs.getString("artistArt:"+pr[0],"");
            ImageView iv=artistRow(pr[0], "Artista • toque e ouça", art, v -> search(pr[1]));
            if(art.isEmpty()) fetchArtistArt(pr[0],iv);
        }
        label("Playlists pra você", 15, true);
        menuRow("📃", "Playlists prontas", "Pagode, forró, sertanejo…", v -> showPlaylists());
        menuRow("⬇", "Baixadas", "Toca sem internet", v -> showSaved(false));
        menuRow("🎤", "Buscar por voz", "Fale o artista ou a música", v -> voiceSearch());
        menuRow("🎙️", "Podcasts", "Buscar e ouvir episódios", v -> showPodcasts());
        menuRow("📻", "Rádios ao vivo", "FC FM 96,5 e mais", v -> showRadios());
        muted("Criado por Jardel da Silva e Silva", 11);
    }

    void fetchArtistArt(String artist,boolean refreshHome){ fetchArtistArt(artist,(ImageView)null); }
    void fetchArtistArt(String artist,ImageView target){
        new Thread(() -> {
            String art="";
            try{ // Foto real do artista/banda (Deezer publico)
                String url="https://api.deezer.com/search/artist?q="+URLEncoder.encode(artist,"UTF-8")+"&limit=1";
                JSONArray arr=new JSONObject(httpGet(url)).optJSONArray("data");
                if(arr!=null&&arr.length()>0){
                    JSONObject o=arr.optJSONObject(0);
                    art=o.optString("picture_xl",o.optString("picture_big",o.optString("picture_medium","")));
                }
            }catch(Exception ignored){}
            if(art.isEmpty()) try{ // Reserva: encarte de album
                String url="https://itunes.apple.com/search?term="+URLEncoder.encode(artist,"UTF-8")
                    +"&media=music&entity=album&limit=1&country=BR";
                JSONArray arr=new JSONObject(httpGet(url)).optJSONArray("results");
                if(arr!=null&&arr.length()>0)
                    art=arr.optJSONObject(0).optString("artworkUrl100","").replace("100x100","320x320");
            }catch(Exception ignored){}
            if(!art.isEmpty()){
                prefs.edit().putString("artistArt:"+artist,art).apply();
                final String done=art;
                if(target!=null) runOnUiThread(() -> loadArt(target,done));
            }
        }).start();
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
                    pods.add(new Song(feed,o.optString("collectionName","Podcast"),o.optString("artistName",""),"",o.optString("artworkUrl600",o.optString("artworkUrl100","")),""));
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
                                eps.add(new Song("pod"+Math.abs(enc.hashCode()),title.trim(),pod.title,enc,pod.artwork,pod.title));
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
            o.put("id",s.id); o.put("title",s.title); o.put("artist",s.artist); o.put("url",s.url); o.put("artwork",s.artwork); o.put("album",s.album);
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
        for (String[] preset : PRESETS) {
            final String[] pr=preset;
            String art=prefs.getString("artistArt:"+pr[0],"");
            ImageView iv=artistRow(pr[0],"Toque e ouça",art,v -> search(pr[1]));
            if(art.isEmpty()) fetchArtistArt(pr[0],iv);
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
                List<Song> songs = new ArrayList<>();
                for (String base : PIPED) {
                    try {
                        JSONObject j = new JSONObject(httpGet(base + "/search?q=" + URLEncoder.encode(q, "UTF-8") + "&filter=music_songs"));
                        JSONArray items = j.optJSONArray("items");
                        if (items == null) continue;
                        for (int i = 0; i < items.length() && songs.size() < 20; i++) {
                            JSONObject o = items.getJSONObject(i);
                            String u = o.optString("url", "");
                            String id = u.contains("v=") ? u.split("v=")[1].split("&")[0] : "";
                            if (id.isEmpty()) continue;
                            songs.add(new Song(id, o.optString("title", "Sem título"), o.optString("uploaderName", ""), "",
                                "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg", ""));
                        }
                        if (!songs.isEmpty()) break;
                    } catch (Exception ignore) {}
                }
                if (songs.isEmpty()) {
                    String url = INV + "/api/v1/search?q=" + URLEncoder.encode(q, "UTF-8") + "&type=video";
                    JSONArray arr = new JSONArray(httpGet(url));
                    for (int i = 0; i < arr.length() && songs.size() < 20; i++) {
                        JSONObject o = arr.getJSONObject(i);
                        String id = o.optString("videoId");
                        if (id.isEmpty()) continue;
                        String art="";
                        JSONArray thumbs=o.optJSONArray("videoThumbnails");
                        if(thumbs!=null&&thumbs.length()>0) art=thumbs.optJSONObject(0).optString("url","");
                        songs.add(new Song(id, o.optString("title", "Sem título"), o.optString("author", ""),"",art,""));
                    }
                }
                runOnUiThread(() -> showResults(q, songs));
            } catch (Exception ex) {
                runOnUiThread(() -> { toast("Sem internet ou servidor lento. Tente de novo."); showHome(); });
            }
        }).start();
    }

    void showResults(String q, List<Song> songs) {
        screen(); backTop(this::showHome);
        String art=prefs.getString("artistArt:"+q,"");
        if(art.isEmpty()&&!songs.isEmpty()) art=songs.get(0).artUrl();
        FrameLayout coverBox=artView(q,art,76,true);
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(dp(76),dp(76));
        clp.gravity=Gravity.CENTER_HORIZONTAL; coverBox.setLayoutParams(clp); root.addView(coverBox);
        label(q, 18, true);
        if(!songs.isEmpty()){
            LinearLayout actions=new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL); actions.setGravity(Gravity.CENTER);
            actions.addView(circleBtn("▶",54,true,v -> { queue=songs; idx=0; playCurrent(); }));
            actions.addView(iconBtn("🔀",50,20,PlayService.shuffle,v -> {
                if(!PlayService.shuffle) toggleShuffle();
                queue=songs; idx=new java.util.Random().nextInt(songs.size()); playCurrent();
            }));
            root.addView(actions);
        }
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
        // Abrir Playlists sincroniza (celular pode ter subido depois) e
        // redesenha quando terminar; trava evita laco de redesenho.
        if (sync != null && sync.paired() && !playlistSyncRefresh
                && System.currentTimeMillis() - lastPlaylistSyncTry > 15000) {
            lastPlaylistSyncTry = System.currentTimeMillis();
            sync.syncNow((ok, msg) -> runOnUiThread(() -> {
                if (ok) { playlistSyncRefresh = true; showPlaylists(); playlistSyncRefresh = false; }
            }));
        }
        screen(); backTop(this::showHome);
        label("📃 Playlists", 20, true);
        List<Song> downs=savedSongs("downloads"); downs.removeIf(x -> !songFile(x).exists());
        List<Song> favs=savedSongs("favs"); List<Song> mine=savedSongs("minhaPlaylist");
        artistRow("Minhas baixadas",downs.size()+" músicas • offline",
            downs.isEmpty()?"":downs.get(0).artUrl(),false,v -> showSaved(false));
        artistRow("Minhas favoritas",favs.size()+" músicas",
            favs.isEmpty()?"":favs.get(0).artUrl(),false,v -> showSaved(true));
        artistRow("Minha playlist",mine.size()+" músicas que você adicionou",
            mine.isEmpty()?"":mine.get(0).artUrl(),false,v -> showSavedKey("minhaPlaylist","Minha playlist"));
        // Playlists sincronizadas do celular (so aparecem depois de parear)
        try {
            org.json.JSONArray synced = new org.json.JSONArray(prefs.getString("syncPlaylists", "[]"));
            for (int i = 0; i < synced.length(); i++) {
                org.json.JSONObject p = synced.optJSONObject(i);
                if (p == null || p.optBoolean("deleted", false)) continue;
                org.json.JSONArray songs = p.optJSONArray("songs");
                final String pid = p.optString("id"), pname = p.optString("name", "Playlist");
                final int count = songs == null ? 0 : songs.length();
                artistRow(pname, count + " músicas • do celular", "", false,
                    v -> showSyncedPlaylist(pid, pname));
            }
        } catch (Exception ignored) {}
        menuRow("⌚","Sincronizar celular",
            sync.paired() ? "Pareado • toque para sincronizar" : "Parear com o celular",
            v -> showSync());
        label("Playlists prontas", 16, true);
        muted("Toque, abre e toca a fila inteira",13);
        for (String[] preset : PRESETS) {
            final String[] pr = preset;
            String art=prefs.getString("artistArt:"+pr[0],"");
            ImageView iv=artistRow("Playlist de "+pr[0],"Pronta pra ouvir",art,false,
                v -> searchPlaylists(pr[1], pr[0]));
            if(art.isEmpty()) fetchArtistArt(pr[0],iv);
        }
    }
    // Playlist vinda do celular pela sincronizacao
    void showSyncedPlaylist(String pid, String pname) {
        screen(); backTop(this::showPlaylists); label(pname, 20, true);
        List<Song> songs = new ArrayList<>();
        try {
            org.json.JSONArray synced = new org.json.JSONArray(prefs.getString("syncPlaylists", "[]"));
            for (int i = 0; i < synced.length(); i++) {
                org.json.JSONObject p = synced.optJSONObject(i);
                if (p == null || !pid.equals(p.optString("id"))) continue;
                org.json.JSONArray arr = p.optJSONArray("songs");
                if (arr != null) for (int j = 0; j < arr.length(); j++) {
                    org.json.JSONObject o = arr.optJSONObject(j);
                    if (o != null) songs.add(new Song(o.optString("id"), o.optString("title"),
                        o.optString("artist"), "", o.optString("thumbnail"), ""));
                }
            }
        } catch (Exception ignored) {}
        if (songs.isEmpty()) label("Nada aqui ainda", 15, false);
        else menuRow("▶","Tocar tudo",songs.size()+" músicas na fila",
            v -> { queue = songs; idx = 0; playCurrent(); });
        for (int i = 0; i < songs.size(); i++) {
            final int pos = i;
            songRow(songs.get(i), v -> { queue = songs; idx = pos; playCurrent(); });
        }
    }
    // Pareamento pessoal celular <-> relogio (codigo gerado no celular)
    void showSync() {
        screen(); backTop(this::showPlaylists);
        label("⌚ Sincronizar celular", 19, true);
        if (!sync.paired()) {
            muted("No celular: Playlists → Sincronizar meu relógio → Gerar código. Digite o código aqui:", 13);
            final EditText e = new EditText(this);
            e.setHint("JU-XXXXXX"); e.setTextSize(18); e.setGravity(Gravity.CENTER);
            e.setTextColor(Color.WHITE); e.setHintTextColor(Color.parseColor("#777777"));
            e.setBackground(cardBg()); e.setPadding(dp(12), dp(12), dp(12), dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(58));
            lp.setMargins(0, dp(8), 0, dp(8)); e.setLayoutParams(lp); root.addView(e);
            btn("Parear", v -> {
                toast("Pareando…");
                sync.pair(e.getText().toString(), (ok, msg) -> runOnUiThread(() -> {
                    toast(msg); if (ok) showPlaylists();
                }));
            });
        } else {
            long last = sync.lastSync();
            muted(last > 0 ? "Pareado ✓ Última sincronização: "
                + new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.getDefault())
                    .format(new java.util.Date(last))
                : "Pareado ✓", 13);
            muted("Playlists e favoritas iguais nos dois. Baixadas ficam em cada aparelho.", 12);
            btn("Sincronizar agora", v -> {
                toast("Sincronizando…");
                sync.syncNow((ok, msg) -> runOnUiThread(() -> { toast(msg); showSync(); }));
            });
            btnDark("Desparear", v -> { sync.unpair(); toast("Despareado"); showSync(); });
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
                    String art=o.optString("playlistThumbnail","");
                    JSONArray thumbs=o.optJSONArray("videos");
                    if(art.isEmpty()&&thumbs!=null&&thumbs.length()>0)
                        art="https://i.ytimg.com/vi/"+thumbs.optJSONObject(0).optString("videoId")+"/hqdefault.jpg";
                    pls.add(new String[]{pid, o.optString("title","Playlist"),
                        o.optString("author",""), String.valueOf(o.optInt("videoCount",0)), art});
                }
                runOnUiThread(() -> {
                    screen(); backTop(this::showPlaylists); label("Playlists de " + labelText, 18, true);
                    if (pls.isEmpty()) label("Nenhuma playlist encontrada", 15, false);
                    for (String[] pl : pls) {
                        final String[] item = pl;
                        String sub = (item[2].isEmpty() ? "" : item[2] + " • ")
                            + ("0".equals(item[3]) ? "toque pra abrir" : item[3] + " músicas");
                        artistRow(item[1], sub, item.length>4?item[4]:"", false, v -> openPlaylist(item[0], item[1], item.length>4?item[4]:""));
                    }
                });
            } catch (Exception ex) {
                runOnUiThread(() -> { toast("Sem internet ou servidor lento. Tente de novo."); showPlaylists(); });
            }
        }).start();
    }
    void openPlaylist(String pid, String title, String art) {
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
                    songs.add(new Song(id, v.optString("title","Sem título"), v.optString("author",""),"","",""));
                }
                runOnUiThread(() -> {
                    if (songs.isEmpty()) { toast("Playlist vazia. Tente outra."); showPlaylists(); }
                    else showPlaylistDetail(title,art,songs);
                });
            } catch (Exception ex) {
                runOnUiThread(() -> { toast("Playlist não abriu. Tente outra."); showPlaylists(); });
            }
        }).start();
    }

    void showPlaylistDetail(String title,String art,List<Song> songs){
        screen(); backTop(this::showPlaylists);
        root.setPadding(dp(12),dp(8),dp(12),dp(40));
        String coverArt=(art==null||art.isEmpty())&&!songs.isEmpty()?songs.get(0).artUrl():art;
        FrameLayout coverBox=artView(title,coverArt,92,false);
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(dp(92),dp(92));
        clp.gravity=Gravity.CENTER_HORIZONTAL; coverBox.setLayoutParams(clp); root.addView(coverBox);
        TextView t=label(title,17,true); t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
        muted(songs.size()+" músicas • Playlist",12);
        LinearLayout actions=new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL); actions.setGravity(Gravity.CENTER);
        actions.addView(circleBtn("▶",58,true,v -> { queue=songs; idx=0; playCurrent(); }));
        actions.addView(iconBtn("🔀",52,20,PlayService.shuffle,v -> {
            if(!PlayService.shuffle) toggleShuffle();
            queue=songs; idx=new java.util.Random().nextInt(songs.size()); playCurrent();
        }));
        root.addView(actions);
        for(int i=0;i<songs.size();i++){
            final int pos=i;
            songRow(songs.get(i),v -> { queue=songs; idx=pos; playCurrent(); });
        }
    }
    String cleanTrack(String title){
        if(title==null) return "";
        return title.replaceAll("(?i)\\(.*?(official|video|audio|ao vivo|live).*?\\)","")
            .replaceAll("(?i)\\[.*?(official|video|audio).*?\\]","")
            .replaceAll("(?i)\\s*-\\s*(official.*|video.*|audio.*)$","").trim();
    }
    void fetchAlbum(Song s){
        if(s.isPodcast()||(s.album!=null&&!s.album.isEmpty())) return;
        new Thread(() -> {
            try{
                String q=((s.artist==null?"":s.artist)+" "+cleanTrack(s.title)).trim();
                String url="https://itunes.apple.com/search?term="+URLEncoder.encode(q,"UTF-8")
                    +"&media=music&entity=song&limit=1&country=BR";
                JSONArray arr=new JSONObject(httpGet(url)).optJSONArray("results");
                if(arr!=null&&arr.length()>0){
                    JSONObject o=arr.optJSONObject(0);
                    s.album=o.optString("collectionName","");
                    String art=o.optString("artworkUrl100","").replace("100x100","320x320");
                    if(!art.isEmpty()) s.artwork=art;
                    runOnUiThread(() -> {
                        Song cur=PlayService.current();
                        if(cur!=null&&cur.id.equals(s.id)&&nowMeta!=null){
                            nowMeta.setText((s.artist==null||s.artist.isEmpty()?"":s.artist+"  •  ")
                                +(s.album.isEmpty()?"":s.album+"  •  ")+PlayService.status);
                            if(playerArt!=null) loadArt(playerArt,s.artUrl());
                        }
                    });
                }
            }catch(Exception ignored){}
        }).start();
    }
    void updateLyricLine(){
        if(lyricBody==null||lyricTimes.isEmpty()) return;
        long pos=PlayService.position(); int cur=-1;
        for(int i=0;i<lyricTimes.size();i++) if(pos>=lyricTimes.get(i)) cur=i; else break;
        StringBuilder b=new StringBuilder();
        for(int i=0;i<lyricLines.size();i++)
            b.append(i==cur?"▶ ":"").append(lyricLines.get(i)).append("\n");
        String txt=b.toString();
        if(!txt.equals(lyricBody.getText().toString())) lyricBody.setText(txt);
    }
    void showLyrics(){
        syncFromService();
        if(idx<0||idx>=queue.size()){ showHome(); return; }
        Song s=queue.get(idx);
        screen(); backTop(this::showPlayer);
        FrameLayout coverBox=artView(s.title,s.artUrl(),64,false);
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(dp(64),dp(64));
        clp.gravity=Gravity.CENTER_HORIZONTAL; coverBox.setLayoutParams(clp); root.addView(coverBox);
        label("Letra",19,true); muted(cleanTrack(s.title)+" • "+s.artist,12);
        lyricBody=label("Buscando letra…",14,false);
        lyricBody.setGravity(Gravity.LEFT);
        lyricTimes=new ArrayList<>(); lyricLines=new ArrayList<>();
        new Thread(() -> {
            String plain="", synced="";
            try{
                String url="https://lrclib.net/api/get?artist_name="
                    +URLEncoder.encode(s.artist==null?"":s.artist,"UTF-8")
                    +"&track_name="+URLEncoder.encode(cleanTrack(s.title),"UTF-8");
                JSONObject o=new JSONObject(httpGet(url));
                plain=o.optString("plainLyrics",""); synced=o.optString("syncedLyrics","");
            }catch(Exception ignored){}
            final String donePlain=plain.trim(), doneSynced=synced.trim();
            runOnUiThread(() -> {
                if(lyricBody==null) return;
                if(!doneSynced.isEmpty()){
                    java.util.regex.Matcher m=java.util.regex.Pattern
                        .compile("(?m)^\\[(\\d+):(\\d+(?:\\.\\d+)?)\\]\\s*(.*)$").matcher(doneSynced);
                    while(m.find()){
                        long t=Long.parseLong(m.group(1))*60000L
                            +(long)(Double.parseDouble(m.group(2))*1000);
                        String line=m.group(3).trim();
                        if(!line.isEmpty()){ lyricTimes.add(t); lyricLines.add(line); }
                    }
                    if(!lyricLines.isEmpty()){ updateLyricLine(); return; }
                }
                lyricBody.setText(donePlain.isEmpty()
                    ? "Letra não encontrada pra essa música." : donePlain);
            });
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
            o.put("id", s.id); o.put("title", s.title); o.put("artist", s.artist); o.put("url", s.url); o.put("artwork", s.artwork); o.put("album", s.album);
            a.put(o);
            prefs.edit().putString(key, a.toString()).apply();
            if ("favs".equals(key) || "minhaPlaylist".equals(key)) {
                Sync.touch(prefs, key);
                if (sync != null && sync.paired()) sync.syncNow(null);
            }
        } catch (Exception ignored) {}
    }
    List<Song> savedSongs(String key) {
        List<Song> out = new ArrayList<>();
        JSONArray a = savedArray(key);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(new Song(o.optString("id"), o.optString("title"), o.optString("artist"), o.optString("url"), o.optString("artwork"), o.optString("album")));
        }
        return out;
    }
    File songFile(Song s){ return new File(getFilesDir(), s.id.replaceAll("[^A-Za-z0-9_-]", "_") + ".m4a"); }

    void showSaved(boolean fav) {
        screen(); backTop(this::showHome);
        List<Song> songs = savedSongs(fav ? "favs" : "downloads");
        if (!fav) songs.removeIf(s -> !songFile(s).exists());
        if(!songs.isEmpty()){
            FrameLayout coverBox=artView(fav?"Favoritas":"Baixadas",songs.get(0).artUrl(),84,false);
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(dp(84),dp(84));
            clp.gravity=Gravity.CENTER_HORIZONTAL; coverBox.setLayoutParams(clp); root.addView(coverBox);
        }
        label(fav ? "❤️ Favoritas" : "⬇ Baixadas", 20, true);
        if(!songs.isEmpty()){
            muted(songs.size()+" músicas",12);
            LinearLayout actions=new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL); actions.setGravity(Gravity.CENTER);
            actions.addView(circleBtn("▶",54,true,v -> { queue=songs; idx=0; playCurrent(); }));
            actions.addView(iconBtn("🔀",50,20,PlayService.shuffle,v -> {
                if(!PlayService.shuffle) toggleShuffle();
                queue=songs; idx=new java.util.Random().nextInt(songs.size()); playCurrent();
            }));
            root.addView(actions);
        }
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
        String[] ids = new String[n], titles = new String[n], artists = new String[n], urls = new String[n], arts = new String[n], albums = new String[n];
        for (int i = 0; i < n; i++) {
            ids[i] = queue.get(i).id; titles[i] = queue.get(i).title;
            artists[i] = queue.get(i).artist; urls[i] = queue.get(i).url; arts[i]=queue.get(i).artwork; albums[i]=queue.get(i).album;
        }
        Intent i = new Intent(this, PlayService.class).setAction(PlayService.ACT_PLAY_QUEUE)
            .putExtra("ids", ids).putExtra("titles", titles).putExtra("artists", artists)
            .putExtra("urls", urls).putExtra("arts",arts).putExtra("albums",albums)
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
            ? grad(new int[]{Color.parseColor("#ff7a00"),Color.parseColor("#ffb300")},999)
            : cardBg();
        g.setShape(GradientDrawable.OVAL); b.setBackground(g);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp));
        lp.setMargins(dp(4),dp(4),dp(4),dp(4)); b.setLayoutParams(lp);
        b.setOnClickListener(l); return b;
    }
    Button iconBtn(String text,int sizeDp,int sp,boolean active,View.OnClickListener l){
        Button b=new Button(this); b.setText(text); b.setTextSize(sp);
        b.setTextColor(active?Color.parseColor("#ff9a1e"):Color.WHITE);
        b.setAllCaps(false); b.setBackgroundColor(Color.TRANSPARENT);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp));
        lp.setMargins(dp(2),dp(2),dp(2),dp(2)); b.setLayoutParams(lp);
        b.setOnClickListener(l); return b;
    }
    String repeatLabel(){
        return PlayService.repeatMode==2?"uma":PlayService.repeatMode==1?"tudo":"desligado";
    }
    String fmtTime(long ms){
        if(ms<0) ms=0; long sec=ms/1000;
        return String.format(java.util.Locale.getDefault(),"%d:%02d",sec/60,sec%60);
    }
    void updateProgress(){
        if(progressBar==null) return;
        long pos=PlayService.position(), dur=PlayService.duration();
        if(dur>0){ progressBar.setMax((int)Math.min(dur,Integer.MAX_VALUE));
            progressBar.setProgress((int)Math.min(pos,Integer.MAX_VALUE)); }
        if(progressTime!=null) progressTime.setText(fmtTime(pos)+"  /  "+(dur>0?fmtTime(dur):"--:--"));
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
        coverView = null;
        LinearLayout cab=new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL); cab.setGravity(Gravity.CENTER_VERTICAL);
        cab.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout artBox=artView(s.title,s.artUrl(),52,false);
        playerArt=(ImageView)artBox.getChildAt(1); playerArtKey=s.id;
        cab.addView(artBox);
        LinearLayout texts=new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(8),0,dp(2),0);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        LinearLayout rootSave=root; root=texts;
        nowTitle = label(s.title, 15, true);
        nowTitle.setGravity(Gravity.LEFT); nowTitle.setMaxLines(2);
        nowTitle.setEllipsize(TextUtils.TruncateAt.END); nowTitle.setPadding(0,0,0,0);
        String st = PlayService.status.isEmpty()
            ? (PlayService.isPlaying() ? "Tocando" : "Carregando…") : PlayService.status;
        nowMeta = muted((s.artist == null || s.artist.isEmpty() ? "" : s.artist + "  •  ")
            +(s.album==null||s.album.isEmpty()?"":s.album+"  •  ") + st, 11);
        nowMeta.setGravity(Gravity.LEFT); nowMeta.setMaxLines(2);
        nowMeta.setEllipsize(TextUtils.TruncateAt.END); nowMeta.setPadding(0,0,0,0);
        root=rootSave; cab.addView(texts); root.addView(cab);
        status = nowMeta;
        fetchAlbum(s);
        progressBar=new SeekBar(this);
        progressBar.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,dp(28)));
        progressBar.setPadding(dp(8),0,dp(8),0);
        progressBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int v,boolean user){}
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){
                Intent it=new Intent(MainActivity.this,PlayService.class)
                    .setAction(PlayService.ACT_SEEK).putExtra("pos",(long)b.getProgress());
                if(android.os.Build.VERSION.SDK_INT>=26) startForegroundService(it); else startService(it);
            }});
        root.addView(progressBar);
        progressTime=muted("0:00  /  --:--",11);
        progressTime.setPadding(0,0,0,0); updateProgress();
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
        if(!s.isPodcast()) menuRow("🎵","Letra","Letra da música",v -> showLyrics());
        if(s.album!=null&&!s.album.isEmpty())
            artistRow(s.album,"Álbum • toque e ouça",s.artUrl(),false,
                v -> search((s.artist==null?"":s.artist+" ")+s.album));
        if(s.artist!=null&&!s.artist.isEmpty()){
            String aart=prefs.getString("artistArt:"+s.artist,"");
            ImageView iv=artistRow(s.artist,"Mais deste artista",aart,v -> search(s.artist));
            if(aart.isEmpty()) fetchArtistArt(s.artist,iv);
        }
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
        label("🎧 Onde ouvir",18,true);
        boolean fone=false; String foneNome="";
        try{
            android.media.AudioDeviceInfo[] devs=audio.getDevices(
                android.media.AudioManager.GET_DEVICES_OUTPUTS);
            for(android.media.AudioDeviceInfo d: devs){
                int t=d.getType();
                if(t==android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        ||t==android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                        ||t==android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        ||t==android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET){
                    fone=true;
                    CharSequence n=d.getProductName();
                    if(n!=null&&n.length()>0) foneNome=n.toString();
                }
            }
        }catch(Exception ignored){}
        label(fone?("🎧 Fone conectado"+(foneNome.isEmpty()?"":" • "+foneNome))
                  :"⌚ Alto-falante do relógio",15,true);
        muted(fone?"O som está saindo no fone.":"Sem fone: o som sai no relógio.",12);
        btnDark("🔵 Bluetooth (conectar fone)",v -> {
            try{ startActivity(new android.content.Intent(
                android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); }
            catch(Exception e){ toast("Abra Ajustes > Bluetooth no relógio"); }
        });
        label("Volume",15,true);
        addVolumeRow();
        muted("O volume vale pro alto-falante e pro fone conectado.",12);
    }
    // Escolher destino ao guardar a musica (favoritas ou minha playlist)
    void showDestino(Song s){
        screen(); backTop(this::showPlayerMenu);
        label("➕ Adicionar onde?",18,true);
        muted(s.title,12);
        menuRow("❤️","Favoritas","Músicas do coração",v -> {
            if(!isSaved("favs",s)) saveSong("favs",s);
            toast("Nas favoritas ❤️"); showPlayer(); });
        menuRow("📃","Minha playlist","Sua lista no relógio",v -> {
            addToMyPlaylist(s); showPlayer(); });
        // Playlists sincronizadas do celular tambem recebem musica daqui
        try {
            org.json.JSONArray synced = new org.json.JSONArray(prefs.getString("syncPlaylists", "[]"));
            for (int i = 0; i < synced.length(); i++) {
                org.json.JSONObject p = synced.optJSONObject(i);
                if (p == null || p.optBoolean("deleted", false)) continue;
                final String pid = p.optString("id"), pname = p.optString("name", "Playlist");
                menuRow("🎵", pname, "Do celular", v -> {
                    addToSyncedPlaylist(pid, s);
                    toast("Salva em " + pname); showPlayer();
                });
            }
        } catch (Exception ignored) {}
    }
    void addToSyncedPlaylist(String pid, Song s) {
        try {
            org.json.JSONArray synced = new org.json.JSONArray(prefs.getString("syncPlaylists", "[]"));
            for (int i = 0; i < synced.length(); i++) {
                org.json.JSONObject p = synced.optJSONObject(i);
                if (p == null || !pid.equals(p.optString("id"))) continue;
                org.json.JSONArray songs = p.optJSONArray("songs");
                if (songs == null) { songs = new org.json.JSONArray(); p.put("songs", songs); }
                for (int j = 0; j < songs.length(); j++)
                    if (s.id.equals(songs.optJSONObject(j).optString("id"))) return;
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", s.id); o.put("title", s.title); o.put("artist", s.artist);
                o.put("thumbnail", s.artwork);
                songs.put(o);
                p.put("updatedAt", System.currentTimeMillis());
                prefs.edit().putString("syncPlaylists", synced.toString()).apply();
                Sync.touch(prefs, pid);
                if (sync != null && sync.paired()) sync.syncNow(null);
                return;
            }
        } catch (Exception ignored) {}
    }
    // ---------- RADIOS no relogio (FC FM + busca, reconecta sozinha) ----------
    Song radioSong(String name,String url,String sub){
        return new Song("radio:"+url.hashCode(),name,sub,url,"","");
    }
    void playRadio(Song r){
        queue=new ArrayList<>(); queue.add(r); idx=0; playCurrent();
    }
    void showRadios(){
        screen(); backTop(this::showHome);
        label("📻 Rádios ao vivo",20,true);
        menuRow("📻","Rádio FC FM 96,5","Codó/MA • ao vivo",v -> playRadio(
            radioSong("Rádio FC FM 96,5","https://9956.brasilstream.com.br/stream","Codó/MA • AO VIVO")));
        label("Buscar rádio",15,true);
        final EditText e=new EditText(this);
        e.setHint("Nome ou cidade"); e.setTextSize(16); e.setTextColor(Color.WHITE);
        e.setHintTextColor(Color.parseColor("#a7a7a7"));
        e.setBackground(cardBg()); e.setPadding(dp(16),dp(10),dp(16),dp(10));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,dp(56));
        lp.setMargins(0,dp(6),0,dp(6)); e.setLayoutParams(lp); root.addView(e);
        btn("Buscar rádio",v -> { String q=e.getText().toString().trim();
            if(!q.isEmpty()) searchRadios(q); });
        String[] sug={"Codó","Maranhão","forró","sertanejo","gospel","pagode"};
        for(String q: sug){ final String qq=q;
            btnDark(q,v -> searchRadios(qq)); }
    }
    void searchRadios(String q){
        screen(); backTop(this::showRadios);
        label("Buscando rádios…",18,true); muted(q,13);
        new Thread(() -> {
            List<Song> out=new ArrayList<>();
            try{
                String url="https://de1.api.radio-browser.info/json/stations/search?name="
                    +URLEncoder.encode(q,"UTF-8")
                    +"&country=Brazil&hidebroken=true&order=clickcount&reverse=true&limit=20";
                JSONArray arr=new JSONArray(httpGet(url));
                for(int i=0;i<arr.length();i++){
                    JSONObject o=arr.getJSONObject(i);
                    String stream=o.optString("url_resolved",o.optString("url",""));
                    if(stream.isEmpty()||!stream.startsWith("http")) continue;
                    String sub=o.optString("state","");
                    String tags=o.optString("tags","");
                    if(!tags.isEmpty()) sub=(sub.isEmpty()?"":sub+" • ")+tags.split(",")[0];
                    out.add(radioSong(o.optString("name","Rádio"),stream,
                        (sub.isEmpty()?"AO VIVO":sub+" • AO VIVO")));
                }
            }catch(Exception ignored){}
            runOnUiThread(() -> {
                screen(); backTop(this::showRadios);
                label("📻 Rádios",20,true); muted(q,13);
                if(out.isEmpty()) label("Nenhuma rádio encontrada",15,false);
                for(Song r: out){
                    final Song rr=r;
                    menuRow("📻",rr.title,rr.artist,v -> playRadio(rr));
                }
            });
        }).start();
    }
    void showQueue(){
        syncFromService();
        screen(); backTop(this::showPlayer);
        label("Fila",18,true);
        Song cur=PlayService.current();
        if(cur!=null) artistRow(cur.title,"Tocando agora • "+cur.artist,cur.artUrl(),v -> showPlayer());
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
        menuRow("➕","Adicionar à playlist","Escolher destino",v -> showDestino(s));
        if(!s.isPodcast())
            menuRow("⬇",songFile(s).exists()?"Já baixada ✓":"Baixar","Ouvir offline",v -> download(s));
        menuRow("☰","Fila","Ver o que vem depois",v -> showQueue());
        if(!s.isPodcast()) menuRow("🎵","Letra","Letra da música",v -> showLyrics());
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
