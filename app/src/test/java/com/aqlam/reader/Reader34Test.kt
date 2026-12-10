package com.aqlam.reader
import org.junit.Assert.*
import org.junit.Test
class Reader34Test{
 @Test fun foldBounds(){assertEquals(0f,ReaderMath.foldWidth(0f,100f),.01f);assertEquals(48f,ReaderMath.foldWidth(.5f,100f),.01f);assertEquals(0f,ReaderMath.foldWidth(1f,100f),.01f)}
 @Test fun trailingBytes(){assertArrayEquals(byteArrayOf(65,66),PalmBook.stripTrailing(byteArrayOf(65,66,0x81.toByte()),2));assertArrayEquals(byteArrayOf(65,66),PalmBook.stripTrailing(byteArrayOf(65,66,0),1))}
 @Test fun primaryFormats(){assertTrue("doc" in BookFormats.defaults);assertTrue("azw3" in BookFormats.defaults);assertTrue("djvu" in BookFormats.pending)}
}
