# Duoflix (Android TV / Google TV)

Plays video from a USB stick and draws two subtitle files at once (e.g. Polish + English).

## Version 1.1 (Phase 1: new home and library)
- Left navigation rail: Home, Videos, Folders, USB Drives, Recently Played, Settings
- Home: resume hero, continue watching, storage cards, recently added
- Video grid with thumbnails generated from the files, duration and watch progress
- Folder browser with breadcrumb, sort by name/date/size, subtitle files shown next to videos

## Version 1.2 (Phase 2: Netflix-style player)
- Overlay with gradient bars that fades in and auto-hides; title and "Ends at" time on top
- Seek bar with elapsed and remaining time; play/pause, -10 s, +10 s, previous/next video in the folder
- Speed and audio-track side panels; Subtitles button opens the subtitle settings
- Subtitles lift out of the way while the controls are visible; next video starts automatically

## Version 1.3 (Phase 3: dual subtitles)
- Subtitles button (or Menu key) opens a side panel with Primary / Secondary / Sync tabs
- Per subtitle: on/off, file, font size, color, background opacity, vertical position (0-100%), timing
- Live preview on the paused video while you adjust; the two subtitles are kept apart so they never overlap
- Auto-sync: finds the offset and frame-rate difference between the two files and pairs lines so matching
  dialogue appears and disappears together (SubtitleAligner.kt)

## Version 1.9
- Timing button in the player (also a tab in the subtitle panel). The video keeps playing while you adjust:
  - "Both subtitles" moves the two together; "Primary only" / "Secondary only" move one on top of that
  - Steps of 0.1, 0.25, 0.5 or 1 s; hold for faster; OK sets a row back to 0
  - Timing is remembered for each video, together with subtitle files picked while watching
- Auto-sync to audio: listens for speech in up to 12 minutes of the film and shifts the subtitles to match, including
  files made for another frame rate (SpeechSync.kt, AudioProbe.kt). Works with any audio language. When the match is
  not clear it changes nothing. Needs an audio format the TV itself can decode
- "Match lines to each other" is the former "Auto-sync lines"
- Fixes: changing settings on the Secondary tab no longer jumps to Primary; the preview is centered beside the panel;
  files with the same name in different folders can be told apart; player buttons line up
- Faster: folders and subtitle files are read in the background when a video starts or the next one begins;
  the player saves its position every 30 seconds

## Version 1.8
- Asks for storage access with the normal system dialog first ("Allow ... photos and media"). If videos or subtitle
  files are still missing, Settings > Storage > "Turn on full file access" opens the TV's permission page
- Buttons and control-bar buttons grow inside their own bounds, so a focused button can no longer be cut off
- Settings: focus landing on the section list (opening the screen, restarting after a theme change, rebuilding)
  no longer switches section or jumps to Home; theme changes reopen the same section and setting

## Version 1.7
- Two builds are published in the GitHub release:
  - `Duoflix.apk` targets current Android; it needs "All files access" (TV: Settings > Apps > See all apps >
    Duoflix > Permissions > Files and media > Allow management of all files)
  - `Duoflix-compat.apk` targets Android 10 with legacy storage: the normal permission dialog works on every TV,
    but Android may show an "older version of Android" notice when installing. It installs as a separate app
    (uninstall the other one to avoid two icons)
- Focused buttons are no longer clipped at the screen/row edges
- Smoother, springier animations: focus lift, press dip, fading fills, staggered poster entrance, sliding panels,
  section transitions, player bars that slide in and out

## Version 1.6
- Targets the current Android version (API 34), so the "built for an older version of Android" warning is gone
- File access now uses "All files access". If your TV has no settings page for it, grant it once from a computer:
  `adb shell appops set com.blue.dualsub MANAGE_EXTERNAL_STORAGE allow`
- Settings: OK opens a list to choose from; Left goes back to the section list without changing anything;
  after a change you stay on the same setting
- Subtitles are detected automatically (file name, Subs/Subtitles/Napisy folders, and the language of the text
  for Polish/English); the play screen lets you change either one

## Version 1.5 (test feedback)
- Renamed to Duoflix with the new logo (launcher icon and TV banner)
- Each subtitle owns a fixed two-line slot: when one disappears the other no longer moves
- New play screen when a video is picked: backdrop, resume info, Play / Start over, and the two subtitle
  choices (picked by language from file names, or remembered from last time)

## Version 1.4 (Phase 4: settings)
- Two-pane settings: Playback, Subtitles, Appearance, File browser, Storage, About
- Playback: resume, auto-play next, seek step (5-30 s), control auto-hide time
- Subtitles: preferred primary/secondary language (used to auto-pick files), auto-sync, overlap order,
  and the full style (size, color, background, vertical position) for both subtitles - applied to every video
- Appearance: accent color, poster size, thumbnails on/off
- File browser: default sort, show subtitle files, include internal storage in the library, rescan, clear cache
- Storage: permission status, grant button, app settings shortcut, detected drives

## Player remote
- OK: pause / resume and show controls
- Left / Right: show controls and scrub (hold = faster)
- Up / Down: show controls, then move between seek bar and buttons
- Menu: subtitle settings
- Play/Pause also works while the subtitle panel is open
- Back: close panel, then hide controls, then leave player

Subtitle formats: .srt and .vtt (UTF-8, Windows-1250 and ISO-8859-2 detected automatically).

## Updating
The APK is signed with a fixed key (app/dualsub-debug.keystore), so new builds install over the old one.
