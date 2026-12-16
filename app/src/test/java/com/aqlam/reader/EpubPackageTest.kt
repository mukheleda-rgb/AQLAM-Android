package com.aqlam.reader
import org.junit.Test
import org.junit.Assert.*
class EpubPackageTest{
 @Test fun localPaths(){assertEquals("OPS/chapter.xhtml",EpubPackage.resolve("OPS/package.opf","chapter.xhtml"));assertEquals("cover.png",EpubPackage.resolve("OPS/package.opf","../cover.png"))}
 @Test fun externalPaths(){assertNull(EpubPackage.resolve("OPS/package.opf","https://example.com/book"));assertNull(EpubPackage.resolve("OPS/package.opf","//example.com/book"))}
}
