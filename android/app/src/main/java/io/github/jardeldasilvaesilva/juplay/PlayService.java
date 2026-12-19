package io.github.jardeldasilvaesilva.juplay;
import android.app.*;import android.content.Intent;import android.os.*;
import androidx.core.app.NotificationCompat;
public class PlayService extends Service{
 public static Notification pending=null;
 public IBinder onBind(Intent i){return null;}
 public void onDestroy(){try{stopForeground(true);}catch(Exception ignored){}super.onDestroy();}
 public int onStartCommand(Intent i,int f,int id){
  NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
  if(Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(new NotificationChannel("play","Ju Play",NotificationManager.IMPORTANCE_LOW));
  Notification n=pending!=null?pending:new NotificationCompat.Builder(this,"play").setContentTitle("Ju Play by Jardel")
   .setContentText("Tocando em segundo plano").setSmallIcon(android.R.drawable.ic_media_play).setOngoing(true).build();
  if(Build.VERSION.SDK_INT>=29)startForeground(2,n,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
  else startForeground(2,n);
  return START_STICKY;}
}
