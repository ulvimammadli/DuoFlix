# DualSub Player (Android TV / Google TV)

Plays video from a USB stick and draws two subtitle files at once (e.g. Polish + English).

## Version 1.1 (Phase 1: new home and library)
- Left navigation rail: Home, Videos, Folders, USB Drives, Recently Played, Settings
- Home: resume hero, continue watching, storage cards, recently added
- Video grid with thumbnails generated from the files, duration and watch progress
- Folder browser with breadcrumb, sort by name/date/size, subtitle files shown next to videos

## Player remote
- OK / Play-Pause: pause / resume
- Left / Right: seek 10 s (hold = 60 s)
- Up (or Menu): settings
- Down: show time
- Back: leave player

Subtitle formats: .srt and .vtt (UTF-8, Windows-1250 and ISO-8859-2 detected automatically).

## Updating
The APK is signed with a fixed key (app/dualsub-debug.keystore), so new builds install over the old one.
