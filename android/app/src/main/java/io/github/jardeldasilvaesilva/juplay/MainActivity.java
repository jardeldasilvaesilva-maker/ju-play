package io.github.jardeldasilvaesilva.juplay;
import android.app.Activity;import android.content.Intent;import android.net.Uri;import android.os.Bundle;
import android.webkit.JavascriptInterface;import android.webkit.WebSettings;import android.webkit.WebView;import android.webkit.WebViewClient;
import androidx.core.content.ContextCompat;
public class MainActivity extends Activity{
 private WebView web;
 @Override protected void onCreate(Bundle s){super.onCreate(s);
  if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
   requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},1);
  ContextCompat.startForegroundService(this,new Intent(this,PlayService.class));
  web=new WebView(this);setContentView(web);
  WebSettings st=web.getSettings();st.setJavaScriptEnabled(true);st.setDomStorageEnabled(true);
  st.setDatabaseEnabled(true);st.setAllowFileAccess(true);st.setMediaPlaybackRequiresUserGesture(false);
  st.setLoadWithOverviewMode(true);st.setUseWideViewPort(true);
  web.setWebViewClient(new WebViewClient());
  web.addJavascriptInterface(new Object(){
   @JavascriptInterface public void openPlaylists(){
    Intent i=new Intent(Intent.ACTION_VIEW,Uri.parse("https://jardeldasilvaesilva-maker.github.io/ju-play/#playlists"));
    i.setPackage("com.android.chrome");
    try{startActivity(i);}catch(Exception e){
     try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://jardeldasilvaesilva-maker.github.io/ju-play/#playlists")));}catch(Exception ignored){}}
   }
  },"AndroidBridge");
  web.setDownloadListener((u,ua,cd,m,l)->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(u)));}catch(Exception e){}});
  if(s!=null)web.restoreState(s);else web.loadUrl("file:///android_asset/www/index.html");}
 @Override protected void onSaveInstanceState(Bundle o){super.onSaveInstanceState(o);web.saveState(o);}
 @Override public void onBackPressed(){if(web.canGoBack())web.goBack();else super.onBackPressed();}
}
