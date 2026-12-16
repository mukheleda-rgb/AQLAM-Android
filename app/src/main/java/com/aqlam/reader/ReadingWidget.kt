package com.aqlam.reader
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.LocalDate
class ReadingWidget:AppWidgetProvider(){
 override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){ids.forEach{render(context,manager,it)}}
 companion object{
  fun refresh(context:Context){val manager=AppWidgetManager.getInstance(context);manager.getAppWidgetIds(ComponentName(context,ReadingWidget::class.java)).forEach{render(context,manager,it)}}
  private fun render(context:Context,manager:AppWidgetManager,id:Int){
   val stats=context.getSharedPreferences("reading_stats",Context.MODE_PRIVATE)
   val arabic=context.getSharedPreferences("mira",Context.MODE_PRIVATE).getBoolean("arabic",true)
   val goal=stats.getInt("goal",30).coerceIn(5,120)
   val daily=stats.getInt(LocalDate.now().toString(),0)
   val views=RemoteViews(context.packageName,R.layout.reading_widget)
   views.setTextViewText(R.id.widget_goal,if(arabic)"القراءة اليوم: $daily / $goal دقيقة" else "Today: $daily / $goal min")
   views.setProgressBar(R.id.widget_progress,goal,daily.coerceIn(0,goal),false)
   val recent=try{org.json.JSONArray(context.getSharedPreferences("mira",Context.MODE_PRIVATE).getString("recent","[]")?:"[]").optString(0)}catch(e:Exception){""}
   views.setTextViewText(R.id.widget_open,if(recent.isNotBlank())java.io.File(recent).name else if(arabic)"فتح أقلام" else "Open AQLAM")
   val intent = Intent(context, MainActivity::class.java)
    .putExtra(ReaderLaunchPolicy.EXTRA_OPEN_BOOK, recent)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
   val pending=PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   views.setOnClickPendingIntent(R.id.widget_open,pending)
   views.setOnClickPendingIntent(R.id.widget_root,pending)
   manager.updateAppWidget(id,views)
  }
 }
}