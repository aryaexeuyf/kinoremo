# Police siren audio for Fetchly APK

## Cara pakai file sirine ASLI (wajib)

APK memutar resource ini:

```
app/src/main/res/raw/siren_police.ogg
```

### Opsi A — upload manual (paling mudah)
1. Convert file `.weba` kamu ke `.ogg` (atau `.mp3` lalu rename tidak disarankan).
2. Di GitHub: **Add file** → upload ke path:
   `app/src/main/res/raw/siren_police.ogg`
3. Commit ke `main` → CI build APK otomatis.
4. Nama file **harus** `siren_police.ogg` (huruf kecil, underscore).

### Opsi B — base64 parts
Taruh potongan base64 di folder ini:
`scripts/siren_parts/siren_police.part00.b64`, `part01.b64`, ...
CI akan gabung jadi `res/raw/siren_police.ogg`.

### Catatan
- File di `res/raw/` ikut di dalam APK → trigger sirine **tidak** butuh internet.
- Loop sampai tombol **Sirine OFF** di web.
- Jangan taruh `.b64` di bawah `res/` (AAPT error).
