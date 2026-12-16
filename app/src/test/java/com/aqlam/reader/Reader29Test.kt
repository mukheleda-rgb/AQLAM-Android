package com.aqlam.reader
import org.junit.Test
import org.junit.Assert.*
class Reader29Test{
 @Test fun backupPaths(){assertTrue(FullBackup.allowed("bg6"));assertTrue(FullBackup.allowed("fonts/abc.otf"));assertFalse(FullBackup.allowed("../bg6"));assertFalse(FullBackup.allowed("books/book.pdf"));assertFalse(FullBackup.allowed("fonts/../../secret.otf"))}
 @Test fun palmLiteral(){assertArrayEquals("abc".toByteArray(),PalmBook.decompress(byteArrayOf(97,98,99),100))}
 @Test fun palmBackref(){assertArrayEquals("abcabc".toByteArray(),PalmBook.decompress(byteArrayOf(97,98,99,0x80.toByte(),24),100))}
 @Test fun palmSpace(){assertArrayEquals(" A".toByteArray(),PalmBook.decompress(byteArrayOf(0xc1.toByte()),100))}
}
