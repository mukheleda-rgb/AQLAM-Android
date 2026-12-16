# Synthetic Word 97 smoke fixture

No real book or third-party fixture is included. `fixture.txt` is original synthetic text.
Generate an equivalent legacy DOC with LibreOffice Writer:

```sh
cd qa/legacy-word
tmp=$(mktemp -d)
soffice "-env:UserInstallation=file://$tmp" --headless --convert-to 'doc:MS Word 97' --outdir "$tmp" fixture.txt
mv "$tmp/fixture.doc" LegacyWordFixture.doc
sha256sum LegacyWordFixture.doc > sha256.txt
rm -rf "$tmp"
```

LibreOffice metadata may vary between conversions. CI uses the checked-in bytes and verifies
their digest rather than expecting deterministic bytes across versions. The UI check asserts
an English body marker, not Arabic rendering or layout fidelity. Run only on a disposable
emulator: the smoke uninstalls the package before each clean install.
