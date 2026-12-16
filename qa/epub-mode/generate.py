import sys
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED, ZIP_STORED

with ZipFile(sys.argv[1], "w") as z:
    def add(name, value, method=ZIP_DEFLATED):
        z.writestr(ZipInfo(name), value, compress_type=method)
    add("mimetype", "application/epub+zip", ZIP_STORED)
    add("META-INF/container.xml", """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
    add("book.opf", """<package version="3.0" xmlns="http://www.idpf.org/2007/opf" unique-identifier="id">
    <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">urn:aqlam:smoke</dc:identifier><dc:title>EpubSpineFixture</dc:title><dc:language>en</dc:language><meta property="dcterms:modified">2026-01-01T00:00:00Z</meta></metadata>
    <manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="first" href="z-first.xhtml" media-type="application/xhtml+xml"/><item id="second" href="a-second.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="first"/><itemref idref="second"/></spine></package>""")
    add("nav.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Table of contents</title></head><body><nav epub:type="toc"><ol><li><a href="z-first.xhtml">Spine First Chapter</a></li><li><a href="a-second.xhtml">Spine Second Chapter</a></li></ol></nav></body></html>""")
    for file, title, marker in (
        ("a-second.xhtml", "Spine Second Chapter", "AQLAMSPINESECOND52"),
        ("z-first.xhtml", "Spine First Chapter", "AQLAMSPINEFIRST41"),
    ):
        add(file, f'<html xmlns="http://www.w3.org/1999/xhtml"><head><title>{title}</title></head><body><h1>{title}</h1><p>{marker}</p>' + ('<p>A synthetic passage for reader position checking.</p>' * 140) + '</body></html>')
