package com.aqlam.reader
import java.io.File
import org.apache.poi.hwpf.HWPFDocument
internal object LegacyWord{
 fun read(file:File,limit:Int):String=try{require(file.length() in 1L..25_000_000L);file.inputStream().use{input->HWPFDocument(input).use{doc->doc.range.text().replace('\r','\n').replace('\u0007',' ').take(limit)}}}catch(e:Exception){""}catch(e:LinkageError){""}
}
