package com.aqlam.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  enableEdgeToEdge()
  val prefs = getSharedPreferences("mira", MODE_PRIVATE)
  setContent {
   var arabic by remember { mutableStateOf(prefs.getBoolean("arabic", true)) }
   var dark by remember { mutableStateOf(prefs.getBoolean("dark", true)) }
   var opacity by remember { mutableFloatStateOf(prefs.getFloat("opacity", .8f)) }
   var theme by remember { mutableIntStateOf(prefs.getInt("theme", 0).coerceIn(0,9)) }
   val colors = listOf(0xFF70D6B4,0xFF70B9FF,0xFFB89AFF,0xFFFF9966,0xFF50C878,0xFFFF8FA3,0xFFAAAAAA,0xFFFFC04D,0xFF9EE7FF,0xFFD4FF55).map { Color(it) }
   val names = listOf("Midnight Mint","Ocean Blue","Royal Purple","Sunset","Emerald","Rose","Graphite","Amber","Arctic","Neon")
   val tabs = if(arabic) listOf("الرئيسية","المكتبة","الإعدادات") else listOf("Home","Library","Settings")
   val pager = rememberPagerState { 3 }
   val scope = rememberCoroutineScope()
   MaterialTheme(colorScheme = if(dark) darkColorScheme(primary=colors[theme]) else lightColorScheme(primary=colors[theme])) {
    CompositionLocalProvider(LocalLayoutDirection provides if(arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
    Scaffold { padding ->
     BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
      val wide = maxWidth >= 840.dp
      val short = maxHeight < 480.dp
      Row(Modifier.fillMaxSize()) {
       if(wide) { NavigationRail { tabs.forEachIndexed { i, title -> NavigationRailItem(selected=pager.currentPage==i,onClick={scope.launch { pager.animateScrollToPage(i) }},icon={Text(listOf("⌂","▤","⚙")[i])},label={Text(title)}) } } }
     Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment=Alignment.CenterHorizontally) {
      Text("AQLAM", fontSize=if(short) 28.sp else if(wide) 56.sp else 42.sp, fontWeight=FontWeight.Bold, color=MaterialTheme.colorScheme.primary)
      Text("by MOKHALAD", fontSize=12.sp)
      if(!wide) TabRow(selectedTabIndex=pager.currentPage) {
       tabs.forEachIndexed { i, title -> Tab(selected=pager.currentPage==i,onClick={scope.launch { pager.animateScrollToPage(i) }},text={Text(title)}) }
      }
      HorizontalPager(state=pager,modifier=Modifier.weight(1f)) { page ->
       Box(Modifier.fillMaxSize(), contentAlignment=Alignment.TopCenter) {
       Column(Modifier.widthIn(max=if(wide) 900.dp else 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(page==2) {
         Text(if(arabic) "تخصيص MIRA" else "MIRA customization",style=MaterialTheme.typography.headlineSmall)
         Row(verticalAlignment=Alignment.CenterVertically) { Text("العربية",Modifier.weight(1f)); Switch(arabic,{arabic=it;prefs.edit().putBoolean("arabic",it).apply()}) }
         Row(verticalAlignment=Alignment.CenterVertically) { Text(if(arabic) "الوضع الليلي" else "Dark mode",Modifier.weight(1f)); Switch(dark,{dark=it;prefs.edit().putBoolean("dark",it).apply()}) }
         Text(if(arabic) "شفافية البطاقات" else "Card opacity")
         Slider(value=opacity,onValueChange={opacity=it;prefs.edit().putFloat("opacity",it).apply()},valueRange=.15f..1f)
         var expanded by remember { mutableStateOf(false) }
         Box { Button(onClick={expanded=true}) { Text(names[theme]) }; DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) { names.forEachIndexed { i,n -> DropdownMenuItem(text={Text(n)},onClick={theme=i;expanded=false;prefs.edit().putInt("theme",i).apply()}) } } }
        } else {
         Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=opacity)),modifier=Modifier.fillMaxWidth()) {
          Column(Modifier.padding(24.dp)) {
           Text(if(page==0) { if(arabic) "مرحباً بك في أقلام" else "Welcome to AQLAM" } else { if(arabic) "مكتبتك فارغة" else "Your library is empty" },style=MaterialTheme.typography.headlineSmall)
           Text(if(arabic) "الكتب: 0" else "Books: 0")
          }
         }
        }
       }
       }
      }
     }
      }
     }
    }
    }
   }
  }
 }
}
