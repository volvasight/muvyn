<div align="center">

<img src="site/img/logo.png" width="96" alt="Logo MUVYN">

# MUVYN

**Move with Music** 🎵

Pemutar musik Android yang simpel, cepat, dan tanpa iklan —
neon lime di atas hitam pekat.

[![Unduh APK](https://img.shields.io/badge/Unduh-APK%20terbaru-C6FF3D?style=for-the-badge&logo=android&logoColor=black)](https://muvyn.abah.ai.id/)
[![Rilis GitHub](https://img.shields.io/github/v/release/volvasight/muvyn?style=for-the-badge&label=versi&color=101014)](https://github.com/volvasight/muvyn/releases)
[![Lisensi](https://img.shields.io/badge/lisensi-GPL--3.0-blue?style=for-the-badge)](LICENSE)

</div>

<p align="center">
  <img src="site/img/vinyl-flac.webp" width="200" alt="Mode Vinyl dengan badge FLAC">
  <img src="site/img/poster-lirik.webp" width="200" alt="Mode Poster dengan lirik">
  <img src="site/img/lirik-chord.webp" width="200" alt="Lirik sinkron dengan chord">
  <img src="site/img/home.webp" width="200" alt="Halaman utama">
</p>

## Ini apa?

MUVYN adalah pemutar musik Android tanpa akun dan tanpa iklan. Cari lagu,
putar, selesai — tapi di balik kesederhanaannya ada lirik sinkron per kata,
terjemahan otomatis, chord gitar di atas lirik, audio lossless, dan tiga
mode tampilan pemutar yang bisa diganti hanya dengan mengetuk artwork-nya.

Semua diambil langsung oleh HP kamu; tidak ada server MUVYN di tengahnya.

**Android saja.** iOS dan desktop tidak (belum?) ada.

## Fitur

### 🎧 Pemutar
- **3 mode player: Cover, Vinyl, Poster** — ketuk artwork untuk berganti mode.
  Vinyl-nya berputar beneran, jarumnya mengikuti progres lagu.
- Portrait dan landscape sama-sama enak; di landscape, ketuk layar untuk
  menyembunyikan semua tombol kecuali seekbar.
- Crossfade, skip silence, loudness normalization, smart shuffle, sleep timer.

### 🎤 Lirik
- **Lirik sinkron per kata** (word-by-word sync) dari belasan sumber,
  hasil pertama langsung tampil, versi per kata menyusul di belakang layar.
- **8 gaya lirik**: Classic, Impact, Night Glass, Pop, Kinetic, Drift,
  Wave, dan Glitch — semuanya beranimasi mengikuti nyanyian.
- **Terjemahan otomatis** ke bahasa HP kamu di bawah tiap baris (bisa dimatikan).
- Lagu dari video musik tetap dapat lirik; kalau sumber lirik kosong,
  caption videonya yang dipakai.
- **Floating lyrics**: lirik melayang di atas aplikasi lain (opsional).
- **Auto-offset**: lirik meleset? MUVYN mendengarkan sebentar lalu
  menyarankan geseran waktunya — kamu yang memutuskan.
- Share lirik jadi gambar atau video pendek.

### 🎸 Chord
- Chord tampil **tepat di atas kata** pada lirik sinkron, chord aktif
  dilingkari dan mengikuti lagu.
- Versi mudah + capo, transpose, ketuk chord untuk diagram fingering.
- 8 sumber chord, bisa dipilih sendiri sumbernya.

### 🔊 Audio
- **Lossless FLAC / Hi-Res** dari beberapa sumber dengan failover otomatis;
  badge kualitas dari format aslinya, bukan karangan.
- **EQ 10-band** parametrik + koreksi **AutoEq** untuk headphone kamu.
- Sound styles: Normal, Sped up, Slowed + reverb, Nightcore, 8D, Konser.
- Spatial/widening, crossfade, output picker.

### 📚 Koleksi & lainnya
- Halaman artis (lagu teratas, album, rilis terbaru), rekomendasi di Home.
- **Radio** internet, lengkap dengan lirik lagu yang sedang diputar stasiun.
- Lagu lokal di HP, termasuk lirik yang tertanam di file-nya (embedded lyrics).
- Import playlist CSV/M3U dan dari link publik.
- Backup & restore pengaturan.
- Update langsung lompat ke versi terbaru dari dalam aplikasi.

## Unduh

- 🌐 **Website**: [muvyn.abah.ai.id](https://muvyn.abah.ai.id/) — tombol Unduh
  langsung mengambil APK terbaru.
- 📦 **GitHub Releases**: [github.com/volvasight/muvyn/releases](https://github.com/volvasight/muvyn/releases)

MUVYN tidak ada di Play Store; pasang APK-nya manual (sideload).

## Build sendiri

Butuh JDK 21 dan Android SDK (compileSdk 36):

```sh
./gradlew :app:assembleDebug
```

Build rilis memakai signing key yang disimpan di luar repo; tanpa itu,
build jatuh ke debug key.

## Credits — hasil comot sana, comot sini 😁

Jujur saja: MUVYN bukan lahir dari ruang hampa. Ini hasil comot sana,
comot sini — ide, cara kerja, dan sebagian kode dari proyek-proyek keren
di bawah ini, lalu diracik ulang jadi satu aplikasi. Terima kasih banyak
untuk semuanya 🙏

- **[Alnyz](https://github.com/Alnyz)** — basis fork-nya. Fondasi aplikasi
  ini karya Alnyz dan para kontributor aslinya (GPL-3.0); MUVYN meneruskan
  dan mengubahnya jadi proyek sendiri dengan lisensi yang sama.
- **Sonora** (GPL-3.0) — ide vinyl berputar dengan tonearm yang mengikuti
  progres lagu.
- **[Mochy Music](https://github.com/realidkroo/Mochy-Music)** (GPL-3.0) —
  auto-offset lirik, cara mengambil data AutoEq, ide embedded lyrics dan
  floating lyrics.
- **Obsidian Music** — inspirasi gaya lirik dan halaman artis (repo-nya
  tertutup, jadi ini murni inspirasi tampilan, bukan kode).
- **ReChord** — ide lossless multi-instance dengan failover.
- **Auvalys** — inspirasi tampilan chord tepat di atas kata.

Sumber data yang dipakai aplikasi:

- **Lirik**: LRCLIB, KuGou, Lastwave, LyricsPlus, BetterLyrics, Portato,
  Unison, lrc.red, NetEase, Deezer, YouTube Music, SimpMusic, dan caption
  YouTube sebagai jalan terakhir.
- **Chord**: Ultimate Guitar, Chords.web.id, ChordIndonesia, Chords.id,
  KompilasiChord, GuitarTuna, ChordYes, Chordtela.
- **Lossless**: instance-instance HiFi API, Monochrome, JioSaavn.
- **Di balik layar**: [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor)
  dan InnerTube untuk katalog, [AutoEq](https://github.com/jaakkopasanen/AutoEq)
  (MIT) untuk data koreksi headphone, Media3/ExoPlayer untuk playback.

Kalau ada yang merasa belum kesebut, itu karena kami lupa, bukan sengaja —
kabari saja, nanti ditambahkan 🤣

## Lisensi & disclaimer

MUVYN adalah perangkat lunak bebas berlisensi **GPL-3.0** — lihat
[LICENSE](LICENSE). Comot sana comot sini pun tetap mengikuti lisensi
masing-masing proyek asalnya.

MUVYN tidak berafiliasi dengan atau didukung oleh Spotify, YouTube, Google,
JioSaavn, atau Monochrome. Aplikasi ini bisa berhenti bekerja kalau YouTube
mengubah sistemnya. Pakai dengan bijak, dan dukung artis favoritmu dengan
cara yang resmi juga ya 💚
