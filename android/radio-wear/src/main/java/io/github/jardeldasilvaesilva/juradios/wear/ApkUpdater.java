package io.github.jardeldasilvaesilva.juradios.wear;
import android.app.Activity;import android.app.AlertDialog;import android.content.Intent;
import android.net.Uri;import android.os.Build;import android.provider.Settings;import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.*;import java.net.*;import java.util.regex.*;
/** Atualizacao de um toque: baixa o APK novo e abre o instalador do Android
 *  (a pessoa confirma a instalacao; Android nao instala calado fora da Play). */
public class ApkUpdater{
 public interface Progress{void on(int pct,String state);}
 public static int versionCode(Activity a){
  try{return (int)a.getPackageManager().getPackageInfo(a.getPackageName(),0).getLongVersionCode();}
  catch(Exception e){return 0;}}
 public static void checkAndPrompt(Activity a,String versionUrl,String field,String apkUrl,String app){
  new Thread(()->{try{
   HttpURLConnection c=(HttpURLConnection)new URL(versionUrl+"?t="+System.currentTimeMillis()).openConnection();
   c.setConnectTimeout(8000);c.setReadTimeout(8000);c.setUseCaches(false);
   StringBuilder sb=new StringBuilder();byte[] buf=new byte[4096];int n;
   try(InputStream in=c.getInputStream()){while((n=in.read(buf))>0)sb.append(new String(buf,0,n,"UTF-8"));}
   Matcher m=Pattern.compile("\""+field+"\"\\s*:\\s*(\\d+)").matcher(sb);
   if(m.find()&&Integer.parseInt(m.group(1))>versionCode(a)){
    a.runOnUiThread(()->new AlertDialog.Builder(a)
     .setTitle("Nova versao do "+app)
     .setMessage("Toque em Atualizar: baixa e abre o instalador. Voce confirma e pronto, seus dados ficam.")
     .setPositiveButton("Atualizar",(d,w)->downloadAndInstall(a,apkUrl,(pct,st)->{
       if(pct>=0&&pct%25==0)a.runOnUiThread(()->Toast.makeText(a,"Baixando atualizacao "+pct+"%",Toast.LENGTH_SHORT).show());}))
     .setNegativeButton("Depois",null).show());}
  }catch(Exception ignored){}}).start();}
 public static void downloadAndInstall(Activity a,String url,Progress cb){
  new Thread(()->{try{
   URL u=new URL(url);String host=u.getHost();
   if(!"https".equals(u.getProtocol())||!(host.endsWith("github.io")||host.endsWith("github.com")))
    throw new Exception("endereco nao permitido");
   if(Build.VERSION.SDK_INT>=26&&!a.getPackageManager().canRequestPackageInstalls()){
    a.runOnUiThread(()->{Toast.makeText(a,"Autorize instalar apps deste app e toque em Atualizar de novo",Toast.LENGTH_LONG).show();
     try{a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())));}catch(Exception ignored){}});
    if(cb!=null)cb.on(-1,"permission");return;}
   File dir=new File(a.getCacheDir(),"updates");dir.mkdirs();
   File apk=new File(dir,"update.apk");
   HttpURLConnection c=(HttpURLConnection)u.openConnection();
   c.setConnectTimeout(15000);c.setReadTimeout(30000);c.setInstanceFollowRedirects(true);
   long total=c.getContentLengthLong(),done=0;int last=-1;
   try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(apk)){
    byte[] buf=new byte[65536];int n;
    while((n=in.read(buf))>0){out.write(buf,0,n);done+=n;
     int pct=total>0?(int)(done*100/total):-1;
     if(cb!=null&&pct!=last){last=pct;cb.on(pct,"downloading");}}}
   if(apk.length()<100000)throw new Exception("download incompleto");
   Uri uri=FileProvider.getUriForFile(a,a.getPackageName()+".fileprovider",apk);
   Intent i=new Intent(Intent.ACTION_VIEW);
   i.setDataAndType(uri,"application/vnd.android.package-archive");
   i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_ACTIVITY_NEW_TASK);
   a.runOnUiThread(()->{try{a.startActivity(i);}catch(Exception e){
     Toast.makeText(a,"Nao consegui abrir o instalador",Toast.LENGTH_LONG).show();}});
   if(cb!=null)cb.on(100,"installing");
  }catch(Exception e){if(cb!=null)cb.on(-1,"error");
   a.runOnUiThread(()->Toast.makeText(a,"Atualizacao nao baixou. Tente de novo com internet boa.",Toast.LENGTH_LONG).show());}}).start();}
}
