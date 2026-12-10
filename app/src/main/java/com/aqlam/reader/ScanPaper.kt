package com.aqlam.reader
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
@Composable internal fun ScanPaper(arabic:Boolean,library:File,modifier:Modifier=Modifier,onSaved:()->Unit){
 val context=LocalContext.current
 val scope=rememberCoroutineScope()
 var open by remember{mutableStateOf(false)}
 var arabicMode by remember{mutableStateOf(arabic)}
 val tessDir=File(context.filesDir,"tesseract");val model=File(File(tessDir,"tessdata"),"ara.traineddata")
 var modelReady by remember{mutableStateOf(model.isFile&&model.length()>100000)}
 var busy by remember{mutableStateOf(false)}
 var content by remember{mutableStateOf("")}
 var title by remember{mutableStateOf("")}
 var error by remember{mutableStateOf("")}
 val recognizer=remember{TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)}
 DisposableEffect(recognizer){onDispose{recognizer.close()}}
 fun recognize(bitmap:Bitmap){
  busy=true;error=""
  if(arabicMode){
   scope.launch{try{
    require(modelReady)
    val text=withContext(Dispatchers.Default){val tess=com.googlecode.tesseract.android.TessBaseAPI();try{require(tess.init(tessDir.absolutePath,"ara"));tess.setImage(bitmap);tess.getUTF8Text().orEmpty()}finally{tess.recycle()}}
    content=(content+"\n"+text).trim();if(text.isBlank())error=if(arabic)"لا يوجد نص" else "No text"
   }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){error=if(arabic)"تعذر التعرف العربي" else "Arabic OCR failed"}catch(e:LinkageError){error="OCR engine unavailable"}finally{busy=false}}
   return
  }
  recognizer.process(InputImage.fromBitmap(bitmap,0)).addOnSuccessListener{result->
   content=(content+"\n"+result.text).trim();busy=false
   if(result.text.isBlank())error=if(arabic)"لم يتم العثور على نص" else "No text found"
  }.addOnFailureListener{busy=false;error=if(arabic)"تعذر استخراج النص" else "Recognition failed"}
 }
 val camera=rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()){bitmap->if(bitmap!=null)recognize(bitmap)}
 val gallery=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->if(uri!=null){busy=true;scope.launch{
  val bitmap=withContext(Dispatchers.IO){try{context.contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=2})}}catch(e:Exception){null}}
  if(bitmap!=null)recognize(bitmap)else{busy=false;error=if(arabic)"تعذر فتح الصورة" else "Unable to open image"}
 }}}
 OutlinedButton(onClick={open=true},modifier=modifier,contentPadding=PaddingValues(horizontal=6.dp,vertical=8.dp)){Text(if(arabic)"إنشاء بالكاميرا" else "Scan by camera",maxLines=2,textAlign=androidx.compose.ui.text.style.TextAlign.Center,style=MaterialTheme.typography.labelMedium)}
 if(open)AlertDialog(onDismissRequest={if(!busy)open=false},title={Text(if(arabic)"مسح النصوص" else "Scan text")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
  Row{FilterChip(arabicMode,{arabicMode=true},{Text("العربية")});FilterChip(!arabicMode,{arabicMode=false},{Text("Latin")})}
  if(arabicMode&&!modelReady){Text(if(arabic)"حمّل ملف اللغة مرة واحدة؛ المعالجة تتم على الجهاز." else "Download the language once; recognition stays on device.")
   TextButton(enabled=!busy,onClick={busy=true;scope.launch{try{withContext(Dispatchers.IO){model.parentFile?.mkdirs();val tmp=File(model.parentFile,"ara.part");try{val c=java.net.URL("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/ara.traineddata").openConnection();c.connectTimeout=15000;c.readTimeout=30000;c.getInputStream().use{input->tmp.outputStream().use{output->val b=ByteArray(65536);var size=0L;while(true){val n=input.read(b);if(n<0)break;size+=n;require(size<20_000_000);output.write(b,0,n)}}};require(tmp.length()>100000);require(tmp.renameTo(model))}finally{tmp.delete()}};modelReady=true}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){error=if(arabic)"تعذر تحميل اللغة" else "Model download failed"}finally{busy=false}}}){Text(if(arabic)"تحميل العربية" else "Download Arabic")}
  }
  Row{TextButton(enabled=!busy&&(!arabicMode||modelReady),onClick={try{camera.launch(null)}catch(e:Exception){error="Camera unavailable"}}){Text(if(arabic)"الكاميرا" else "Camera")};TextButton(enabled=!busy&&(!arabicMode||modelReady),onClick={gallery.launch("image/*")}){Text(if(arabic)"صورة" else "Image")}}
  if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
  Text(error)
  OutlinedTextField(title,{title=it},label={Text(if(arabic)"اسم الكتاب" else "Book title")},singleLine=true)
  OutlinedTextField(content,{content=it},modifier=Modifier.heightIn(min=100.dp,max=220.dp),label={Text(if(arabic)"النص المستخرج" else "Extracted text")})
 }},confirmButton={TextButton(enabled=!busy&&content.isNotBlank(),onClick={busy=true;scope.launch{
  val ok=withContext(Dispatchers.IO){try{val name=title.replace(Regex("[^\\p{L}\\p{N} _.-]"),"_").take(80).ifBlank{"Scan"};File(library,name+"-"+UUID.randomUUID().toString().take(8)+".txt").writeText(content);true}catch(e:Exception){false}}
  busy=false;if(ok){open=false;content="";title="";onSaved()}else error="Save failed"
 }}){Text(if(arabic)"حفظ في المكتبة" else "Save to library")}},dismissButton={TextButton(enabled=!busy,onClick={open=false}){Text(if(arabic)"إغلاق" else "Close")}})
}
