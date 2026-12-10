package com.aqlam.reader
internal object BookFormats {
 val primary=listOf("epub","pdf","mobi","azw","azw3","fb2","txt","djvu","docx","doc")
 val defaults=primary.toSet()
 val secondary=listOf("html","md","csv","json","log","tsv","cbz","cbr","rtf","xhtml")
 val all=defaults+secondary
 val pending=setOf("azw3","djvu","doc")
 fun normalize(extension:String)=when(extension.lowercase(java.util.Locale.ROOT)){"htm"->"html";"djv"->"djvu";else->extension.lowercase(java.util.Locale.ROOT)}
}
