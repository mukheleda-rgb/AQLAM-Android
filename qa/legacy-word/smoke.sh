#!/usr/bin/env bash
set -euo pipefail
apk="${1:?APK required}"
dir="$(cd "$(dirname "$0")" && pwd)"
pkg=com.aqlam.reader
( cd "$dir"; sha256sum -c sha256.txt )
adb uninstall "$pkg" >/dev/null 2>&1 || true
adb install "$apk"
adb shell appops set --uid "$pkg" MANAGE_EXTERNAL_STORAGE allow
adb shell appops get --uid "$pkg" MANAGE_EXTERNAL_STORAGE | grep -qi 'allow'
adb shell mkdir -p /sdcard/Download
adb push "$dir/LegacyWordFixture.doc" /sdcard/Download/LegacyWordFixture.doc
fixture="$(mktemp --suffix=.docx)"
trap 'rm -f "$fixture"' EXIT
python3 - "$fixture" <<'PYDOCX'
import sys
import zipfile

paragraphs = '<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>First Chapter</w:t></w:r></w:p>'
paragraphs += '<w:p><w:r><w:t>AQLAMFORMATTEDFIRST</w:t></w:r></w:p>'
paragraphs += ''.join(
    f'<w:p><w:r><w:t>Formatted document paragraph {i} with some body text.</w:t></w:r></w:p>'
    for i in range(30)
)
paragraphs += '<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Second Chapter</w:t></w:r></w:p>'
paragraphs += '<w:p><w:r><w:t>AQLAMFORMATTEDSECOND</w:t></w:r></w:p>'
with zipfile.ZipFile(sys.argv[1], "w") as archive:
    archive.writestr("word/document.xml",
        '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
        '<w:body>' + paragraphs + '</w:body></w:document>')
PYDOCX
adb push "$fixture" /sdcard/Download/WordFormattedFixture.docx
adb shell input keyevent 82
adb shell am start -W -n "$pkg/.MainActivity"
python3 "$dir/assert_reader.py"
