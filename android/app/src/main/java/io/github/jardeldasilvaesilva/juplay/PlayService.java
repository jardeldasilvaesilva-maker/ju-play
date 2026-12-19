package io.github.jardeldasilvaesilva.juplay;
import android.app.*;import android.content.Intent;import android.os.*;
// juplay-80: caminho diferente contra "falhas continuas".
// Antes: servico START_STICKY nascia ja na abertura do app, sem nada
// tocando. Quando o Android matava o processo em segundo plano, ele
// tentava renascer o servico sozinho e o startForeground em segundo
// plano (Android 12+/14) derrubava o app em loop, mesmo sem uso.
// Agora: o servico so nasce com musica/radio tocando (MainActivity
// chama so quando playing=true), NAO renasce sozinho
// (START_NOT_STICKY) e, se o sistema recusar o primeiro plano ou
// nao houver nada tocando, ele se encerra em silencio em vez de
// derrubar o app.
public class PlayService extends Service{
 public static Notification pending=null;
 public IBinder onBind(Intent i){return null;}
 public void onDestroy(){try{stopForeground(true);}catch(Exception ignored){}super.onDestroy();}
 public int onStartCommand(Intent i,int f,int id){
  // Reinicio pelo sistema / chamada sem nada tocando: nada a segurar.
  if(pending==null){stopSelf();return START_NOT_STICKY;}
  try{
   NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
   if(Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(new NotificationChannel("play","Ju Play",NotificationManager.IMPORTANCE_LOW));
   if(Build.VERSION.SDK_INT>=29)startForeground(2,pending,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
   else startForeground(2,pending);
  }catch(Exception e){
   // Sistema recusou (segundo plano/restricao): encerra sem crash.
   // A notificacao comum continua valendo pelo nm.notify do app.
   try{stopForeground(true);}catch(Exception ignored){}
   stopSelf();
  }
  return START_NOT_STICKY;}
}
