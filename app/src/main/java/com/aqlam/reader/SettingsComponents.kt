package com.aqlam.reader
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
@Composable internal fun SettingsSection(title:String,content:@Composable ColumnScope.()->Unit){
 Surface(modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surface.copy(alpha=.96f),contentColor=MaterialTheme.colorScheme.onSurface){
  Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Text(title,style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
   HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
   content()
  }
 }
 HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=.32f),modifier=Modifier.padding(vertical=2.dp))
}
@Composable internal fun ReaderToolButton(ink:Color,onClick:()->Unit,content:@Composable RowScope.()->Unit){
 TextButton(onClick=onClick,colors=ButtonDefaults.textButtonColors(contentColor=ink),contentPadding=PaddingValues(horizontal=10.dp,vertical=4.dp),content=content)
}
