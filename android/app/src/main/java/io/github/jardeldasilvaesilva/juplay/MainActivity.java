package io.github.jardeldasilvaesilva.juplay;
import android.app.Activity;import android.content.BroadcastReceiver;import android.content.Context;import android.content.Intent;import android.net.Uri;import android.os.Bundle;
import android.webkit.JavascriptInterface;import android.webkit.WebSettings;import android.webkit.WebView;import android.webkit.WebViewClient;
import androidx.core.content.ContextCompat;
import androidx.browser.customtabs.CustomTabsIntent;
import android.app.Notification;import android.app.NotificationChannel;import android.app.NotificationManager;
import android.app.PendingIntent;import android.media.MediaMetadata;import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.graphics.Bitmap;import android.graphics.BitmapFactory;
import java.io.InputStream;import java.net.URL;
public class MainActivity extends Activity{
 private WebView web;private MediaSession session;
 private String lastTitle="Ju Play",lastArtist="Ju Play by Jardel",lastCoverUrl="";
 private boolean lastPlaying=false;private Bitmap lastCover=null;
 static MainActivity instance;
 // Botoes da notificacao/tela bloqueada sem abrir o app na cara da pessoa
 public static class MediaActionReceiver extends BroadcastReceiver{
  public void onReceive(Context c,Intent i){
   MainActivity a=instance;if(a==null||i==null)return;
   a.handleMediaAction(i.getStringExtra("mediaAction"));}}
 void handleMediaAction(String a){
  if(a==null)return;
  if(a.equals("play"))js("window.__juPlay&&__juPlay()");
  else if(a.equals("pause"))js("window.__juPause&&__juPause()");
  else if(a.equals("next"))js("window.__juNext&&__juNext()");
  else if(a.equals("prev"))js("window.__juPrev&&__juPrev()");
  else if(a.equals("close")){js("window.__juStop?__juStop():document.getElementById('stopBtn').click()");
   runOnUiThread(()->clearMediaUi());}}
 @Override protected void onCreate(Bundle s){super.onCreate(s);instance=this;
  if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
   requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},1);
  // juplay-80: NAO nasce servico na abertura. Antes ele subia sem nada
  // tocando e o Android tentava renasce-lo em segundo plano, gerando
  // "falhas continuas". O servico so nasce em showMedia tocando.
  session=new MediaSession(this,"JuPlay");session.setActive(true);
  session.setCallback(new MediaSession.Callback(){
   public void onPlay(){js("window.__juPlay?__juPlay():document.getElementById('play').click()");}
   public void onPause(){js("window.__juPause?__juPause():document.getElementById('play').click()");}
   public void onSkipToNext(){js("window.__juNext?__juNext():document.getElementById('next').click()");}
   public void onSkipToPrevious(){js("window.__juPrev?__juPrev():document.getElementById('prev').click()");}
   public void onStop(){js("window.__juStop?__juStop():document.getElementById('stopBtn').click()");}
  });
  web=new WebView(this);setContentView(web);
  WebSettings st=web.getSettings();st.setJavaScriptEnabled(true);st.setDomStorageEnabled(true);
  st.setDatabaseEnabled(true);st.setAllowFileAccess(true);st.setMediaPlaybackRequiresUserGesture(false);
  st.setLoadWithOverviewMode(true);st.setUseWideViewPort(true);
  web.setWebViewClient(new WebViewClient());
  // Segundo plano: o motor da pagina nao dorme nem e morto com a tela apagada
  try{web.setRendererPriorityPolicy(android.webkit.WebView.RENDERER_PRIORITY_IMPORTANT,false);}catch(Exception ignored){}
  web.addJavascriptInterface(new Object(){
   @JavascriptInterface public void updateMedia(String title,String artist,boolean playing){
    runOnUiThread(()->showMedia(title,artist,playing));}
   @JavascriptInterface public void clearMedia(){runOnUiThread(()->clearMediaUi());}
   @JavascriptInterface public void updateCover(String url){
    if(url==null||url.isEmpty()||url.equals(lastCoverUrl))return;
    lastCoverUrl=url;
    new Thread(()->{try{InputStream in=new URL(url).openStream();
      Bitmap b=BitmapFactory.decodeStream(in);in.close();
      if(b!=null&&url.equals(lastCoverUrl)){lastCover=b;
       runOnUiThread(()->showMedia(lastTitle,lastArtist,lastPlaying));}
     }catch(Exception ignored){}}).start();}
   @JavascriptInterface public void openPlaylists(){
    // Login Google e bloqueado dentro de WebView (disallowed_useragent).
    // Custom Tab e a aba segura do Chrome dentro do app: compartilha a
    // sessao do Chrome, o login funciona e o Voltar retorna ao Ju Play.
    Uri url=Uri.parse("https://jardeldasilvaesilva-maker.github.io/ju-play/#playlists");
    runOnUiThread(()->{
     try{
      CustomTabsIntent tab=new CustomTabsIntent.Builder()
       .setShowTitle(true)
       .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
       .build();
      tab.intent.setPackage("com.android.chrome");
      tab.launchUrl(MainActivity.this,url);
     }catch(Exception e1){
      try{
       CustomTabsIntent tab=new CustomTabsIntent.Builder().setShowTitle(true).build();
       tab.launchUrl(MainActivity.this,url);
      }catch(Exception e2){
       try{startActivity(new Intent(Intent.ACTION_VIEW,url));}catch(Exception ignored){}
      }
     }
    });
   }

   @JavascriptInterface public int apkVersionCode(){return ApkUpdater.versionCode(MainActivity.this);}
   @JavascriptInterface public void updateApk(String url){
    ApkUpdater.downloadAndInstall(MainActivity.this,url,(pct,st)->runOnUiThread(()->
     web.evaluateJavascript("window.__apkUpd&&__apkUpd("+pct+",'"+st+"')",null)));}
  },"AndroidBridge");
  web.setDownloadListener((u,ua,cd,m,l)->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(u)));}catch(Exception e){}});
  if(s!=null)web.restoreState(s);else web.loadUrl("file:///android_asset/www/index.html");}
 private void js(String code){runOnUiThread(()->web.evaluateJavascript(code,null));}
 private PendingIntent actionIntent(String action,int code){
  Intent i=new Intent(this,MediaActionReceiver.class);i.putExtra("mediaAction",action);
  return PendingIntent.getBroadcast(this,code,i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);}
 private void clearMediaUi(){
  NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);nm.cancel(2);
  if(session!=null){session.setPlaybackState(new PlaybackState.Builder()
    .setState(PlaybackState.STATE_STOPPED,PlaybackState.PLAYBACK_POSITION_UNKNOWN,0f).build());
   session.setMetadata(null);session.setActive(false);}
  PlayService.pending=null;try{stopService(new Intent(this,PlayService.class));}catch(Exception ignored){}}
 private void showMedia(String title,String artist,boolean playing){
  lastTitle=title;lastArtist=artist;lastPlaying=playing;
  // juplay-62: sessao SEMPRE ativa ao mostrar (antes, depois de Fechar uma
  // vez, ela ficava desligada e o controle nunca mais aparecia)
  if(session!=null)session.setActive(true);
  MediaMetadata.Builder mb=new MediaMetadata.Builder()
   .putString(MediaMetadata.METADATA_KEY_TITLE,title)
   .putString(MediaMetadata.METADATA_KEY_ARTIST,artist)
   .putString(MediaMetadata.METADATA_KEY_ALBUM,"Ju Play by Jardel");
  if(lastCover!=null)mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,lastCover);
  session.setMetadata(mb.build());
  session.setPlaybackState(new PlaybackState.Builder()
   .setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_STOP)
   .setState(playing?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED,PlaybackState.PLAYBACK_POSITION_UNKNOWN,1f).build());
  NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
  if(android.os.Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(new NotificationChannel("play","Ju Play",NotificationManager.IMPORTANCE_LOW));
  PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
  Notification.Builder nb=new Notification.Builder(this,"play")
   .setContentTitle(title).setContentText(artist).setSubText("Ju Play by Jardel")
   .setSmallIcon(android.R.drawable.ic_media_play).setContentIntent(open).setOngoing(playing).setAutoCancel(false)
   .setVisibility(Notification.VISIBILITY_PUBLIC)
   .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous,"Anterior",actionIntent("prev",11)).build())
   .addAction(new Notification.Action.Builder(playing?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play,playing?"Pausar":"Tocar",actionIntent(playing?"pause":"play",12)).build())
   .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next,"Próxima",actionIntent("next",13)).build())
   .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"Fechar",actionIntent("close",14)).build())
   .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0,1,2));
  if(lastCover!=null)nb.setLargeIcon(lastCover);
  PlayService.pending=nb.build();
  // juplay-80: primeiro plano so tocando de verdade. Pausado, so
  // atualiza a notificacao; nao chama servico em segundo plano.
  if(playing){try{ContextCompat.startForegroundService(this,new Intent(this,PlayService.class));}catch(Exception ignored){}}
  nm.notify(2,PlayService.pending);}
 @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);
  if(i==null)return;
  String a=i.getStringExtra("mediaAction");
  if(a==null&&i.getBooleanExtra("closePlayer",false))a="close";
  handleMediaAction(a);}
 @Override protected void onSaveInstanceState(Bundle o){super.onSaveInstanceState(o);web.saveState(o);}
 @Override public void onBackPressed(){if(web.canGoBack())web.goBack();else super.onBackPressed();}

 @Override protected void onResume(){super.onResume();
  ApkUpdater.resumePending(this,(pct,st)->runOnUiThread(()->{ if(web!=null) web.evaluateJavascript("window.__apkUpd&&__apkUpd("+pct+",'"+st+"')",null); }));
 }
}
