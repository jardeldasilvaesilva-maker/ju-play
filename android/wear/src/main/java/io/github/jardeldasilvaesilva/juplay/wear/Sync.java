package io.github.jardeldasilvaesilva.juplay.wear;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Sincronizacao pessoal de playlists celular <-> relogio (juplay-84).
 * Pareamento por codigo curto de uso unico (10 min) que troca por um
 * token longo guardado so nos aparelhos. Sem login. So a lista sincroniza;
 * arquivos baixados ficam em cada aparelho. Roda em segundo plano, fora
 * do caminho de abrir/buscar/tocar. Se o backend negar, falha em silencio
 * e nada no app quebra.
 */
final class Sync {
    private static final String PROJECT = "jardel-foco-ia";
    private static final String BASE = "https://firestore.googleapis.com/v1/projects/"
        + PROJECT + "/databases/(default)/documents";

    interface Done { void run(boolean ok, String msg); }

    private final SharedPreferences prefs;      // juplay_wear (listas)
    private final SharedPreferences authPrefs;  // juplay_sync_auth (token anonimo)
    private volatile boolean running = false;
    private volatile Done pendingDone = null;

    Sync(Context ctx) {
        prefs = ctx.getSharedPreferences("juplay_wear", Context.MODE_PRIVATE);
        authPrefs = ctx.getSharedPreferences("juplay_sync_auth", Context.MODE_PRIVATE);
    }

    boolean paired() { return !prefs.getString("syncToken", "").isEmpty(); }
    long lastSync() { return prefs.getLong("syncLast", 0); }

    void unpair() {
        prefs.edit().remove("syncToken").remove("syncDone").apply();
    }

    /** Marca uma lista local como alterada agora (para o "ultima vence"). */
    static void touch(SharedPreferences p, String key) {
        try {
            JSONObject meta = new JSONObject(p.getString("syncMeta", "{}"));
            if ("favs".equals(key)) meta.put("fav", System.currentTimeMillis());
            else if ("minhaPlaylist".equals(key)) meta.put("mine", System.currentTimeMillis());
            else {
                JSONObject pl = meta.optJSONObject("pl");
                if (pl == null) pl = new JSONObject();
                pl.put(key, System.currentTimeMillis());
                meta.put("pl", pl);
            }
            p.edit().putString("syncMeta", meta.toString()).apply();
        } catch (Exception ignored) {}
    }

    // ---------- pareamento: codigo curto -> token longo ----------
    void pair(final String rawCode, final Done done) {
        new Thread(() -> {
            try {
                String code = rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT)
                    .replace("JU-", "").replace("-", "").replace(" ", "");
                if (code.length() < 6) { done.run(false, "Código incompleto."); return; }
                String docId = sha256Hex("juplay-pair:" + code);
                String token = idToken();
                if (token == null) { done.run(false, "Sem internet agora. Tente de novo."); return; }
                JSONObject doc = http("GET", BASE + "/juplay_pareamento/" + docId, null, token);
                if (doc == null) { done.run(false, "Código não encontrado ou vencido. Gere outro no celular."); return; }
                JSONObject fields = doc.optJSONObject("fields");
                String syncToken = fields == null ? "" : fields.optJSONObject("token") == null ? ""
                    : fields.optJSONObject("token").optString("stringValue", "");
                if (syncToken.length() < 32) { done.run(false, "Código inválido. Gere outro no celular."); return; }
                // uso unico: apaga o documento de pareamento
                http("DELETE", BASE + "/juplay_pareamento/" + docId, null, token);
                prefs.edit().putString("syncToken", syncToken).remove("syncDone").apply();
                syncNow(done);
            } catch (Exception e) {
                done.run(false, "Não consegui parear agora. Confira a internet e tente de novo.");
            }
        }).start();
    }

    // ---------- sincronizacao ----------
    void syncNow(final Done done) {
        if (!paired()) { if (done != null) done.run(false, "Relógio ainda não pareado."); return; }
        if (running) { pendingDone = done; return; }
        running = true;
        new Thread(() -> {
            boolean ok = false; String msg = "Não consegui sincronizar agora.";
            try {
                String token = idToken();
                if (token != null) {
                    String docId = sha256Hex("juplay-sync:" + prefs.getString("syncToken", ""));
                    JSONObject local = buildLocal();
                    JSONObject remote = null;
                    String origem = "";
                    JSONObject doc = http("GET", BASE + "/juplay_sync/" + docId, null, token);
                    if (doc != null) {
                        JSONObject f = doc.optJSONObject("fields");
                        String payload = f == null || f.optJSONObject("payload") == null ? ""
                            : f.optJSONObject("payload").optString("stringValue", "");
                        if (!payload.isEmpty()) remote = new JSONObject(payload);
                        if (f != null && f.optJSONObject("origem") != null)
                            origem = f.optJSONObject("origem").optString("stringValue", "");
                    }
                    // primeira uniao so quando o payload veio do celular;
                    // envio proprio sozinho nao consome a primeira sync
                    boolean first = !prefs.getBoolean("syncDone", false);
                    boolean union = first && remote != null && !"relogio".equals(origem);
                    JSONObject merged = remote == null ? local : merge(local, remote, union);
                    applyMerged(merged);
                    JSONObject fields = new JSONObject();
                    fields.put("payload", str(merged.toString()));
                    fields.put("atualizadoEm", ts(iso(System.currentTimeMillis())));
                    fields.put("origem", str("relogio"));
                    fields.put("versao", integer(1));
                    JSONObject body = new JSONObject(); body.put("fields", fields);
                    JSONObject resp = http("PATCH", BASE + "/juplay_sync/" + docId, body.toString(), token);
                    if (resp != null) {
                        if (union) prefs.edit().putBoolean("syncDone", true).apply();
                        prefs.edit().putLong("syncLast", System.currentTimeMillis()).apply();
                        ok = true; msg = "Playlists sincronizadas ✓";
                    }
                }
            } catch (Exception ignored) {}
            running = false;
            if (done != null) done.run(ok, msg);
            Done pd = pendingDone; pendingDone = null;
            if (pd != null && pd != done) pd.run(ok, msg);
        }).start();
    }

    // ---------- modelo local <-> payload ----------
    private JSONObject buildLocal() throws Exception {
        JSONObject meta = new JSONObject(prefs.getString("syncMeta", "{}"));
        JSONObject out = new JSONObject(); out.put("v", 1);
        JSONObject fav = new JSONObject();
        fav.put("updatedAt", meta.optLong("fav", 0));
        fav.put("songs", songsOut(new JSONArray(prefs.getString("favs", "[]"))));
        out.put("fav", fav);
        JSONArray pls = new JSONArray();
        JSONObject mine = new JSONObject();
        mine.put("id", prefs.getString("syncMineId", "wear-minha"));
        mine.put("name", "Minha playlist");
        mine.put("updatedAt", meta.optLong("mine", 0));
        mine.put("deleted", false);
        mine.put("songs", songsOut(new JSONArray(prefs.getString("minhaPlaylist", "[]"))));
        pls.put(mine);
        JSONArray others = new JSONArray(prefs.getString("syncPlaylists", "[]"));
        for (int i = 0; i < others.length(); i++) {
            JSONObject p = others.optJSONObject(i);
            if (p != null) pls.put(p);
        }
        out.put("playlists", pls);
        return out;
    }

    private void applyMerged(JSONObject merged) throws Exception {
        JSONObject fav = merged.optJSONObject("fav");
        JSONArray favSongs = fav == null ? new JSONArray() : fav.optJSONArray("songs");
        JSONArray pls = merged.optJSONArray("playlists");
        JSONArray others = new JSONArray();
        JSONArray mineSongs = new JSONArray();
        String mineId = prefs.getString("syncMineId", "wear-minha");
        JSONObject meta = new JSONObject(prefs.getString("syncMeta", "{}"));
        JSONObject plMeta = new JSONObject();
        boolean mineFound = false;
        if (pls != null) for (int i = 0; i < pls.length(); i++) {
            JSONObject p = pls.optJSONObject(i); if (p == null) continue;
            plMeta.put(p.optString("id"), p.optLong("updatedAt", 0));
            if (!mineFound && (mineId.equals(p.optString("id"))
                    || "Minha playlist".equalsIgnoreCase(p.optString("name")))) {
                mineFound = true;
                mineId = p.optString("id", mineId);
                if (!p.optBoolean("deleted", false)) mineSongs = p.optJSONArray("songs");
                meta.put("mine", p.optLong("updatedAt", 0));
            } else {
                others.put(p);
            }
        }
        meta.put("fav", fav == null ? 0 : fav.optLong("updatedAt", 0));
        meta.put("pl", plMeta);
        prefs.edit()
            .putString("favs", songsIn(favSongs).toString())
            .putString("minhaPlaylist", songsIn(mineSongs).toString())
            .putString("syncPlaylists", others.toString())
            .putString("syncMineId", mineId)
            .putString("syncMeta", meta.toString())
            .apply();
    }

    /** Converte lista salva no relogio (artwork/url) para o payload (thumbnail). */
    private JSONArray songsOut(JSONArray in) throws Exception {
        JSONArray out = new JSONArray();
        if (in == null) return out;
        for (int i = 0; i < in.length(); i++) {
            JSONObject o = in.optJSONObject(i); if (o == null) continue;
            String id = o.optString("id");
            if (id.isEmpty() || id.startsWith("radio:") || id.startsWith("pod")) continue;
            JSONObject s = new JSONObject();
            s.put("id", id); s.put("title", o.optString("title"));
            s.put("artist", o.optString("artist"));
            s.put("thumbnail", o.has("thumbnail") ? o.optString("thumbnail") : o.optString("artwork"));
            if (o.has("duration")) s.put("duration", o.opt("duration"));
            out.put(s);
        }
        return out;
    }

    /** Converte payload para o formato salvo no relogio. */
    private JSONArray songsIn(JSONArray in) throws Exception {
        JSONArray out = new JSONArray();
        if (in == null) return out;
        for (int i = 0; i < in.length(); i++) {
            JSONObject o = in.optJSONObject(i); if (o == null) continue;
            JSONObject s = new JSONObject();
            s.put("id", o.optString("id")); s.put("title", o.optString("title"));
            s.put("artist", o.optString("artist")); s.put("url", "");
            s.put("artwork", o.optString("thumbnail")); s.put("album", "");
            out.put(s);
        }
        return out;
    }

    // ---------- merge: ultima alteracao vence por playlist ----------
    static JSONObject merge(JSONObject local, JSONObject remote, boolean firstUnion) throws Exception {
        JSONObject out = new JSONObject(); out.put("v", 1);
        out.put("fav", mergeList(local.optJSONObject("fav"), remote.optJSONObject("fav"), firstUnion));
        java.util.Map<String, JSONObject> byId = new java.util.LinkedHashMap<>();
        java.util.Map<String, String> idByName = new java.util.HashMap<>();
        JSONArray all = new JSONArray();
        JSONArray lp = local.optJSONArray("playlists"), rp = remote.optJSONArray("playlists");
        if (lp != null) for (int i = 0; i < lp.length(); i++) all.put(lp.optJSONObject(i));
        if (rp != null) for (int i = 0; i < rp.length(); i++) all.put(rp.optJSONObject(i));
        for (int i = 0; i < all.length(); i++) {
            JSONObject p = all.optJSONObject(i); if (p == null) continue;
            String id = p.optString("id");
            String nameKey = p.optString("name").trim().toLowerCase(Locale.ROOT);
            // primeira sincronizacao: mesmo nome dos dois lados vira uma so
            if (firstUnion && idByName.containsKey(nameKey) && !idByName.get(nameKey).equals(id)) {
                String keepId = idByName.get(nameKey).compareTo(id) < 0 ? idByName.get(nameKey) : id;
                String dropId = keepId.equals(id) ? idByName.get(nameKey) : id;
                JSONObject keep = byId.get(keepId), drop = byId.get(dropId);
                JSONObject base = keep != null ? keep : p;
                JSONObject other = drop != null ? drop : p;
                JSONObject mergedPl = mergePlaylist(base, other, true);
                mergedPl.put("id", keepId);
                byId.remove(dropId); byId.put(keepId, mergedPl);
                idByName.put(nameKey, keepId);
                // lapide do id descartado para nao renascer
                JSONObject tomb = new JSONObject();
                tomb.put("id", dropId); tomb.put("name", p.optString("name"));
                tomb.put("updatedAt", Math.max(mergedPl.optLong("updatedAt", 0), System.currentTimeMillis()));
                tomb.put("deleted", true); tomb.put("songs", new JSONArray());
                byId.put(dropId, tomb);
                continue;
            }
            JSONObject cur = byId.get(id);
            byId.put(id, cur == null ? p : mergePlaylist(cur, p, firstUnion));
            idByName.put(nameKey, id);
        }
        JSONArray pls = new JSONArray();
        for (JSONObject p : byId.values()) pls.put(p);
        out.put("playlists", pls);
        return out;
    }

    private static JSONObject mergePlaylist(JSONObject a, JSONObject b, boolean union) throws Exception {
        long ta = a.optLong("updatedAt", 0), tb = b.optLong("updatedAt", 0);
        JSONObject newer = tb > ta ? b : a;
        JSONObject out = new JSONObject(newer.toString());
        if ((union || ta == tb) && !a.optBoolean("deleted", false) && !b.optBoolean("deleted", false)) {
            out.put("deleted", false);
            out.put("songs", unionSongs(a.optJSONArray("songs"), b.optJSONArray("songs")));
            out.put("updatedAt", Math.max(Math.max(ta, tb), System.currentTimeMillis()));
        }
        return out;
    }

    private static JSONObject mergeList(JSONObject a, JSONObject b, boolean union) throws Exception {
        if (a == null) return b == null ? new JSONObject().put("updatedAt", 0).put("songs", new JSONArray()) : b;
        if (b == null) return a;
        long ta = a.optLong("updatedAt", 0), tb = b.optLong("updatedAt", 0);
        JSONObject out = new JSONObject((tb > ta ? b : a).toString());
        if (union || ta == tb) { // empate: une, lado vazio nao apaga o outro
            out.put("songs", unionSongs(a.optJSONArray("songs"), b.optJSONArray("songs")));
            out.put("updatedAt", Math.max(Math.max(ta, tb), System.currentTimeMillis()));
        }
        return out;
    }

    private static JSONArray unionSongs(JSONArray a, JSONArray b) throws Exception {
        JSONArray out = new JSONArray();
        java.util.Set<String> seen = new java.util.HashSet<>();
        JSONArray[] both = {a, b};
        for (JSONArray arr : both) {
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject s = arr.optJSONObject(i); if (s == null) continue;
                if (seen.add(s.optString("id"))) out.put(s);
            }
        }
        return out;
    }

    // ---------- Firebase Auth anonimo + Firestore REST ----------
    private String idToken() {
        try {
            long exp = authPrefs.getLong("tokenExp", 0);
            String cached = authPrefs.getString("idToken", "");
            if (!cached.isEmpty() && System.currentTimeMillis() < exp - 60000) return cached;
            String refresh = authPrefs.getString("refreshToken", "");
            JSONObject resp;
            if (!refresh.isEmpty()) {
                resp = httpForm("https://securetoken.googleapis.com/v1/token?key=" + Presenca.API_KEY,
                    "grant_type=refresh_token&refresh_token=" + refresh);
                if (resp == null) {
                    authPrefs.edit().remove("refreshToken").apply();
                    return idToken();
                }
                saveToken(resp.optString("id_token"), resp.optString("refresh_token"),
                    resp.optLong("expires_in", 3600));
            } else {
                JSONObject body = new JSONObject(); body.put("returnSecureToken", true);
                resp = http("POST", "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key="
                    + Presenca.API_KEY, body.toString(), null);
                if (resp == null) return null;
                saveToken(resp.optString("idToken"), resp.optString("refreshToken"),
                    Long.parseLong(resp.optString("expiresIn", "3600")));
            }
            String t = authPrefs.getString("idToken", "");
            return t.isEmpty() ? null : t;
        } catch (Exception e) { return null; }
    }

    private void saveToken(String id, String refresh, long expiresInSec) {
        authPrefs.edit().putString("idToken", id).putString("refreshToken", refresh)
            .putLong("tokenExp", System.currentTimeMillis() + expiresInSec * 1000).apply();
    }

    private JSONObject http(String method, String url, String body, String token) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(8000); c.setReadTimeout(12000);
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            String text = readAll(in);
            if (code < 200 || code >= 300) return null;
            return text.isEmpty() ? new JSONObject() : new JSONObject(text);
        } catch (Exception e) { return null; }
        finally { if (c != null) c.disconnect(); }
    }

    private JSONObject httpForm(String url, String body) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(8000); c.setReadTimeout(12000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream os = c.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            return new JSONObject(readAll(c.getInputStream()));
        } catch (Exception e) { return null; }
        finally { if (c != null) c.disconnect(); }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line; while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static JSONObject str(String v) throws Exception {
        return new JSONObject().put("stringValue", v);
    }
    private static JSONObject ts(String v) throws Exception {
        return new JSONObject().put("timestampValue", v);
    }
    private static JSONObject integer(long v) throws Exception {
        return new JSONObject().put("integerValue", String.valueOf(v));
    }
    private static String iso(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }
    static String sha256Hex(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }
}
