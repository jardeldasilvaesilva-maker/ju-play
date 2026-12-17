package io.github.jardeldasilvaesilva.juradios.wear;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Ju Radios by Jardel - radios ao vivo no Galaxy Watch (Wear OS).
 * Estilo RadioNet: lista por genero/cidade, buscar, favoritas, recentes.
 * Diretorio publico Radio Browser (de1.api.radio-browser.info),
 * sem login. Tocar delega pro RadioService (segundo plano de verdade).
 */
public class MainActivity extends Activity {
    static class Station {
        String name, meta, url, tags = "";
        // Streams reserva da mesma radio, pro servico rodar se um cair.
        List<String> alts = new ArrayList<>();
        Station(String n, String m, String u) { name = n; meta = m; url = u; }
    }

    void addAlt(Station st, String u) {
        if (u != null && !u.isEmpty() && !u.equals(st.url)
                && !st.alts.contains(u) && st.alts.size() < 4) {
            st.alts.add(u);
        }
    }

    // Mesma radio repetida no diretorio vira um card so, e os outros
    // enderecos dela viram stream reserva em vez de duplicar a lista.
    void addStationMerged(List<Station> out, Station st) {
        for (Station e : out) {
            if (norm(e.name).equals(norm(st.name))
                    && norm(e.meta).equals(norm(st.meta))) {
                addAlt(e, st.url);
                for (String u : st.alts) addAlt(e, u);
                return;
            }
        }
        out.add(st);
    }

    // Diretorio publico verificado em 16/12/2026.
    static final String API = "https://de1.api.radio-browser.info/json";
    // Lista inicial: streams publicos conferidos no diretorio na mesma data.
    // Se um stream cair, a busca pelo diretorio traz o endereco atual.
    // FC FM de Codó/MA: stream publico conferido ao vivo em 17/12/2026
    // (Tudo Radio/OnlineRadioBox/Radio Online Brasil, HTTPS AAC 128 kbps).
    // Nao esta no Radio Browser: entra em MA/Codó e na busca, sem destaque
    // fixo (destaque e conforme quem usa: perto de voce/favoritas/recentes).
    static final String[] FCFM = {"Rádio FC FM 96.5", "Codó/MA",
        "https://9956.brasilstream.com.br/stream"};
    static final String[][] INICIAIS = {
        {"Rádio Jovem Pan 100.9 FM", "São Paulo/SP • notícias e esporte", "https://stream.zeno.fm/c45wbq2us3buv"},
        {"Rádio Mix 106.3 FM", "São Paulo/SP • pop", "https://playerservices.streamtheworld.com/api/livestream-redirect/MIXFM_SAOPAULOAAC.aac"},
    };
    static final String[][] ESTADOS = {
        {"AC","Acre"},{"AL","Alagoas"},{"AP","Amapá"},{"AM","Amazonas"},{"BA","Bahia"},
        {"CE","Ceará"},{"DF","Distrito Federal"},{"ES","Espírito Santo"},{"GO","Goiás"},
        {"MA","Maranhão"},{"MT","Mato Grosso"},{"MS","Mato Grosso do Sul"},{"MG","Minas Gerais"},
        {"PA","Pará"},{"PB","Paraíba"},{"PR","Paraná"},{"PE","Pernambuco"},{"PI","Piauí"},
        {"RJ","Rio de Janeiro"},{"RN","Rio Grande do Norte"},{"RS","Rio Grande do Sul"},
        {"RO","Rondônia"},{"RR","Roraima"},{"SC","Santa Catarina"},{"SP","São Paulo"},
        {"SE","Sergipe"},{"TO","Tocantins"},
    };
    static final String[] NAO_CIDADE = {"pop","rock","news","music","musica","radio","fm","am",
        "brasil","brazil","portuguese","portugues","sertanejo","pagode","forro","gospel","mpb",
        "axe","samba","jazz","talk","sport","esporte","noticias","entertainment","journalism",
        "chr","youth","adult","hits","top","live","online","web","ecletica","comunitaria",
        "public","variedades","variety","dance","eletronica","country","romantica","classicos",
        "oldies","flashback"};
    static final String[][] GENEROS = {
        {"Sertanejo", "sertanejo"}, {"Pagode", "pagode"}, {"Forró", "forro"},
        {"Gospel", "gospel"}, {"Pop", "pop"}, {"Rock", "rock"},
        {"Notícias", "news"}, {"MPB", "mpb"}, {"Axé", "axe"}, {"Samba", "samba"},
    };

    LinearLayout root;
    AudioManager audio;
    TextView volumeLabel, statusLabel, playBtn;
    Station atual;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        audio = getSystemService(AudioManager.class);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        RadioService.listener = s -> runOnUiThread(this::refreshPlayer);
        home();
        ApkUpdater.checkAndPrompt(this,"https://jardeldasilvaesilva-maker.github.io/ju-play/version.json","radioWearApkVersionCode","https://jardeldasilvaesilva-maker.github.io/ju-play/Ju-Radios-Wear.apk","Ju Radios relogio");
    }

    @Override protected void onResume() {
        super.onResume();
        RadioService.listener = s -> runOnUiThread(this::refreshPlayer);
        refreshPlayer();
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    GradientDrawable grad(int[] colors, int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors);
        g.setCornerRadius(dp(radius));
        return g;
    }
    GradientDrawable cardBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor("#241239"));
        g.setCornerRadius(dp(22));
        g.setStroke(dp(1), Color.parseColor("#4a2a7a"));
        return g;
    }

    ScrollView screen() {
        ScrollView sv = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(16), dp(22), dp(16), dp(44));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.parseColor("#2a1052"), Color.parseColor("#160a24"), Color.parseColor("#0d0618")});
        root.setBackground(bg);
        sv.addView(root);
        setContentView(sv);
        return sv;
    }

    TextView label(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(6), dp(5), dp(6), dp(5));
        return t;
    }
    TextView muted(String s, int sp) {
        TextView t = label(s, sp, false);
        t.setTextColor(Color.parseColor("#cbb8e8"));
        return t;
    }

    Button bigButton(String s, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(16); b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setAllCaps(false);
        b.setBackground(grad(new int[]{Color.parseColor("#7b2ff7"),
            Color.parseColor("#ff5e8a"), Color.parseColor("#ff9a3d")}, 999));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        lp.setMargins(0, dp(6), 0, dp(6));
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        return b;
    }

    void menuCard(String icon, String title, String sub, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(cardBg());
        row.setPadding(dp(9), dp(9), dp(9), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(5), 0, dp(5));
        row.setLayoutParams(lp);
        TextView ic = label(icon, 18, true);
        GradientDrawable g = grad(new int[]{Color.parseColor("#7b2ff7"), Color.parseColor("#ff5e8a")}, 999);
        g.setShape(GradientDrawable.OVAL);
        ic.setBackground(g);
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        row.addView(ic);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(9), 0, dp(2), 0);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = label(title, 14, true); t.setMaxLines(2); t.setEllipsize(android.text.TextUtils.TruncateAt.END); t.setPadding(0,dp(2),0,dp(2));
        t.setGravity(Gravity.START);
        texts.addView(t);
        TextView st = muted(sub, 11); st.setMaxLines(2); st.setEllipsize(android.text.TextUtils.TruncateAt.END); st.setPadding(0,0,0,dp(2));
        st.setGravity(Gravity.START);
        texts.addView(st);
        row.addView(texts);
        TextView chev = label("›", 18, true);
        chev.setTextColor(Color.parseColor("#ff9a3d"));
        row.addView(chev);
        row.setOnClickListener(click);
        root.addView(row);
    }

    void backButton() {
        Button b = new Button(this);
        b.setText("‹ Voltar"); b.setTextSize(14); b.setTextColor(Color.WHITE);
        b.setAllCaps(false); b.setBackground(cardBg());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        lp.setMargins(0, dp(10), 0, dp(4));
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> home());
        root.addView(b);
    }

    void backButton(String label, Runnable action) {
        Button b = new Button(this);
        b.setText("‹ " + label); b.setTextSize(14); b.setTextColor(Color.WHITE);
        b.setAllCaps(false); b.setBackground(cardBg());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        lp.setMargins(0, dp(10), 0, dp(4));
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> action.run());
        root.addView(b);
    }

    void home() {
        screen();
        TextView logo = label("📻", 30, true);
        GradientDrawable g = grad(new int[]{Color.parseColor("#7b2ff7"),
            Color.parseColor("#ff5e8a"), Color.parseColor("#ff9a3d")}, 999);
        g.setShape(GradientDrawable.OVAL);
        logo.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(72), dp(72));
        lp.setMargins(0, dp(4), 0, dp(6));
        logo.setLayoutParams(lp);
        root.addView(logo);
        root.addView(label("Ju Rádios", 24, true));
        TextView by = muted("by Jardel", 13);
        by.setPadding(0, 0, 0, dp(10));
        root.addView(by);

        if (!RadioService.stationName.isEmpty()) {
            menuCard("▶", "Tocando agora", RadioService.stationName, v -> playerScreen(atual));
        }
        String placeCity = prefs().getString("place_city", "");
        String placeUf = prefs().getString("place_uf", "");
        String pertoSub = !placeCity.isEmpty() || !placeUf.isEmpty()
            ? (placeCity.isEmpty() ? placeUf : placeCity + "/" + placeUf)
            : "favoritas, recentes e sua cidade";
        menuCard("📍", "Perto de você", pertoSub, v -> pertoScreen());
        root.addView(bigButton("🔎 Buscar rádio", v -> searchScreen()));
        menuCard("🎤", "Buscar por voz", "fala o nome ou a cidade", v -> voiceSearch());
        menuCard("❤️", "Favoritas", "suas rádios salvas", v -> listScreen("Favoritas", loadList("favoritas")));
        menuCard("🕘", "Recentes", "últimas que você ouviu", v -> listScreen("Recentes", loadList("recentes")));
        menuCard("🇧🇷", "Mais ouvidas", "rádios do Brasil", v -> fetchStations(
            "/stations/bycountry/Brazil?limit=30&order=clickcount&reverse=true&hidebroken=true",
            "Mais ouvidas"));
        menuCard("🎵", "Gêneros", "sertanejo, pagode, forró…", v -> genresScreen());
        menuCard("📍", "Por estado", "estado, cidade e rádio", v -> statesScreen());
        menuCard("🏙️", "Por cidade", "digita a cidade", v -> cityScreen());
    }

    void savePlace(String city, String uf, String state) {
        prefs().edit().putString("place_city", city).putString("place_uf", uf)
            .putString("place_state", state).apply();
    }

    void pertoScreen() {
        // Destaque conforme quem usa, sem GPS: favoritas + recentes do
        // aparelho e, se a pessoa escolheu cidade/estado, radios de la.
        screen();
        root.addView(label("Perto de você", 20, true));
        List<Station> mine = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Station st : loadList("favoritas")) if (seen.add(st.url)) mine.add(st);
        for (Station st : loadList("recentes")) if (seen.add(st.url)) mine.add(st);
        String city = prefs().getString("place_city", "");
        String uf = prefs().getString("place_uf", "");
        String state = prefs().getString("place_state", "");
        if (!mine.isEmpty()) {
            root.addView(muted("Suas favoritas e recentes", 12));
            addStationCards(mine);
        }
        if (!state.isEmpty()) {
            String label = city.isEmpty() ? state : city + "/" + uf;
            menuCard("📍", "Rádios de " + label, "perto de você", v -> fetchState(uf, state));
            menuCard("🔄", "Trocar cidade/estado", "escolher outro lugar", v -> statesScreen());
        } else {
            root.addView(muted("Escolha sua cidade/estado pra ver rádios perto de você.", 12));
            menuCard("📍", "Escolher cidade/estado", "sem GPS, você escolhe", v -> statesScreen());
            menuCard("🇧🇷", "Mais ouvidas", "rádios do Brasil", v -> fetchStations(
                "/stations/bycountry/Brazil?limit=30&order=clickcount&reverse=true&hidebroken=true",
                "Mais ouvidas"));
        }
        backButton();
    }

    void statesScreen() {
        screen();
        root.addView(label("Estados", 20, true));
        root.addView(muted("Escolha o estado, depois a cidade.", 12));
        for (String[] uf : ESTADOS) {
            menuCard(uf[0], uf[1], "cidades e rádios",
                v -> fetchState(uf[0], uf[1]));
        }
        backButton();
    }

    String norm(String t) {
        if (t == null) return "";
        return Normalizer.normalize(t.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "").trim();
    }

    boolean notCity(String t) {
        String n = norm(t);
        for (String x : NAO_CIDADE) if (x.equals(n)) return true;
        return false;
    }

    List<String> cityCandidates(Station s) {
        Map<String, String> byNorm = new HashMap<>();
        for (String t : s.tags.split(",")) {
            t = t.trim();
            if (t.length() >= 3 && t.length() <= 32 && !notCity(t)
                    && !Character.isDigit(t.charAt(0))) {
                byNorm.putIfAbsent(norm(t), t);
            }
        }
        String[] parts = s.name.split("\\s+[-|–—]\\s+");
        if (parts.length > 1) {
            String tail = parts[parts.length - 1]
                .replaceAll("(?i)\\b(FM|AM)\\b", "")
                .replaceAll("[0-9.,]+", "").trim();
            if (tail.length() >= 3 && tail.length() <= 32 && !notCity(tail)) {
                byNorm.putIfAbsent(norm(tail), tail);
            }
        }
        return new ArrayList<>(byNorm.values());
    }

    boolean inCity(Station s, String city) {
        return norm(s.name + " " + s.tags).contains(norm(city));
    }

    void fetchState(String uf, String name) {
        screen();
        root.addView(label(name, 20, true));
        root.addView(muted("Buscando rádios…", 14));
        new Thread(() -> {
            List<Station> out = new ArrayList<>();
            boolean erro = false;
            try {
                String path = "/stations/search?countrycode=BR&state=" + enc(name)
                    + "&limit=300&order=clickcount&reverse=true&hidebroken=true";
                HttpURLConnection c = (HttpURLConnection) new URL(API + path).openConnection();
                c.setRequestProperty("User-Agent", "JuRadiosWear/1.4");
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                }
                JSONArray arr = new JSONArray(sb.toString());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String url = o.optString("url_resolved", o.optString("url", ""));
                    String stName = o.optString("name", "").trim();
                    if (url.isEmpty() || stName.isEmpty()) continue;
                    if (o.optInt("hls", 0) == 1) continue;
                    String state = o.optString("state", "").trim();
                    String tags = o.optString("tags", "").trim();
                    String meta = state.isEmpty() ? tags : state;
                    if (meta.length() > 40) meta = meta.substring(0, 40);
                    Station st = new Station(stName, meta, url);
                    st.tags = tags;
                    addAlt(st, o.optString("url", ""));
                    addStationMerged(out, st);
                }
            } catch (Exception e) {
                erro = true;
            }
            boolean erroFinal = erro;
            runOnUiThread(() -> {
                if (erroFinal) {
                    screen();
                    root.addView(label(name, 20, true));
                    root.addView(muted("Sem internet agora. Tente de novo.", 14));
                    backButton("Estados", this::statesScreen);
                } else {
                    if ("MA".equals(uf)) {
                        Station fc = new Station(FCFM[0], FCFM[1], FCFM[2]);
                        fc.tags = "Codó,pop,noticias";
                        out.add(0, fc);
                    }
                    stateCitiesScreen(uf, name, out);
                }
            });
        }).start();
    }

    void stateCitiesScreen(String uf, String name, List<Station> stations) {
        // Cidades derivadas do nome/tags das radios do estado (a API nao tem
        // campo cidade): cada cidade filtra a lista ja baixada, na hora.
        Map<String, String> cityName = new HashMap<>();
        Map<String, Integer> cityCount = new HashMap<>();
        for (Station s : stations) {
            for (String c : cityCandidates(s)) {
                if (norm(c).equals(norm(name))) continue;
                cityName.putIfAbsent(norm(c), c);
                cityCount.merge(norm(c), 1, Integer::sum);
            }
        }
        List<String> keys = new ArrayList<>(cityCount.keySet());
        keys.sort((a, b) -> {
            int d = cityCount.get(b) - cityCount.get(a);
            return d != 0 ? d : cityName.get(a).compareToIgnoreCase(cityName.get(b));
        });
        if (keys.size() > 60) keys = keys.subList(0, 60);

        screen();
        root.addView(label(name + " (" + uf + ")", 20, true));
        root.addView(muted(stations.size() + " rádios no estado", 12));
        menuCard("🇧🇷", "Todas de " + uf, stations.size() + " rádios",
            v -> { savePlace("", uf, name); listScreen("Todas de " + uf,
                stations.subList(0, Math.min(60, stations.size())),
                "Cidades de " + uf, () -> stateCitiesScreen(uf, name, stations)); });
        for (String k : keys) {
            String city = cityName.get(k);
            int count = cityCount.get(k);
            menuCard("📍", city, count + (count == 1 ? " rádio" : " rádios"), v -> {
                savePlace(city, uf, name);
                List<Station> found = new ArrayList<>();
                for (Station s : stations) if (inCity(s, city)) found.add(s);
                listScreen(city + " • " + uf, found,
                    "Cidades de " + uf, () -> stateCitiesScreen(uf, name, stations));
            });
        }
        if (keys.isEmpty()) {
            root.addView(muted("O diretório não marcou as cidades daqui. Veja todas ou busque a cidade.", 12));
            menuCard("🏙️", "Buscar cidade", "digita a cidade", v -> cityScreen());
        }
        backButton("Estados", this::statesScreen);
    }

    void genresScreen() {
        screen();
        root.addView(label("Gêneros", 20, true));
        for (String[] gen : GENEROS) {
            menuCard("🎵", gen[0], "rádios de " + gen[0].toLowerCase(Locale.ROOT),
                v -> fetchStations("/stations/bytag/" + gen[1]
                    + "?limit=30&order=clickcount&reverse=true&hidebroken=true", gen[0]));
        }
        backButton();
    }

    void searchScreen() {
        screen();
        root.addView(label("Buscar rádio", 20, true));
        EditText input = new EditText(this);
        input.setHint("Nome da rádio");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.parseColor("#9d8bc4"));
        input.setBackground(cardBg());
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(4));
        input.setLayoutParams(lp);
        root.addView(input);
        root.addView(bigButton("Buscar", v -> {
            String q = input.getText().toString().trim();
            if (!q.isEmpty()) fetchStations("/stations/byname/" + enc(q)
                + "?limit=30&order=clickcount&reverse=true&hidebroken=true", q);
        }));
        menuCard("🎤", "Buscar por voz", "fala o nome da rádio", v -> voiceSearch());
        backButton();
    }

    void cityScreen() {
        screen();
        root.addView(label("Por cidade", 20, true));
        EditText input = new EditText(this);
        input.setHint("Cidade, ex.: Codó");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.parseColor("#9d8bc4"));
        input.setBackground(cardBg());
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(4));
        input.setLayoutParams(lp);
        root.addView(input);
        root.addView(bigButton("Buscar na cidade", v -> {
            String q = input.getText().toString().trim();
            if (!q.isEmpty()) fetchStations("/stations/search?state=" + enc(q)
                + "&country=Brazil&limit=30&order=clickcount&reverse=true&hidebroken=true", q);
        }));
        root.addView(muted("Se a cidade não aparecer, busca pelo nome da rádio.", 12));
        backButton();
    }

    void voiceSearch() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Nome da rádio ou cidade");
        try { startActivityForResult(i, 42); } catch (Exception e) { searchScreen(); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 42 && res == RESULT_OK && data != null) {
            ArrayList<String> heard = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (heard != null && !heard.isEmpty()) {
                String q = heard.get(0).trim();
                fetchStations("/stations/byname/" + enc(q)
                    + "?limit=30&order=clickcount&reverse=true&hidebroken=true", q);
                return;
            }
        }
        home();
    }

    String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); }
        catch (Exception e) { return s; }
    }

    void fetchStations(String path, String title) {
        screen();
        root.addView(label(title, 20, true));
        TextView loading = muted("Buscando rádios…", 14);
        root.addView(loading);
        new Thread(() -> {
            List<Station> out = new ArrayList<>();
            String erro = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(API + path).openConnection();
                c.setRequestProperty("User-Agent", "JuRadiosWear/1.4");
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                }
                JSONArray arr = new JSONArray(sb.toString());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String url = o.optString("url_resolved", o.optString("url", ""));
                    String name = o.optString("name", "").trim();
                    if (url.isEmpty() || name.isEmpty()) continue;
                    if (o.optInt("hls", 0) == 1) continue; // relogio nao toca HLS direto
                    String state = o.optString("state", "").trim();
                    String tags = o.optString("tags", "").trim();
                    String meta = state.isEmpty() ? tags : state;
                    if (meta.length() > 40) meta = meta.substring(0, 40);
                    Station st = new Station(name, meta, url);
                    st.tags = tags;
                    addAlt(st, o.optString("url", ""));
                    addStationMerged(out, st);
                }
            } catch (Exception e) {
                erro = "Sem internet ou diretório fora do ar. Tente de novo.";
            }
            String erroFinal = erro;
            runOnUiThread(() -> {
                if (erroFinal != null) {
                    screen();
                    root.addView(label(title, 20, true));
                    root.addView(muted(erroFinal, 14));
                    // Sem rede: pelo menos as iniciais conhecidas.
                    List<Station> ini = new ArrayList<>();
                    for (String[] s : INICIAIS) ini.add(new Station(s[0], s[1], s[2]));
                    addStationCards(ini);
                    backButton();
                } else if (out.isEmpty()) {
                    screen();
                    root.addView(label(title, 20, true));
                    root.addView(muted("Nenhuma rádio encontrada. Tenta outro nome.", 14));
                    backButton();
                } else {
                    if (norm(title).contains("fc fm") || norm(title).contains("codo")) {
                        Station fc = new Station(FCFM[0], FCFM[1], FCFM[2]);
                        out.removeIf(x -> x.url.equals(fc.url));
                        out.add(0, fc);
                    }
                    listScreen(title, out);
                }
            });
        }).start();
    }

    void listScreen(String title, List<Station> stations) {
        screen();
        root.addView(label(title, 20, true));
        if (stations.isEmpty()) {
            root.addView(muted("Nada aqui ainda. Toca numa rádio pra ela aparecer.", 14));
        } else {
            addStationCards(stations);
        }
        backButton();
    }

    void listScreen(String title, List<Station> stations, String backLabel, Runnable back) {
        screen();
        root.addView(label(title, 20, true));
        if (stations.isEmpty()) {
            root.addView(muted("Nenhuma rádio encontrada aqui.", 14));
        } else {
            addStationCards(stations);
        }
        backButton(backLabel, back);
    }

    void addStationCards(List<Station> stations) {
        for (Station s : stations) {
            menuCard("📻", s.name, s.meta.isEmpty() ? "ao vivo" : s.meta, v -> playStation(s));
        }
    }

    void playStation(Station s) {
        atual = s;
        saveRecent(s);
        Intent i = new Intent(this, RadioService.class).setAction(RadioService.ACT_PLAY);
        i.putExtra("name", s.name);
        i.putExtra("meta", s.meta);
        i.putExtra("url", s.url);
        ArrayList<String> urls = new ArrayList<>();
        urls.add(s.url);
        urls.addAll(s.alts);
        i.putStringArrayListExtra("urls", urls);
        startForegroundService(i);
        playerScreen(s);
    }

    void playerScreen(Station s) {
        if (s == null && !RadioService.stationName.isEmpty()) {
            s = new Station(RadioService.stationName, RadioService.stationMeta, RadioService.stationUrl);
            for (String u : RadioService.stationUrls) addAlt(s, u);
            atual = s;
        }
        if (s == null) { home(); return; }
        final Station st = s;
        screen();
        TextView cover = label("📻", 40, true);
        GradientDrawable g = grad(new int[]{Color.parseColor("#7b2ff7"),
            Color.parseColor("#ff5e8a"), Color.parseColor("#ff9a3d")}, 999);
        g.setShape(GradientDrawable.OVAL);
        cover.setBackground(g);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(84), dp(84));
        clp.setMargins(0, dp(4), 0, dp(8));
        cover.setLayoutParams(clp);
        root.addView(cover);
        TextView nm=label(st.name, 16, true); nm.setMaxLines(2); nm.setEllipsize(android.text.TextUtils.TruncateAt.END); root.addView(nm);
        root.addView(muted(st.meta.isEmpty() ? "Ao vivo" : st.meta, 13));
        statusLabel = muted(RadioService.status.isEmpty() ? "Ao vivo" : RadioService.status, 13);
        root.addView(statusLabel);

        playBtn = label(RadioService.isWantPlay() ? "⏸" : "▶", 34, true);
        GradientDrawable pg = grad(new int[]{Color.parseColor("#ff5e8a"),
            Color.parseColor("#ff9a3d")}, 999);
        pg.setShape(GradientDrawable.OVAL);
        playBtn.setBackground(pg);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(76), dp(76));
        plp.setMargins(0, dp(10), 0, dp(10));
        playBtn.setLayoutParams(plp);
        playBtn.setOnClickListener(v -> {
            Intent i = new Intent(this, RadioService.class).setAction(RadioService.ACT_TOGGLE);
            startForegroundService(i);
        });
        root.addView(playBtn);

        // Volume - % +
        LinearLayout vol = new LinearLayout(this);
        vol.setOrientation(LinearLayout.HORIZONTAL);
        vol.setGravity(Gravity.CENTER);
        TextView minus = circleBtn("−", v -> changeVolume(-1));
        volumeLabel = label(volumePercent() + "%", 16, true);
        volumeLabel.setLayoutParams(new LinearLayout.LayoutParams(dp(64), dp(48)));
        TextView plus = circleBtn("+", v -> changeVolume(1));
        vol.addView(minus);
        vol.addView(volumeLabel);
        vol.addView(plus);
        root.addView(vol);
        root.addView(muted("volume", 11));

        // Favoritar / inicio
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        TextView fav = circleBtn(isFavorite(st) ? "❤️" : "🤍", v -> {
            toggleFavorite(st);
            playerScreen(st);
        });
        TextView homeBtn = circleBtn("⌂", v -> home());
        actions.addView(fav);
        actions.addView(homeBtn);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(12), 0, 0);
        actions.setLayoutParams(alp);
        root.addView(actions);
        root.addView(muted("favoritar    início", 11));
    }

    TextView circleBtn(String s, View.OnClickListener click) {
        TextView t = label(s, 22, true);
        t.setBackground(cardBg());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(56), dp(56));
        lp.setMargins(dp(6), 0, dp(6), 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(click);
        return t;
    }

    int volumePercent() {
        if (audio == null) return 0;
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        return max == 0 ? 0 : Math.round(cur * 100f / max);
    }
    void changeVolume(int delta) {
        if (audio == null) return;
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
            delta > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        if (volumeLabel != null) volumeLabel.setText(volumePercent() + "%");
    }

    void refreshPlayer() {
        if (playBtn != null) playBtn.setText(RadioService.isWantPlay() ? "⏸" : "▶");
        if (statusLabel != null && !RadioService.status.isEmpty()) {
            statusLabel.setText(RadioService.status);
        }
    }

    // Favoritas e recentes salvas no relogio (SharedPreferences, JSON simples).
    SharedPreferences prefs() { return getSharedPreferences("juradios", MODE_PRIVATE); }

    List<Station> loadList(String key) {
        List<Station> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs().getString(key, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Station st = new Station(o.optString("name"), o.optString("meta"), o.optString("url"));
                JSONArray alts = o.optJSONArray("alts");
                if (alts != null) {
                    for (int j = 0; j < alts.length(); j++) addAlt(st, alts.optString(j, ""));
                }
                out.add(st);
            }
        } catch (Exception ignored) {}
        return out;
    }
    void saveList(String key, List<Station> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Station s : list) {
                JSONObject o = new JSONObject();
                o.put("name", s.name); o.put("meta", s.meta); o.put("url", s.url);
                JSONArray alts = new JSONArray();
                for (String u : s.alts) alts.put(u);
                o.put("alts", alts);
                arr.put(o);
            }
            prefs().edit().putString(key, arr.toString()).apply();
        } catch (Exception ignored) {}
    }
    boolean isFavorite(Station s) {
        for (Station f : loadList("favoritas")) if (f.url.equals(s.url)) return true;
        return false;
    }
    void toggleFavorite(Station s) {
        List<Station> favs = loadList("favoritas");
        boolean removed = favs.removeIf(f -> f.url.equals(s.url));
        if (!removed) favs.add(0, s);
        saveList("favoritas", favs);
    }
    void saveRecent(Station s) {
        List<Station> rec = loadList("recentes");
        rec.removeIf(r -> r.url.equals(s.url));
        rec.add(0, s);
        while (rec.size() > 15) rec.remove(rec.size() - 1);
        saveList("recentes", rec);
    }
}
