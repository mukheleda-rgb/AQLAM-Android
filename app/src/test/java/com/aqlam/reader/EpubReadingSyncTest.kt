package com.aqlam.reader

import org.junit.Assert.*
import org.junit.Test

class EpubReadingSyncTest {
 @Test fun paragraphsAndHeadingsKeepStableOffsetsWithoutImagePlaceholders() {
  val raw = "\n Chapter One \n\n First \uFFFC paragraph. \n\n Second paragraph. \n"
  val headingStart = raw.indexOf("Chapter")
  val result = normalizeEpubChapter(raw, listOf(EpubTextSpan(headingStart, headingStart + "Chapter One".length)), 100)
  assertEquals("Chapter One\n\nFirst paragraph.\n\nSecond paragraph.", result.text)
  val heading = result.headings.single()
  assertEquals("Chapter One", result.text.substring(heading.start, heading.end))
 }

 @Test fun chapterAndFractionRoundTripAcrossExistingCharacterPages() {
  val text = "a".repeat(1800) + "\n\n" + "b".repeat(3900)
  val indexed = EpubTextIndex(text, listOf(EpubTextChapter(0, 0, 1800), EpubTextChapter(1, 1802, 5702)), emptyList())
  val absolute = 1802 + 3900 / 2
  val fromWeb = indexed.absoluteAt(EpubLocation(1, .5f))
  assertEquals(absolute, fromWeb)
  assertEquals(2, fromWeb!! / EPUB_PAGE_CHARS)
  assertEquals(EpubLocation(1, .5f), indexed.locationAt(absolute))
  assertEquals(5701, indexed.absoluteAt(EpubLocation(1, 1f)))
  assertNull(indexed.absoluteAt(EpubLocation(3, .5f)))
  assertNull(indexed.absoluteAt(EpubLocation(1, Float.NaN)))
 }

 @Test fun nonreadingMarkupIsNotNarrationAndBoundedTextAvoidsSplitSurrogates() {
  val html = "<html><head><title>Hidden</title></head><body><h1>Chapter</h1><script>ignored()</script><p>Text</p></body></html>"
  val renderedSource = readableEpubHtml(html)
  assertEquals("<h1>Chapter</h1><p>Text</p>", renderedSource)
  val clip = normalizeEpubChapter("abc😀z", emptyList(), 4)
  assertEquals("abc", clip.text)
 }
}
