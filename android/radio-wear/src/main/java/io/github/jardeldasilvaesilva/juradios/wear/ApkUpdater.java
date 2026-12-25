package io.github.jardeldasilvaesilva.juradios.wear;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.app.PendingIntent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Atualização de um toque: avisa quando há versão nova, baixa o APK e
 * abre o instalador do Android. NÃO é silenciosa: fora da Play Store o
 * Android sempre pede a confirmação da pessoa para instalar.
 * Dados do app ficam (instalação por cima, mesma assinatura).
 */
public class ApkUpdater {
    public interface Progress { void on(int pct, String state); }

    private static boolean dialogShowing;
    private static boolean downloading;
    private static int dismissedCode;
    private static long lastCheck;
    private static String pendingUrl; // aguardando autorização de instalar

    // getLongVersionCode só existe do Android 9 (API 28); celular é API 24+.
    private static long longVersion(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28
                ? info.getLongVersionCode() : info.versionCode;
    }
    public static int versionCode(Activity a) {
        try {
            return (int) longVersion(a.getPackageManager()
                    .getPackageInfo(a.getPackageName(), 0));
        } catch (Exception e) { return 0; }
    }
    /** Voltou da autorização de instalar: continua sozinho (celular e relógio). */
    private static SharedPreferences prefs(Activity a) {
        return a.getSharedPreferences("apk_updater", Context.MODE_PRIVATE);
    }
    public static boolean resumePending(Activity a, Progress cb) {
        if (pendingUrl == null) pendingUrl = prefs(a).getString("pendingUrl", null);
        if (pendingUrl == null || !canInstall(a) || downloading) return false;
        String url = pendingUrl; pendingUrl = null;
        prefs(a).edit().remove("pendingUrl").apply();
        downloadAndInstall(a, url, cb != null ? cb : toastProgress(a));
        return true;
    }
    private static boolean allowedHost(String host) {
        return "jardeldasilvaesilva-maker.github.io".equals(host)
                || "github.com".equals(host)
                || "objects.githubusercontent.com".equals(host)
                || "release-assets.githubusercontent.com".equals(host);
    }

    private static boolean canInstall(Activity a) {
        return Build.VERSION.SDK_INT < 26
                || a.getPackageManager().canRequestPackageInstalls();
    }

    /** Relógio: consulta version.json e mostra o diálogo de nova versão. */
    public static void checkAndPrompt(Activity a, String versionUrl, String field,
                                      String apkUrl, String app) {
        // Voltou da tela de autorização: continua sozinho, sem novo toque.
        if (resumePending(a, null)) return;
        long now = System.currentTimeMillis();
        if (dialogShowing || downloading || now - lastCheck < 30000) return;
        lastCheck = now;
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection)
                        new URL(versionUrl + "?t=" + now).openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                c.setUseCaches(false);
                if (c.getResponseCode() != 200) return;
                StringBuilder sb = new StringBuilder();
                byte[] buf = new byte[4096]; int n;
                try (InputStream in = c.getInputStream()) {
                    while ((n = in.read(buf)) > 0)
                        sb.append(new String(buf, 0, n, "UTF-8"));
                }
                Matcher m = Pattern.compile(
                        "\"" + field + "\"\\s*:\\s*(\\d+)").matcher(sb);
                if (!m.find()) return;
                int remote = Integer.parseInt(m.group(1));
                if (remote <= versionCode(a) || remote == dismissedCode) return;
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || a.isDestroyed() || dialogShowing) return;
                    dialogShowing = true;
                    new AlertDialog.Builder(a)
                        .setTitle("Nova versão do " + app)
                        .setMessage("Toque em Atualizar: baixa e abre o instalador. "
                                + "Você confirma a instalação e seus dados ficam.")
                        .setPositiveButton("Atualizar", (d, w) ->
                                downloadAndInstall(a, apkUrl, toastProgress(a)))
                        .setNegativeButton("Depois", (d, w) -> dismissedCode = remote)
                        .setOnDismissListener(d -> dialogShowing = false)
                        .show();
                });
            } catch (Exception ignored) { /* sem internet: tenta na próxima abertura */ }
        }).start();
    }

    private static Progress toastProgress(Activity a) {
        return (pct, st) -> {
            if ("downloading".equals(st) && pct >= 0 && pct % 25 == 0)
                a.runOnUiThread(() -> Toast.makeText(a,
                        "Baixando atualização " + pct + "%", Toast.LENGTH_SHORT).show());
        };
    }

    /** Celular (via ponte JS) e relógio: baixa, confere e abre o instalador. */
    public static synchronized void downloadAndInstall(Activity a, String url, Progress cb) {
        if (downloading) return;
        downloading = true;
        new Thread(() -> {
            try {
                URL u = new URL(url);
                String host = u.getHost();
                if (!"https".equals(u.getProtocol()) || !allowedHost(host))
                    throw new Exception("endereço não permitido");
                if (!canInstall(a)) {
                    pendingUrl = url;
                    // Persiste: autorizar pode fechar o app (Android 11+);
                    // sem isso o retorno se perdia e nada acontecia.
                    prefs(a).edit().putString("pendingUrl", url).apply();
                    a.runOnUiThread(() -> {
                        Intent set = new Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + a.getPackageName()));
                        boolean opened = false;
                        try {
                            if (set.resolveActivity(a.getPackageManager()) != null) {
                                a.startActivity(set); opened = true;
                            }
                        } catch (Exception ignored) {}
                        if (opened) {
                            Toast.makeText(a, "Autorize instalar apps deste app "
                                    + "e volte: a atualização continua sozinha.",
                                    Toast.LENGTH_LONG).show();
                        } else if (!a.isFinishing() && !a.isDestroyed()) {
                            // Wear OS pode esconder essa tela: avisa claro em
                            // vez de toque sem efeito, e dá o caminho certo.
                            new AlertDialog.Builder(a)
                                .setTitle("Atualizar pelo celular")
                                .setMessage("Este relógio não abriu a autorização "
                                    + "de instalar. Atualize pelo celular com o "
                                    + "Wear Installer (mesmo processo da "
                                    + "instalação): seus dados ficam.")
                                .setPositiveButton("Entendi", null)
                                .show();
                        }
                    });
                    if (cb != null) cb.on(-1, "permission");
                    return;
                }
                File dir = new File(a.getCacheDir(), "updates");
                dir.mkdirs();
                File apk = new File(dir, "update.apk");
                HttpURLConnection c = null;
                for (int hop = 0; hop < 6; hop++) {
                    c = (HttpURLConnection) u.openConnection();
                    c.setConnectTimeout(15000); c.setReadTimeout(30000);
                    c.setRequestProperty("Accept-Encoding", "identity");
                    c.setInstanceFollowRedirects(false);
                    int code = c.getResponseCode();
                    if (code == 200) break;
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null || (code != 301 && code != 302 && code != 303
                            && code != 307 && code != 308))
                        throw new Exception("download falhou (" + code + ")");
                    u = new URL(u, loc);
                    if (!"https".equals(u.getProtocol()) || !allowedHost(u.getHost()))
                        throw new Exception("endereço não permitido");
                    c = null;
                }
                if (c == null) throw new Exception("download falhou (redirecionamentos)");
                long total = c.getContentLengthLong(), done = 0;
                int last = -1;
                try (InputStream in = c.getInputStream();
                     OutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n); done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : -1;
                        if (cb != null && pct != last) { last = pct; cb.on(pct, "downloading"); }
                    }
                }
                if (total > 0 && done < total) {
                    apk.delete();
                    throw new Exception("download incompleto");
                }
                // Confere o arquivo: tem que ser este app, versão maior.
                PackageInfo info = a.getPackageManager()
                        .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                if (apk.length() < 100000 || info == null
                        || !a.getPackageName().equals(info.packageName)) {
                    apk.delete();
                    throw new Exception("arquivo de atualização inválido");
                }
                if (longVersion(info) <= versionCode(a)) {
                    // version.json saiu antes do APK novo terminar de subir.
                    apk.delete();
                    throw new Exception("versão nova ainda publicando; "
                            + "tente de novo em alguns minutos");
                }
                installSession(a, apk);
                if (cb != null) cb.on(100, "installing");
            } catch (Exception e) {
                if (cb != null) cb.on(-1, "error");
                a.runOnUiThread(() -> Toast.makeText(a,
                        "Atualização não baixou. Tente de novo com internet boa.",
                        Toast.LENGTH_LONG).show());
            } finally {
                downloading = false;
            }
        }).start();
    }

    /** Sessão oficial do Android: confirmação do sistema no relógio. */
    private static void installSession(Activity a, File apk) throws Exception {
        PackageInstaller pi = a.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(a.getPackageName());
        int sessionId = pi.createSession(params);
        try (PackageInstaller.Session session = pi.openSession(sessionId);
             InputStream in = new FileInputStream(apk);
             OutputStream out = session.openWrite("update.apk", 0, apk.length())) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            session.fsync(out);
            Intent status = new Intent(a, InstallReceiver.class)
                    .setAction(a.getPackageName() + ".INSTALL_STATUS");
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent piStatus = PendingIntent.getBroadcast(
                    a, sessionId, status, flags);
            session.commit(piStatus.getIntentSender());
        }
    }

    public static class InstallReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context ctx, Intent intent) {
            int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { ctx.startActivity(confirm); return; }
                    catch (Exception ignored) {}
                }
                Toast.makeText(ctx, "Relógio não abriu a confirmação. "
                        + "Atualize pelo celular (Wear Installer).",
                        Toast.LENGTH_LONG).show();
            } else if (st == PackageInstaller.STATUS_SUCCESS) {
                Toast.makeText(ctx, "Atualizado ✓", Toast.LENGTH_LONG).show();
            } else {
                String msg = intent.getStringExtra(
                        PackageInstaller.EXTRA_STATUS_MESSAGE);
                Toast.makeText(ctx, "Instalação não concluiu"
                        + (msg != null ? ": " + msg : "")
                        + ". Tente pelo celular (Wear Installer).",
                        Toast.LENGTH_LONG).show();
            }
        }
    }
}
