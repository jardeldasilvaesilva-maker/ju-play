package io.github.jardeldasilvaesilva.juplay;
import android.app.Activity;import android.content.Intent;import android.net.Uri;import android.os.Bundle;
import android.webkit.JavascriptInterface;import android.webkit.WebSettings;import android.webkit.WebView;import android.webkit.WebViewClient;
import androidx.core.content.ContextCompat;
import androidx.browser.customtabs.CustomTabsIntent;
import android.app.Notification;import android.app.NotificationChannel;import android.app.NotificationManager;
import android.app.PendingIntent;import android.media.MediaMetadata;import android.media.session.MediaSession;
import android.media.session.PlaybackState;
public class MainActivity extends Activity{
 private WebView web;private MediaSession session;
 @Override protected void onCreate(Bundle s){super.onCreate(s);
  if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
   requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},1);
  ContextCompat.startForegroundService(this,new Intent(this,PlayService.class));
  session=new MediaSession(this,"JuPlay");session.setActive(true);
  session.setCallback(new MediaSession.Callback(){
   public void onPlay(){js("document.getElementById('play').click()");}
   public void onPause(){js("document.getElementById('play').click()");}
   public void onSkipToNext(){js("document.getElementById('next').click()");}
   public void onSkipToPrevious(){js("document.getElementById('prev').click()");}
   public void onStop(){js("document.getElementById('stopBtn').click()");}
  });
  web=new WebView(this);setContentView(web);
  WebSettings st=web.getSettings();st.setJavaScriptEnabled(true);st.setDomStorageEnabled(true);
  st.setDatabaseEnabled(true);st.setAllowFileAccess(true);st.setMediaPlaybackRequiresUserGesture(false);
  st.setLoadWithOverviewMode(true);st.setUseWideViewPort(true);
  web.setWebViewClient(new WebViewClient());
  web.addJavascriptInterface(new Object(){
   @JavascriptInterface public void updateMedia(String title,String artist,boolean playing){
    runOnUiThread(()->showMedia(title,artist,playing));}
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
  },"AndroidBridge");
  web.setDownloadListener((u,ua,cd,m,l)->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(u)));}catch(Exception e){}});
  if(s!=null)web.restoreState(s);else web.loadUrl("file:///android_asset/www/index.html");}
 private void js(String code){runOnUiThread(()->web.evaluateJavascript(code,null));}
 private void showMedia(String title,String artist,boolean playing){
  session.setMetadata(new MediaMetadata.Builder()
   .putString(MediaMetadata.METADATA_KEY_TITLE,title)
   .putString(MediaMetadata.METADATA_KEY_ARTIST,artist)
   .putString(MediaMetadata.METADATA_KEY_ALBUM,"Ju Play by Jardel").build());
  session.setPlaybackState(new PlaybackState.Builder()
   .setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_STOP)
   .setState(playing?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED,PlaybackState.PLAYBACK_POSITION_UNKNOWN,1f).build());
  NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
  if(android.os.Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(new NotificationChannel("play","Ju Play",NotificationManager.IMPORTANCE_LOW));
  PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
  Intent closeI=new Intent(this,MainActivity.class);closeI.putExtra("closePlayer",true);
  closeI.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
  PendingIntent close=PendingIntent.getActivity(this,1,closeI,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  Notification n=new Notification.Builder(this,"play")
   .setContentTitle(title).setContentText(artist).setSubText("Ju Play by Jardel")
   .setSmallIcon(android.R.drawable.ic_media_play).setContentIntent(open).setOngoing(true).setAutoCancel(false)
   .setVisibility(Notification.VISIBILITY_PUBLIC)
   .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"Fechar",close).build())
   .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0))
   .build();
  nm.notify(2,n);}
 @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);
  if(i!=null&&i.getBooleanExtra("closePlayer",false)){
   js("document.getElementById('stopBtn').click()");
   NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);nm.cancel(2);
   if(session!=null)session.setActive(false);}}
 @Override protected void onSaveInstanceState(Bundle o){super.onSaveInstanceState(o);web.saveState(o);}
 @Override public void onBackPressed(){if(web.canGoBack())web.goBack();else super.onBackPressed();}
}
