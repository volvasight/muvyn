# MUVYN

**Move with Music.** A simple, clean, ad-free music player for Android — neon lime on deep black.

MUVYN is a fork of [Spotifry](https://github.com/Alnyz/spotifry) by **Alnyz**, rebranded and
continued as its own project. All credit for the original app goes to Alnyz and the Spotifry
contributors; MUVYN keeps their work under the same licence (see [LICENSE](LICENSE)).

## What it does

- Search and play songs, albums, artists and playlists from YouTube (through
  [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), fetched by your phone
  itself — there is no MUVYN server in between).
- Synced lyrics (word-by-word where available), **automatically translated into your phone's
  language** under each line. Turn it off in Settings → Lyrics.
- Crossfade, skip silence, same loudness for every song, smart shuffle, equalizer.
- Offline saves, music already on your phone, import a public Spotify playlist from a link.
- No ads, no account.

Android first: the desktop and iOS code from upstream is still in this repo but is not built
or released for now.

## Download

Releases are published on this repo's [Releases](../../releases) page. The app checks this
repo (not upstream) for updates.

## Build

Needs JDK 21 and the Android SDK (compileSdk 36):

```sh
./gradlew :app:assembleDebug
```

Release builds use a signing key kept outside the repo
(`~/keys/muvyn-keystore.properties`); without it they fall back to the debug key.

## Licence & disclaimer

MUVYN is free software under the **GPL-3.0** licence, like Spotifry before it.

MUVYN is not affiliated with or endorsed by Spotify, YouTube, Google, JioSaavn or Monochrome.
It may stop working if YouTube changes its systems, and it is not on the Play Store.
