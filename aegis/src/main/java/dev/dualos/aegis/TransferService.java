package dev.dualos.aegis;

import android.app.*;
import android.content.*;
import android.os.IBinder;

public final class TransferService extends Service {
    static final String CHANNEL="transfers";
    static void warn(Context context,int count){
        var manager=context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("rules","반출 파일 경고",NotificationManager.IMPORTANCE_HIGH));
        if(!manager.areNotificationsEnabled())return;
        PendingIntent open=PendingIntent.getActivity(context,1,new Intent(context,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        manager.notify(16,new Notification.Builder(context,"rules").setSmallIcon(R.drawable.ic_info).setContentTitle("반출 파일 재검사 경고")
            .setContentText(count+"개 파일이 갱신된 지문과 일치합니다.").setContentIntent(open).setAutoCancel(true).build());
    }
    static void start(Context context,String url,String page,String agent,boolean game,String expected){
        context.startForegroundService(new Intent(context,TransferService.class).putExtra("url",url)
            .putExtra("page",page).putExtra("agent",agent).putExtra("game",game).putExtra("expectedName",expected));
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"격리 다운로드",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
        startForeground(15,new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_down)
            .setContentTitle("정밀검사 · 격리 다운로드").setContentText("진행 상황 보기").setContentIntent(open).setOngoing(true).build());
        Vault vault=Vault.get(this);
        if(intent==null||intent.getStringExtra("url")==null){stopSelf();return START_NOT_STICKY;}
        if(!vault.start("격리 다운로드 준비 중",()->{
            try{return vault.download(intent.getStringExtra("url"),intent.getStringExtra("page"),intent.getStringExtra("agent"),
                intent.getBooleanExtra("game",false),intent.getStringExtra("expectedName"));}
            finally{stopSelf();}
        })&&vault.activeConnection==null)stopSelf();
        return START_REDELIVER_INTENT;
    }
    @Override public void onTimeout(int id,int type){Vault.get(this).pauseDownload();stopSelf();}
    @Override public IBinder onBind(Intent intent){return null;}
}
