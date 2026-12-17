package io.github.jardeldasilvaesilva.juplay.wear;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Presenca anonima do relogio (origem "wear") para o Painel do Jardel.
 * Usa Firebase Auth anonimo + Firestore via REST, sem SDK extra.
 * Se o provedor anonimo estiver desativado, falha em silencio:
 * nunca trava o app nem mostra erro para quem esta ouvindo.
 */
final class Presenca {
    // Config publica do app web (mesma do site); nao e senha.
    private static final String API_KEY = "AIzaSyCVJaylMPxGxkjV_VJGd2DFYZG5tZ4FSbg";
    private static final String PROJECT = "jardel-foco-ia";

    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean running = false;

    Presenca(Context ctx) {
        prefs = ctx.getSharedPreferences("juplay_presenca", Context.MODE_PRIVATE);
        if (!prefs.contains("anonId")) {
            prefs.edit()
                .putString("anonId", "anon-wear-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16))
                .putLong("primeiroAcesso", System.currentTimeMillis())
                .apply();
        }
    }

    void start() {
        if (running) return;
        running = true;
        send(true);
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!running) return;
                send(true);
                handler.postDelayed(this, 90000);
            }
        }, 90000);
    }

    void stop() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        send(false);
    }

    private void send(final boolean online) {
        new Thread(() -> {
            try {
                String token = idToken();
                if (token == null) return;
                String uid = prefs.getString("uid", "");
                if (uid.isEmpty()) return;
                String now = iso(System.currentTimeMillis());
                JSONObject fields = new JSONObject();
                fields.put("anonId", str(prefs.getString("anonId", "")));
                fields.put("primeiroAcesso", ts(iso(prefs.getLong("primeiroAcesso", System.currentTimeMillis()))));
                fields.put("ultimoSinal", ts(now));
                fields.put("ultimoAcesso", ts(now));
                fields.put("online", bool(online));
                fields.put("aparelhoResumo", str("Galaxy Watch • Wear OS"));
                fields.put("origem", str("wear"));
                fields.put("versao", str("juplay-wear"));
                fields.put("app", str("ju-play"));
                fields.put("logadoGoogle", bool(false));
                fields.put("nome", str(""));
                fields.put("email", str(""));
                fields.put("foto", str(""));
                JSONObject body = new JSONObject();
                body.put("fields", fields);
                String mask = "updateMask.fieldPaths=anonId&updateMask.fieldPaths=primeiroAcesso"
                    + "&updateMask.fieldPaths=ultimoSinal&updateMask.fieldPaths=ultimoAcesso"
                    + "&updateMask.fieldPaths=online&updateMask.fieldPaths=aparelhoResumo"
                    + "&updateMask.fieldPaths=origem&updateMask.fieldPaths=versao"
                    + "&updateMask.fieldPaths=app&updateMask.fieldPaths=logadoGoogle"
                    + "&updateMask.fieldPaths=nome&updateMask.fieldPaths=email&updateMask.fieldPaths=foto";
                String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT
                    + "/databases/(default)/documents/juplay_presenca/" + uid + "?" + mask;
                http("PATCH", url, body.toString(), token);
            } catch (Exception ignored) {
                // Presenca nunca atrapalha a musica.
            }
        }).start();
    }

    private String idToken() {
        try {
            long exp = prefs.getLong("tokenExp", 0);
            String cached = prefs.getString("idToken", "");
            if (!cached.isEmpty() && System.currentTimeMillis() < exp - 60000) return cached;
            String refresh = prefs.getString("refreshToken", "");
            JSONObject resp;
            if (!refresh.isEmpty()) {
                String body = "grant_type=refresh_token&refresh_token=" + refresh;
                resp = httpForm("https://securetoken.googleapis.com/v1/token?key=" + API_KEY, body);
                if (resp == null) {
                    prefs.edit().remove("refreshToken").remove("uid").apply();
                    return idToken();
                }
                saveToken(resp.optString("id_token"), resp.optString("refresh_token"),
                    resp.optString("user_id"), resp.optLong("expires_in", 3600));
            } else {
                JSONObject body = new JSONObject();
                body.put("returnSecureToken", true);
                resp = http("POST",
                    "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + API_KEY,
                    body.toString(), null);
                if (resp == null) return null; // provedor anonimo desativado
                saveToken(resp.optString("idToken"), resp.optString("refreshToken"),
                    resp.optString("localId"), Long.parseLong(resp.optString("expiresIn", "3600")));
            }
            String t = prefs.getString("idToken", "");
            return t.isEmpty() ? null : t;
        } catch (Exception e) {
            return null;
        }
    }

    private void saveToken(String idToken, String refresh, String uid, long expiresInSec) {
        prefs.edit()
            .putString("idToken", idToken == null ? "" : idToken)
            .putString("refreshToken", refresh == null ? "" : refresh)
            .putString("uid", uid == null ? "" : uid)
            .putLong("tokenExp", System.currentTimeMillis() + expiresInSec * 1000)
            .apply();
    }

    private JSONObject http(String method, String url, String json, String bearer) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("Content-Type", "application/json");
            if (bearer != null) c.setRequestProperty("Authorization", "Bearer " + bearer);
            if (json != null) {
                c.setDoOutput(true);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(json.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            if (in == null) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            if (code < 200 || code >= 300) return null;
            return sb.length() == 0 ? new JSONObject() : new JSONObject(sb.toString());
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private JSONObject httpForm(String url, String form) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.setDoOutput(true);
            try (OutputStream os = c.getOutputStream()) {
                os.write(form.getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            return new JSONObject(sb.toString());
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static JSONObject str(String v) throws Exception {
        JSONObject o = new JSONObject(); o.put("stringValue", v); return o;
    }
    private static JSONObject bool(boolean v) throws Exception {
        JSONObject o = new JSONObject(); o.put("booleanValue", v); return o;
    }
    private static JSONObject ts(String v) throws Exception {
        JSONObject o = new JSONObject(); o.put("timestampValue", v); return o;
    }
    private static String iso(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }
}
