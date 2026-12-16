package com.aqlam.reader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import kotlin.math.sin
internal object ReaderMath{
 fun foldWidth(progress:Float,width:Float):Float=(width*.48f*sin(progress.coerceIn(0f,1f)*Math.PI.toFloat())).coerceAtLeast(0f)
}
@Composable internal fun PaperFoldOverlay(progress:Float,fromRight:Boolean,paper:Color){
 Canvas(Modifier.fillMaxSize()){
  val w=ReaderMath.foldWidth(progress,size.width);if(w<1f)return@Canvas
  val edge=if(fromRight)size.width else 0f;val sign=if(fromRight)-1f else 1f
  val left=minOf(edge,edge+sign*w);val right=maxOf(edge,edge+sign*w)
  val p=Path().apply{moveTo(edge,0f);quadraticBezierTo(edge+sign*w*.70f,size.height*.10f,edge+sign*w,size.height*.35f);quadraticBezierTo(edge+sign*w*.90f,size.height*.72f,edge+sign*w*.43f,size.height);lineTo(edge,size.height);close()}
  drawPath(p,Brush.horizontalGradient(if(fromRight)listOf(Color.Black.copy(alpha=.33f),paper.copy(alpha=.95f),paper.copy(alpha=.8f))else listOf(paper.copy(alpha=.8f),paper.copy(alpha=.95f),Color.Black.copy(alpha=.33f)),left,right))
  drawLine(Color.Black.copy(alpha=.13f),Offset(edge+sign*w*.35f,0f),Offset(edge+sign*w*.43f,size.height),2f)
 }
}
