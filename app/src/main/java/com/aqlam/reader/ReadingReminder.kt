package com.aqlam.reader
import android.app.*
import android.content.*
import android.os.Build
import android.content.pm.PackageManager
import java.util.Calendar
import java.time.LocalDate
class ReadingReminder:BroadcastReceiver(){
 override fun onReceive(context:Context,intent:Intent){
  if(intent.action==ACTION){
   val prefs=context.getSharedPreferences("reading_stats",Context.MODE_PRIVATE)
   if(prefs.getBoolean("reminder",false)&&prefs.getInt(LocalDate.now().toString(),0)<prefs.getInt("goal",30)){
    val arabic=context.getSharedPreferences("mira",Context.MODE_PRIVATE).getBoolean("arabic",true)
    val manager=context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel("reading",if(arabic)"تذكير القراءة" else "Reading reminders",NotificationManager.IMPORTANCE_DEFAULT))
    val open=PendingIntent.getActivity(context,19,Intent(context,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    if(Build.VERSION.SDK_INT<33||context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
     manager.notify(19,Notification.Builder(context,"reading").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("AQLAM").setContentText(if(arabic)"حان وقت القراءة، أكمل هدفك اليومي." else "Time to read and reach your daily goal.").setContentIntent(open).setAutoCancel(true).build())
   }
  }
  schedule(context)
 }
 companion object{
  private const val ACTION="com.aqlam.reader.READING_REMINDER"
  fun schedule(context:Context){
   val prefs=context.getSharedPreferences("reading_stats",Context.MODE_PRIVATE)
   val alarm=context.getSystemService(AlarmManager::class.java)
   val pending=PendingIntent.getBroadcast(context,19,Intent(context,ReadingReminder::class.java).setAction(ACTION),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   alarm.cancel(pending)
   if(!prefs.getBoolean("reminder",false))return
   val next=Calendar.getInstance().apply{set(Calendar.HOUR_OF_DAY,prefs.getInt("reminderHour",20));set(Calendar.MINUTE,prefs.getInt("reminderMinute",0));set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0);if(timeInMillis<=System.currentTimeMillis())add(Calendar.DAY_OF_YEAR,1)}
   alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next.timeInMillis,pending)
  }
 }
}