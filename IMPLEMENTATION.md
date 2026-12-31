# Allowlist Browser: this implementation

The choices this version makes. The purpose, values and requirements are in
[CONCEPT.md](CONCEPT.md); anything here can be done differently without changing what the
Allowlist Browser is.

## One-time address timers

`AccessTimers` uses the same trusted UTC sample as schedules. `allow-until` is a
separate app-private record. `ListFile` omits it and refuses to import it. A timed
block reuses the address pause records. Pruning drops deadlines only and never
writes back the list from the start of a timer. A permanent block cancels any grant
it fully covers. A shorter overlapping pause leaves a longer grant counting down.

`Policy` checks the clock on each decision. The guard skips caching. `GeckoConfig`
adds the grant's network hosts and companions only in a time-conditional branch,
after matching denials. `MainActivity` checks the nearest deadline as well as the
minute boundary and rechecks open pages, frames, players and downloads. Already
exported files remain outside browser control. Temporary permissions count as
listed, like permanent entries, while applicable. Assigned groups still charge time.
If access continues only through general access, charging switches to that group.
Without network time a grant cannot open a page and a block cannot expire.

A timer code is never an Admin unlock. `TimerApproval` includes the action,
address, previous deadline and selected minutes in a local reservation digest.
The single-use interval and retry state are shared with existing host and zone
approvals. The app rechecks the current rule and requires the expected deadline.
The partner still needs to confirm the intended scope and duration directly.

## Desktop display and suggested files

`DesktopFrame` measures a wide 16:9 GeckoView only in the optional game view. A centered
uniform scale fits inside the available space. Two fingers cancel the first touch and
control a bounded transform. Android inverts the child matrix for one-finger game input.
Rotation and fit belong to the live tab. A full-screen handoff carries those choices
and suspends video cropping. Normal browsing retains Gecko's default input and layout.

`SiteFiles` offers exact resource hosts after an Admin review. Selection produces ordinary
`with` entries, with the same guard, block list, backup, and removal behavior as manual
entries. Sites or pages must already be listed. Helpers cannot open pages or frames.
A suggestion can cover subdomains (`*.pv-cdn.net`, where Prime Video names a new host for each
viewer) only on a domain that serves one company. Shared delivery domains such as `akamaized.net` are never
offered. Checked signed out on 2026-12-29: Prime Video's trailers need all four of its hosts, and
amazon.com isn't offered the film hosts. In Allowlist only it also passes through amazon.com to sign
in. The pages `www.amazon.com/ax` and `www.amazon.com/ap` were enough to open it signed out.

## YouTube permissions

Admin reviews the visibility setting and file choices in one dialog. Confirming a
new YouTube entry saves that address, its optional timer and the checklist together.
Cancel saves nothing. Settings rechecks the current list, request and unlocked
session before applying. One-time PIN and authenticator approvals use the saved
file choices and cannot edit the shared checklist.

`youtube-files` stores known IDs or `none`. Omission preserves the original video
stream and four companion paths. `YouTubeFile` defines the scopes used in the UI,
Admin review, network host list, timed grants and request checks. The original
five permissions work with embedded players. New permissions require an approved
YouTube top-level address within that grant. They provide resources only. A page,
frame or download still needs its own permission. General access and independent
permissions still apply.

On a listed page, Blocked › Review files sends the saved owner and up to 200
exact refused resource hostnames to the private Settings activity. Frames and
CAPTCHA stay in their separate controls. Unknown hosts start unchecked, and
the review never expands a restricted YouTube path to its entire host. Selecting
a reported host adds an ordinary owner-scoped extra.

## Build checks for YouTube

Every Android build runs `:app:checkYouTubeFocus` through `preBuild`, even when the APK
is already up to date. Install Node.js (tested with Node 24) and Chromium or Chrome.
Use `CHROME_BIN` for a different executable location. No npm packages are needed.

The test runs the opt-in script with simulated navigation, then checks rendered desktop
and mobile fixtures in a temporary headless profile. An online build also opens a public
mobile watch page and a search for cooking while signed out. It compares visible controls,
recommendations, comments and Shorts before and after applying the packaged CSS.
The Shorts fixture checks the playback timer, taps, gestures, captions, Android messages
and returning to a channel. The live test checks that the mobile player, creator,
title and swipe layer stay visible when the buttons disappear.
Detected regressions fail the build. Inconclusive live checks print a warning.
`./gradlew --offline` skips the public pages. Use
`REQUIRE_LIVE_YOUTUBE=1 ./gradlew :app:checkYouTubeFocus` to require a live result.
These checks cannot cover every signed-in layout, region or YouTube experiment.

## Scrolling and gesture navigation

Keep GeckoView at the height of the available window throughout a scroll. Moving the
top bar by changing layout margins used to show a strip of the window background at
the bottom until Gecko painted a larger frame. `BrowserScroll` now moves the bar and
uses Gecko’s dynamic toolbar clipping to tell the page how much is visible. Only the
top bar also moves the page. The full-screen video handoff clears the toolbar height.

On Android 10 and later, web content can draw under the gesture line. The address
bar, tab list, new-tab page and notices keep their bottom padding. Keyboard, cutout
and navigation button insets still reserve space for the whole browser.

## Settings and request handling

The settings catalog uses static control names. Results open the normal screen, including
the usual PIN prompt. Request titles and reasons are optional, single-line, untrusted
metadata in `detail` records. They cannot grant access. A read-only Admin visit checks
the requested scope and blocks on every navigation, including redirects. Android fetches
the document separately over HTTPS. The view rebuilds links locally and never creates
a Gecko tab, adds a host or relaxes the connection rules. `Request.visitProblem` checks
the initial address and each destination independently of general access hours. The
review shows the affected host and pause deadline or the reason a preview failed.

Optional site approvals use RFC 6238 with a random 160-bit key, SHA-1, six digits and a
30-second period. The partner enters a manual Base32 key. The app verifies a code and
imports the key into Android Keystore. The pairing code is consumed. A code reserves
one pending host, timer action or zone choice for that interval. The interval is consumed before the edit.
PIN and code retry delays are separate. No authenticator key or retry state is exported.
A standard time code carries no address, so the partner must verify the host separately.

`AdminReview` stores aggregate elapsed time by group, a running daily peak and the
latest 200 agreement changes. Groups without caps are included. A full unlock snapshots
the previous period and starts a new one. No browsing events, request notes or codes
are included. The active daily limits continue across unlocks. Both period files use
structured totals and change records. `ReviewPage` groups changes by date and uses a
table or stacked rows for time. Admin sees current overlaps above the frozen period,
including scheduled blocks and future pause deadlines. Temporary page conflicts
leave only a host in the change log.

## Tabs and Reader

The desktop switch in `BrowserMenu` updates both user agent and viewport on the
current Gecko session, then reloads it through the normal access checks. The
`desktop` preference initializes new tabs. The selected-tab file has an optional
final line of desktop flags in saved tab order, independent of preview IDs.
Restoration uses the original indices before filtering blocked tabs. The same URL
can be open in both modes. Temporary tabs never enter these files.

`Ui.newTabButton` supplies the same artwork and tap feedback in Tabs and the page menu.
`TabRow` draws the selection mark and separators inside each row. Reordering still counts
one child per tab. Address-bar swipes and the list use the existing stored order. A hold
preview uses the shortened address only for regular tabs with an allowed URL.

`TabPreviewFeature` copies a regular tab's opening web surface after content paint and
before the user touches the page. It retries blank surfaces briefly. The top-frame
script checks for sensitive forms and edits before and after the copy. Its preview
reply carries only a decision, address and request ID. The current document, address
and access rules are checked again before using the pixels. Temporary tabs are excluded.

`SavedPreviews` keeps encrypted thumbnails by default when regular tabs and site data
survive restarts. One worker serializes JPEG compression, Android Keystore access and
file operations. `PreviewFiles` uses AES-256-GCM with a fresh provider-generated IV and
authenticates the opaque tab ID, exact address and capture time. Files live in the app's
no-backup directory. A failed key or decode operation leaves the tab usable. The first
line of `selected-tab.txt` still holds the selection. Further lines carry IDs in tab order.
After each save, only the 20 newest captures remain. Removing an old picture also evicts
its memory copy. Startup removes orphans and expired pictures. A hold can show a saved
preview for an allowed address before loading the page. Reopening a tab preserves the original
timestamp. Reads reject pictures seven days old or dated in the future.

The eight-image memory cache clears on screen off or after 15 minutes away. A hold can
load one eligible picture from disk again after unlock. Disabling saving, clearing
history or clearing site data invalidates queued captures and clears both caches.

For automatic Reader, `documentReady` waits for both a successful first load and its
committed address. `PagePorts.afterLoad` retries briefly while the script connects or
reading text appears. A form or video refusal ends the retries. Navigation, touching
the page or switching away prevents a late reply from opening over another document.

`ReaderSpeechBar` adds a command to Reader’s native selection menu. It highlights an
absolute range in the existing styled text without moving the Copy selection. The Android
[speech progress callback](https://developer.android.com/reference/android/speech/tts/UtteranceProgressListener#onRangeStart(java.lang.String,int,int,int))
reports offsets within one utterance when the engine supplies timing. Until then,
`ReadAloud` uses sentence or short passage boundaries for highlighting and resuming.
Callbacks from an old utterance are ignored after a restart, pause or speed change.
Opening the phone’s speech settings releases the voice and keeps Reader paused in memory.
Returning rechecks the page before the user can resume. Only the speed is saved for speech.

## Platform

- **Android 8.0 and later**, aimed at GrapheneOS phones without another browser. Kotlin, no
  Google Play services.
- **Engine:** Mozilla's GeckoView (the engine of Firefox for Android), bundled from Mozilla's
  own build, so the app needs neither the System WebView nor another browser. Release builds go
  through R8, which drops unused Java and Kotlin code and shortens internal names; the native
  engine is unchanged.
- **Sign-in forms.** Both editions exclude the Google Play services FIDO client. Before the
  first page loads, `GeckoConfig` disables WebAuthn and conditional passkey suggestions.
  Otherwise a sign-in form such as Amazon’s can trigger `WebAuthnTokenManager` while checking
  for passkeys and crash the browser on the missing FIDO `Algorithm` class. Email and password
  fields still work under the usual site rules. Passkeys require a browser with a passkey provider.
  `GeckoConfigTest` scans the GeckoView classes for any new use of Google Play services outside
  the two reviewed WebAuthn classes. The emulator check also compares the browser’s process ID
  before and after the run and checks the Android crash buffer for the browser and its children.
- **Editions:** `public` (app ID `io.github.god_is_my_judge.allowlist`, signed with the release
  key) is what's published. `personal` (`com.example.allowlistbrowser`) is the author's own phone
  build.

## How "only what's chosen opens" is enforced

Three layers, so a gap in one is covered by another:

1. **Page loads:** every navigation (typed, link, redirect, new window) is checked in
   `MainActivity` before GeckoView loads it.
2. **Every other request:** a small built-in WebExtension, the guard (`assets/guard/`), asks the
   app about each request (pictures, scripts, frames, fetches, WebSockets) and blocks what isn't
   allowed. Its answers are cached per page.
3. **Every connection the engine opens:** a proxy auto-configuration script, fixed when the engine
   starts (`GeckoConfig`), sends anything not on the list to a dead end, including the engine's
   own background connections.

Nothing loads until the guard is running (fail closed). Changes that need the engine to reach a
new host restart it.

The same extension carries a **page script** (`assets/guard/page.js`, a content script in each
page's top frame). It never decides what loads. When the page has loaded it opens a port to the app
for that tab only (`PagePorts.kt`, permission `nativeMessagingFromContent`), and reads the page only
when the app asks: for Reader view (the article's blocks and runs, each with its size and style) or
for Find across tabs with Pattern (the page's visible text). It makes no requests, and the page
can't see or call it. Manual Reader can fall back to the engine's plain-text extraction.
The optional automatic Reader asks once for the first page of a new tab, waiting for a
background tab to be selected. It requires a matching session, document, address and
readable content before opening. The page script skips forms with visible sign-in fields,
videos, active editors and pages with little text. A failed extraction leaves the page alone.

**Theme** follows the system by default. `BrowserTheme` combines the saved mode with
the phone’s night setting and the separate `pure-black` switch. A new installation or an
existing system choice uses pure black in dark mode. Older explicit Dark and Pure black
choices keep their previous colors. Light hides the switch and keeps its value. GeckoView
receives the selected system, light or dark preference. The optional website filter below
applies only while the browser is pure black.

**Pure black website backgrounds** use a separate content script. `OledBackgrounds` sends
the chosen cutoff to each frame. `oled.js` checks solid backgrounds locally and marks eligible
elements for `oled.css`. The stylesheet loads with the script. The main document starts
early, with a second registration at document end for frames and a guard against duplicate
connections. When enabled, the filter rechecks the page after navigation, returning to a tab
and the end of a background color transition. Images, gradients and translucent layers retain
their original colors.

**Google Safe Browsing** (`SafeBrowsing.kt`) is offered only in builds with the makers' own Google
API key (`~/.allowlist-release/safebrowsing-key`, read at build time; the engine's built-in key is
Mozilla's). Settings › Browser › Privacy has one switch per browser mode (`SafeBrowsing.pref`),
each keeping its own choice; unset, it's on while general access is set and off with Allowlist only
(`SafeBrowsing.on`). A choice saved with the earlier single switch seeds both (`SafeBrowsing.saved`). The general access confirmation shows its notice first, with a
ticked box that saves "off" when unticked (Google asks that people see the notice before it's
on), and the after-wait **General access is set** screen says it's on. On, the engine uses Google's Safe Browsing v5 in local-list mode only
(v4 ends 2027-03-31; Firefox made the same move in Mozilla bug 1999969): it downloads hash lists,
checks addresses on the phone, and confirms a match with a short hash prefix. Real-time lookups
and the global cache that serves them stay off. The proxy script then also admits `safebrowsing.googleapis.com` for the engine's own
connections (pages there still need the list). Off, the phishing and malware lists don't
download at all; the engine's defaults would otherwise fetch them. A stopped page closes its
session and shows a hedged warning with "Advisory provided by Google", with no way past it.

## Choices

- **First install.** The personal edition waits 48 hours. The public edition opens immediately.
  `WAIT_ON_FRESH_INSTALL` selects this behavior independently of the recovery wait.
  `Waiting` and `CountJob` count time with the phone on. Changing the date can't shorten it.
  During a wait, only the built-in starting list (`StarterList`) opens.
- **PIN:** 4 to 8 digits, PBKDF2-SHA256 with a salt (`Pin`). Wrong tries wait 30 seconds, doubling
  up to an hour, on elapsed time.
- **Settings:** the overview links to Admin, Browser, Allowlist, Block list and About and licences.
  Allowlist holds Ask for a site and shows how many requests are waiting. Admin shows the PIN prompt until unlocked, then links to Browser mode, Requests,
  Time groups, Site rules and PIN (`SettingsActivity.Screen.admin`). Opening an Admin screen
  while locked, including after Android restores the activity, shows the PIN prompt in its place.
  Unlocking permits edits across all screens until Settings closes or Lock is pressed. Choosing a
  general-access group in Browser mode clears the manual pause. A pause or resume made there is
  picked up when the browser returns to the foreground (`MainActivity.takeListChanges`), which
  restarts the engine with the new restriction. Order for newly added domains and pages is recorded separately from visit counts.
- **Block list** shows the actions returned by `Settings.blockListActions`. Both respect
  the PIN policy. Pause offers the current site, host or page plus eligible time groups.
  The allowlist menu can pause an accessible entry without a tab. Block also accepts a typed address. While Admin is locked
  saved block names start folded. Showing them is local to that visit. Active pauses
  stay visible. The short verse below the list uses the existing CSB attribution.
  **This site** uses `WholeSite.of` and includes subdomains. **This host**
  keeps the exact hostname, including `www`. Only the host shortcut appears if the wider
  site is ambiguous. **Enter an address** accepts individual page and item rules.
  The Settings intent carries a normalized host separately from the sanitized page used
  to find its schedule. Both durations recheck `userMayBlock` or the Admin session on
  confirmation. Overlapping allow rules stay saved behind a separate override prompt.
  `Policy.pauseEnd` finds the current page’s next closed-to-open transition and offers
  local midnight for continuously available listed addresses. Confirmation saves an
  absolute deadline independent of later schedule edits. Block instead replaces the
  matching pause with a lasting block while preserving allow rules and assignments.
  The `block-site-until` record stores the deadline and a host or wildcard site.
  `block-until` uses the sanitized page target. `block-item-until` keeps an explicitly
  allowed item selector when a page shortcut would otherwise remove it.
  Temporary rules coexist with weekly ones. The
  request guard and engine proxy check host deadlines before allowing general access.
  Expired blocks drop out on read and are pruned on the next save.
- **List file:** Markdown with fenced `allowlist` blocks (`ListFile`), so it can be read and edited.
  Backup on either list screen exports and imports it. Importing reads the picked file at once and needs the
  PIN; if Android rebuilt Settings behind the file picker (which locks it), the file is held and
  the PIN asked for, never dropped. Adding selected entries is the default. Replacing the
  lists and rules requires a separate confirmation. List files may be up to 1 MB.
- **Bookmarks in the list file (0.9.16):** a fenced `bookmarks` block, one per line (the address with
  spaces as `%20`, a space, the name). Backup's **Include bookmarks (N)** box, shown when there are
  bookmarks, is ticked by default and remembered (`backup-bookmarks` preference). On import, a copy
  with bookmarks adds **Also add its N bookmarks** (ticked for Replace) under the list choice. They merge by
  address (`Bookmark.merge`), so none here are removed or duplicated. The browser rereads
  `bookmarks.txt` on resume, so its next bookmark change can't overwrite the imported ones. Earlier
  versions skip the block, since they only open blocks fenced `allowlist`.
- **Daily time limits.** The PIN-protected Time groups editor saves the group name, minutes
  per day, warning minutes and a stable UUID in a tab-separated `group-limit` or `group-limit-off`
  record. The old `daily-limit` entry format migrates to a separate group or reuses a solo
  schedule. It keeps the previous hours and consumption without extending the limit to other
  entries or general access. A zero warning is silent.
  `DailyLimits` charges elapsed time once per matching group across visible pages and playing
  media, including picture-in-picture. Off-list pages consume the general-access group's
  minutes. Listed members still count during a general access pause. At the cutoff, `Policy` closes that
  route to general access while preserving unrelated listed pages and their helper hosts.
  An overlapping site and page can belong to different groups. Both restrictions apply.
  `daily-time.txt` stores the budget date and zone, group IDs, totals and warning thresholds.
  On a zone change, first check for midnight in the previous zone, then carry remaining
  consumption into the new local day. Legacy records use their date until the first save.
  The browser saves when leaving a group, at warnings and cutoff, and every 15 seconds during
  use. Elapsed time starts fresh after a process restart, with saved totals retained. The
  guard checks the current limits on each request. At cutoff the same session teardown as
  weekly hours stops media. The next opening accounts for both local midnight and weekly rules.
  A saved date later than today's means the clock was ahead and has been put right: the totals stay.
- **Settings during playback (0.9.65).** Settings notifies open browser activities on the main
  thread after saving a list or pause or turning downloads off. Each activity flushes usage and
  checks its open tabs, frames and download against the active rules and any tighter saved rules.
  While Settings stays in front, `OpenPageAccess` also checks new guard requests against both
  policies. The usual reload applies broader permissions and refreshes the engine filters.
- **Replacing the list with a copy (0.9.65).** The confirmation lists what the copy changes
  (`AdminReview.changes`, the same lines as Since last Admin login), since the file may be old or
  edited by hand. A group with the same name keeps its limit ID (`Settings.keepingLimitIds`), so
  the minutes used today still count. The PIN, today's minutes and the time zone aren't in a copy.
- **Protected video and music (0.9.66).** GeckoView asks for
  `PERMISSION_MEDIA_KEY_SYSTEM_ACCESS` on each page that wants Widevine. `sitePermissions` denies
  everything else, and this one too unless `OpenPageAccess.allowsProtectedVideo` finds the top page's
  site in `Settings.protectedVideo` and the page itself is open now. A frame counts as the page
  around it, as the engine reports it. Temporary tabs and temporary site data are always refused,
  so a session meant to leave no trace never starts Android's Widevine setup. The permission is one line per site with the day it was
  allowed (`protected-video *.example.org<TAB>2026-12-29`), saved with the list and named in
  `AdminReview`. **Add** in Import leaves it out; **Replace** shows it before it applies. The question
  appears once per site while the browser stays open, because players often check for support on
  every page. `ProtectedVideo.notice` says what the site and Google receive, unfolded, in all three
  places a site can be allowed: the PIN screen, Site rules and **Replace** in Import (from 0.9.69).
  The PIN screen receives the site alone, compares it again when the PIN is right, and
  approves nothing else. Taking the permission back reloads the page, which stops the film.
  - The engine asks Android for the software level (L3), so a service may limit the picture quality.
  - The engine gives Widevine a random ID per origin (`media.eme.mediadrm.origin-id.enabled`, on by
    default on Android), kept in the profile's `enumerate_devices.txt`. On the emulator, two allowed
    sites had different IDs, a refused site had none, and Clear cookies and site data removed them.
  - Android's Widevine setup is a direct connection from the app to Google. It doesn't pass through
    the proxy script, so `privacy.html` and the PIN screen say so.
  - The Android 17 emulator image can't play protected films from an app that targets API 37:
    its SELinux policy stops the Widevine service from reading the app's shared memory
    (`avc: denied … EncryptedLinearInputBuffers … tclass=memfd_file`). For a playback test there, use
    `adb root` and `setenforce 0` after each boot, on the emulator only. If a phone shows the same
    message, `targetSdk` 36 is the thing to try.
- **Languages (0.9.67).** `assets/languages/en.json` lists every interface line; each other file
  holds the translations in the same order, with one 84-passage Bible selection and its notice.
  A file whose `revision` differs isn't used. The phone's language or the one chosen in Settings
  decides. AI translated the lines, so every file opens with an `about` field saying so, and the
  picker and About show the same note. A line that couldn't be trusted stays in English. Words
  that reach the rules, the PIN check or saved lists are never translated.
- **Nothing over Settings (0.9.66).** `HIDE_OVERLAY_WINDOWS` lets Settings and the PIN screen hide other
  apps' floating windows on Android 12 and later. Older versions have only `filterTouchesWhenObscured`,
  which would lock out people who use a screen dimmer, so it isn't used.
- **Pages inside pages (0.9.65).** A video embedded in an article spends its own site's minutes and
  follows its own site's hours. The guard's `embed.js` runs in every inner page and stays connected
  (`EmbeddedPages`) while the list has any schedule. It reports when something in it plays, and
  when it was tapped, scrolled or typed in within the last minute, so one that just sits in an
  article costs nothing. `updateDailyTime` adds those addresses to the tab's own. When `Policy`
  stops allowing the inner page (a limit, weekly hours, or Back bringing an old page out of memory),
  `closeEmbedded` tells it to stop and go to about:blank, and the outer page stays. If it's still
  there after three seconds the tab reloads, and the guard refuses that part.
- **A blocked page's other addresses (0.9.65).** `Pages.restricts` compares paths without regard
  to capitals and hosts through `SamePage.host`, which drops labels that only pick a version of a
  site (www, m, mobile, touch, amp, old, new, np). A YouTube video is matched by its ID, wherever it is in
  the address (watch, embed, live, shorts, youtu.be, youtube-nocookie.com, a playlist parameter).
  Hours, limits and pauses on a page use the same test. Approvals don't: `Pages.allows` is exact.
- **Group pauses.** A `group-pause` record holds a deadline in epoch milliseconds or
  `admin` for explicit resumption, followed by a tab and the group name. Pauses are
  attached to the group through edits and renames. `grantsAccess` checks the pause
  for both listed members and general access. Timed blocks use the unmodified weekly
  hours. The proxy uses the same distinction. Expired pauses drop out on reading or
  saving a list. The start and end of a manual pause leave the daily limit ID intact.
- **Weekly schedules:** `TimeWindow` provides the same weekday and minute ranges to the Kotlin
  policy and the host-level proxy script. The engine guard checks each
  request against the current time when entries have assigned hours. Living tabs are checked at
  minute boundaries while the process runs, when Android reports a clock or time zone change, and
  on return to the browser. A new request is checked even if Android delayed a timer.
  Closing a restricted tab stops playback and removes its back/forward history.
- **Network time.** `BrowserClock` reads Android's network clock on API 33+ and keeps a
  UTC sample with elapsedRealtime and the boot count. The same boot can reuse the sample
  across process death. A missing boot count limits reuse to this process. A bounded HTTPS
  HEAD to www.gstatic.com/generate_204 can supply a missing sample. No redirect is followed.
  Until the first reading, scheduled access, pauses, timed blocks and authenticator approvals
  stay restricted. The browser keeps daily totals untouched. The 48-hour wait and PIN retries
  retain their independent elapsed clocks. This addresses ordinary phone setting changes.
  The latest known time is kept across restarts. Android's network time isn't authenticated, so a
  first reading after a restart from more than two minutes before it is refused, and the HTTPS check,
  which is, decides (`TimeSample.wentBack`). A false time that runs ahead isn't caught.
  If no reading arrives within four seconds of starting, the browser opens with timed entries
  closed and restarts its engine once there is one.
- **Time zone.** The fixed default copies Android's zone once. Detect once and Follow my
  location request foreground coarse location and consult the bundled grid in `ZoneMap`.
  The travel option checks with active schedules about every 30 minutes of foreground use.
  Mock readings, stale fixes and ambiguous boxes keep the saved zone. Changing modes or
  choosing another zone requires Admin and a single-use code when paired. Automatic travel
  updates use the existing consent. No coordinates are stored by the app.
  To regenerate the separate ODbL database, install pyshp 3 and rasterio 1.5, download
  [timezones.shapefile.zip from 2026f](https://github.com/evansiroky/timezone-boundary-builder/releases/tag/2026f)
  and run `python3 tools/build-zone-map.py timezones.shapefile.zip`. See NOTICE.
- **Proxy.** Gecko's startup PAC has no Android elapsed clock. `ProxyTime` corrects its Date
  and uses UTC fields with the schedule zone's offset transitions. A significant display
  clock change or a new schedule zone rebuilds it. The page and request checks independently
  use elapsed time. A skipped hour advances to the next valid opening, and the first
  occurrence of a repeated hour counts.
- **Pause and resume (0.9.57):** anyone can pause general access from Settings, in one of
  three ways (`GeneralAccessPause`): **until the next opening** (offered while general access is
  open; general access returns at the group's next scheduled opening, `UntilOpening`), **until PIN
  entry** (the next correct PIN entry resumes the schedule, `UntilPin`), or, when Admin › Browser
  mode's **Require the PIN for a manual resume** is off, **until manually resumed** (`Manual`).
  A timed pause can be changed to a PIN pause at any time, and a PIN pause can't be shortened
  without the PIN. The proxy script honours a timed pause by itself (`GeckoConfig.pac` opens the
  group's hours only after the pause's end), so it ends on time without a restart. Stored as text;
  0.9.56's true/false still reads, and anything unreadable counts as a PIN pause (fails closed).
  The first pause dialog lists these choices. Only the next-opening choice leads to a second
  confirmation, which repeats the opening time and rechecks the schedule before saving.
- **Downloads:** on unless turned off (`Store.webDownloadsEnabled`; an unreadable file counts as
  off), and only from addresses that open because they're on the list (`Policy.allowsDownload`:
  listed, and not blocked or outside their own hours), never from those that open only through
  general access. The same check gates saving a copy. Anyone can turn downloads off in Settings &
  More › Downloads, after a confirmation. Turning them on there while locked opens the PIN prompt,
  which says it's for downloads, and the right PIN turns them on and returns with Admin still locked;
  Back discards it.
  Admin › Site rules has the same switch. A file from the page in front of the person that won't
  save says why (`BrowserDownloads.offer`).
  The same schedule checks that close pages cancel pending confirmations and transfers. A worker
  checks `DownloadAccess` on both sides of each read. The main thread checks access again before
  publishing a result. Cancellation lasts for that request, even if the site later reopens.
  The first `DownloadFiles` for each directory in a process clears abandoned staging files.
- **Load bar:** `LoadBar` draws the bar; MainActivity says what it stands for. A load asked for in
  the current tab (typed, bookmark, History, a link opening a new tab) shows at once at
  `LoadBar.REQUESTED` (15%), and the bar shows its address, before the engine's first report.
  Progress only moves forward within a load; at the end the bar fills, then fades. A requested
  load that turns out to be a file or a move within the same page (no `onPageStart`) clears it.
  A tab opened with an address shows the theme background until its first paint
  (`GeckoView.coverUntilFirstPaint`). Choosing a loaded tab from Tabs skips `load`, so `select`
  applies the same cover before reattaching the session. This keeps the shared surface's last
  frame hidden when a preview or the tab list disappears. Address-bar swipes skip this extra cover.
- **One item by its address:** a page entry is a host and a path (that page and those under it,
  whatever follows "?"), or a host, a path and a query (`Pages.Page.query`) for one item a site
  picks out after "?", such as one video at `youtube.com/watch?v=…`: the same path, and each of the
  entry's values present once, decoded (another value under the same name could be the one a
  server reads, so it doesn't match). `Page.parse` leaves out what `CleanLink.isTracking` would and
  a few sites' notes of where a link was found (YouTube's `t`, Bandcamp's `from` and `search_*`);
  on YouTube's watch page only `v` is kept. A typed block (`Page.parseForBlock`) keeps a query only
  where it's known to name the item, so a link's extra parts can't narrow a block; a blocked item
  matches an address that carries its values or can't be read.
- **Saved tabs.** The limit is 100, including temporary tabs. `saveTabs` keeps regular
  addresses, including first loads awaiting a response and pages closed until later.
  Startup restores the list, selection and preview IDs. Only the selected page loads.
  A link opening the browser takes priority. A closed schedule shows its notice.
- **Loaded pages.** `LoadedTabs` tracks use independently of row order. Blank tabs and
  restored addresses need no Gecko session. After 12 loaded pages, or three on a low-memory
  signal, the oldest eligible session closes. The current tab, playing media, the media
  controls' owner and PiP are protected. A page still loading or reporting edits gets
  preference. The edit check returns a request ID and a Boolean. Unloading drops the
  document, its form state and navigation history. Selecting the tab checks access again.
- **Tab recovery.** When a tab loses its renderer, the browser waits until it is visible to replace the session.
  `TabRecovery` allows one automatic reload per tab per minute, starting when the page becomes
  visible. Another failure in that minute shows **Try again**. The browser leaves the failed
  address out of startup restore. A manual retry checks the current list, blocks and hours.
- **Asking from "Not on the list":** Ask for page (`Request.pageOf`, not for a front page without one item named), Ask for
  host (`Request.hostOf`: the host without "www.", subdomains too) and Ask for site
  (`Request.siteOf`: the whole site, only when it's wider than the host). Without the public suffix
  list, `WholeSite` approximates the whole site and errs narrow: two labels for generic endings,
  three under a country's second level (bbc.co.uk), none for shared hosting such as github.io or
  bandcamp.com, or where it can't tell. When there's no wider site, the host's button is "Ask for site".
- **Swipe between tabs.** Start anywhere on the address bar, including buttons and gaps.
  A thin line marks the extra 8 dp of toolbar space on the side facing the page. The
  webpage keeps control of touches that begin in its viewport, including chapter buttons
  at the edge. The full top bar is active. On Android 10 and later, swipes leave the system Back and
  Home gesture areas clear, with an extra 6 dp above the Home gesture on a bottom bar.
  Pull right to move one row away from the bar or left to move closer to it. Only the
  display is mirrored. Both positions use the same stored order, including manual reordering.
  A mostly horizontal drag fills a
  line at 36 dp. Lift to switch one tab or slide back to cancel. The ends do not wrap.
  The preview shows the destination number or the end of the list. Light and Dark add
  a gradient that follows the finger. Pure black uses only text, an arrow and a thin line.
  On a blank New Tab, the position stays visible for 550 ms after release. An empty New
  Tab can swipe with the keyboard open. Taps, holds and editing text keep their usual behavior.
- **Back and Forward:** Back clears a notice, leaves a new-tab page shown over a page, goes back a
  page, and from a tab's first page shows the new-tab page (`Tab.backedToStart`), where Forward
  returns. It never closes a tab. With nowhere left, the phone's Back moves the browser to the
  background (`moveTaskToBack`) rather than finishing it, so every tab keeps its history.
- **Stop loading.** The menu updates in place while open. A stop cancels only the
  current session's load. Before the first response, a previously visible document
  keeps its address. With no prior document the stopped address is available for
  an explicit Reload only. Block notices disable the control. The engine's certificate
  errors keep their existing handling.
- **Hold Back or Forward.** The two buttons expose named long-click actions to TalkBack.
  The chooser reads [Gecko's per-session history](https://mozilla.github.io/geckoview/javadoc/mozilla-central/org/mozilla/geckoview/GeckoSession.HistoryDelegate.HistoryList.html),
  nearest entry first. It retains the
  real indices through duplicate addresses and filtered entries. Recheck the session,
  position, target address and policy on selection. A jump uses `gotoHistoryIndex`
  so the remaining Forward path survives. No picker data is written to disk.
- **Choosing a different page after Back.** From the virtual start page, `openHere` replaces
  the first page in Gecko history when starting a different path. Opening Bookmarks over a
  live page preserves that page in the Back history.
- **Incoming links and closed tabs.** A link that starts the app can be its first tab.
  `canUseBlankTab` lets incoming links, History and Undo reuse an empty regular tab. A page
  under Bookmarks, a Forward entry, a scheduled page or an address being typed keeps its tab.
  Back dismisses an ordinary refusal on an empty tab. History can select a matching open
  regular page when the current tab is occupied.
- **Closing a tab.** Return to its opener if still open in the same browsing session, then
  fall back to a neighboring tab. Closing the last tab leaves one empty tab that Undo can
  fill. The opener relationship is held in memory only.
- **General access acknowledgement:** `Reminders.generalAccessWarning` and
  `GENERAL_ACCESS_CONFIRM` are shared by Browser mode, list import and the after-wait screens. The
  dialog's main button stays disabled until the box is ticked (`Reminders.gate`).
- **General access and blocks:** The startup proxy evaluates general hours and timed host
  restrictions at connection time. The guard and navigation checks evaluate page paths as well.
  A manual pause is stored separately from list backups and restarts the engine with the current
  restriction. At a scheduled change, the browser closes any disallowed top-level page; new
  subresource requests also follow the current restrictions. Already rendered content inside a
  still-allowed page remains until the page is reloaded or closed.
- **List file fields for restrictions:** `time-window` stores the name, ISO weekday numbers (Monday
  is 1), start and stop in `HH:mm`, separated by tabs. `during` stores the exact site or page entry
  and group name separated by a tab. `block-during` assigns a block to a group. `general-access`
  names the group for wider browsing. `recent-allow` and `recent-block` record list order.
  Older copies without these fields still load.
- **Scoped extras and companions:** hosts allowed only for a listed site's or page's parts
  (`with` lines), and known media hosts for some sites (Bandcamp's bcbits.com and,
  from 0.9.65, YouTube's googlevideo.com, without which its videos only spin). A block on the
  companion still wins. An authenticator code can approve YouTube although it brings one.
- **Helpers are for parts only (0.9.52):** Also allow, a page's own helpers, companions, and any
  host with "Block pictures, scripts and styles from other sites" off never load a frame. A page
  shown inside a page can be browsed inside its box, so it's a page: its host must be a site on
  the list, its address a single page on the list, or a CAPTCHA check that's switched on. Before,
  helpers loaded frames too, unlike what Admin says. In **Blocked on this page**, a refused frame
  asks for itself as a page (`Request.embeddedPageOf`: its path, without what follows "?" except
  where that names the item, such as YouTube's `v`), and a refused part still asks for its host
  for this site or page only. The original YouTube verification and icon paths can also serve
  an approved YouTube player embedded on another listed page.
- **A refused redirect (0.9.52):** the engine, refused a redirect in `onLoadRequest`, shows the
  reply that redirected (usually empty) at the address before it, and reports that address in
  `onLocationChange`, which cleared the notice: a blank page. The tab keeps the last address it let
  load (`lastLoad`); after a refused redirect, a location change to that address leaves the notice
  up.
- **Screen readers (0.9.52):** while a notice, the new-tab page or the tab list covers the page,
  the page is hidden from accessibility services (`hideCovered`, on each layout), so TalkBack
  doesn't read the allowed page left underneath a refusal.
- **CAPTCHA:** off by default; separate switches for Cloudflare Turnstile, hCaptcha and reCAPTCHA.
- **No home page:** with no tabs open, the browser starts on a new tab.
- **Verses:** `assets/verses/verses.md` holds the CSB and LSB passages (one combined file, each
  translation under half of it) with each publisher's full notice. They take turns on the new-tab
  page. The folded card shows one line. The expanded card scrolls through the entire passage
  and its links. The reference row and up to three wrapped lines set the initial height,
  capped at half the available space. LSB verses link to their passage on read.lsbible.org. Every verse links to Blue Letter
  Bible. Links open inside this browser, never through another app.
- **Reader (0.9.18):** the page script picks the article (from the whole page it steps into the
  part holding four fifths or more of the reading text, stopping at `<article>` or `<main>`, and
  leaves out menus, forms, labels, the site header and links with no address). Each run keeps the
  page's size, weight, italics, small capitals (as in "LORD"), text-transform, and raised or
  lowered text, so verse numbers and footnote letters stay small and apart from the words. A
  verse number set on its own line starts the line after it. Blocks are separated by a blank line
  only where the page leaves space, so a poem's lines stay together (`ReaderText.kt`). Sizes keep
  their proportion to the page's body text: A− and A+ move the body text from 12 to 30 (remembered
  as `reader-text-sp`), nothing goes under 8, and headings stop at 1½ times the body text (and 40).
  A page scrolled down opens in Reader at the part that was showing. Checked on Blue Letter Bible
  (Psalm 23), read.lsbible.org (Luke 2:8–12) and read.csbible.com (Genesis 1).
- **Find across tabs (0.9.58).** `TabFields` matches the title and full address on the
  search worker using the same case, word and pattern choices. Only selected, eligible
  regular tabs participate. Unloaded tabs can match by title or address without making
  a network request. Only loaded documents participate in page text searches.
  The results have one row per tab. A page match opens Find
  in page. A match confined to the title or address selects the tab directly.
- **Find options (0.9.18):** Find in page and Find across tabs have small see-through buttons laid
  over the end of the field: **Aa** (match case) and **Word** (whole words), and in Find across
  tabs **.\*** (Pattern). They hide while typing and come back when the keyboard closes
  (`FindField` in `FindBar.kt`; choices remembered, `FindOptions`). Case and whole word are the
  engine finder's own flags. A pattern is matched by `FindPattern.kt`, a small regular-expression
  engine whose time grows only with the page's length (a Pike machine), on a background thread
  with 3 seconds a page, because Android's own regular expressions can run for minutes on some
  patterns and can't be stopped. Back-references and look-around aren't supported and say so.
  Opening a pattern's result starts Find in page at its first match, case as found.
- **Browser menu.** `BrowserMenu` measures the actual button labels and arranges groups
  starting at the address bar. At large text sizes paired actions can stack, and the
  page tools can wrap into two rows. The popup scrolls if height is limited. `MenuPage`
  checks the active tab, session, document, address and policy before each page command.
  The PDF operation rechecks eligibility when printing or saving. `SettingsActivity`
  accepts History and Downloads as public entry screens. The Settings search opens
  them with its normal return path and keeps its query and list position.
- **Settings layout.** Browser opens a directory of seven `BrowserPage` destinations.
  Only the selected page builds its controls. Each Browser search result carries its
  own destination so that Back returns to the prior query in one step. An ordinary
  visit returns to the previous position in the directory. Allowlist and Block list
  are separate, with shared list tools and the same grouped rows as Settings.
  Below Settings, the way back ("‹ Settings", or ‹ Admin,
  ‹ Allowlist) sits on its own shelf above the scrolling page, with a line under it once the page
  scrolls. About and licences renders `about.txt` paragraphs, with `## ` lines as headings, and
  fills `{now}` with the privacy settings as they are ("On this phone now: …"); the full policy
  stays the same text as the published page, so it has no live values.
- **New-tab order (0.9.18):** **Reorder** beside the order note chooses Most used first, A to Z or
  Newest first, for bookmarks and the sites chosen together (`StartOrder` in `Usage.kt`, the
  `start-order` preference). Newest first uses the list's recorded additions (`recent-allow`),
  then the list order, newest last; bookmarks by the order they were added. Settings › Browser ›
  **New tab page** has the same choice and **Reset most-used counts** (deletes `usage.txt`).
- **Frequent and Show first (0.9.37):** with history saved, `recordHistory` also records a visit in
  `Frequent` (`frequent.txt`) when the tab arrives at a new address (`Tab.countedUrl`: a reload, a
  later title or returning to the tab isn't a visit). Each site keeps a 28-day bitmask of the days
  it was visited, its visit count and its 8 most recently used pages with counts; 40 sites at most.
  The score adds the days, a day four weeks back weighing a quarter of today, so returning beats one
  day of many visits; visits break ties. The section lists up to ten sites, each opening its front
  page when that opens now (the current policy), else its most visited page that does (0.9.56), as
  History shows only what opens now: during
  general access that includes sites visited then; with Allowlist only, just the list's (0.9.51;
  before, only the list's sites, even during general access). Clear history deletes
  it. **Show first** (`StartFirst`, the `start-first` preference) defaults to Frequent, followed by
  Bookmarks and Sites you chose. An explicit selection always takes priority.
- **The new-tab page's rows (0.9.53):** holding a bookmark, a site or a Frequent item opens
  `addressMenu`, the link menu's own (Open in new tab, behind the shown one; Open in temporary tab
  when that's on; Copy link; Copy clean link), with Rename and Remove bookmark for a bookmark and
  Remove from Frequent for a Frequent item.
  **Remove from Frequent** writes `hide <host>` to `frequent.txt` (`Frequent.hide`, the latest 100):
  visits are still counted, so Undo (`unhide`), shown where the site was until the page opens
  again, puts it back in its place; it stays off until Clear history deletes the file. Reorder
  isn't offered there: the order is automatic (most used, A to Z, newest). **Sites you chose**
  folds to one line with its count (`start-sites-folded`, not behind the PIN) by tapping its
  heading; open, the heading and the order sit left of Reorder.
- **New-tab items open here (0.9.54):** a tap on a bookmark, a site, a Frequent item or the verse's
  links calls `openHere`, which loads it in the current tab (`go`'s steps without search), so tabs
  don't multiply; Back from that tab's first page shows the new-tab page again. Before, each opened
  a new tab in front and left the start page behind. Holding a bookmark, site or Frequent
  item still offers Open in new tab.
- **Default browser (0.9.54):** `DefaultBrowser.control` replaces the **Set as my default browser**
  fold on the second opening page. Shown for the first time (`Reminders.content`'s `firstShowing`,
  from `show`, not `browse`), before it's been tapped (`default-browser-asked`) and while this isn't
  the default, it's a line styled like a fold that calls `DefaultBrowser.ask`: Android's
  `RoleManager.createRequestRoleIntent(ROLE_BROWSER)` from Android 10, else the Default apps
  screen. After that it's a fold with **Choose default browser** above the directions; when the
  role is held, it says so. It looks again when its window gets focus back from Android's dialog.
  Android stops showing its dialog after two refusals; the directions remain.
- **Fold chevrons (0.9.55):** every heading that opens and closes is a `Ui.foldHead` (a 48 dp
  TextView) drawn by `Ui.showFold`: the Sites heading's `ic_expand_more` while closed and
  `ic_expand_less` while open, tinted with the heading's text colour, 1.15 times its text size, as
  a compound drawable at the start (or after the words, for © Permissions). `Ui.fold`, the verse's
  reference, © Permissions and the default-browser line use it; the temporary-tab options beside
  New tab are a `Ui.iconButton` with `ic_expand_more`. The text no longer carries ▸ or ▾, so the
  spoken names come only from `contentDescription`.
- **Frequent names sites (0.9.56):** `Frequent.top` builds each row from the site's front page,
  `frontPage` of its most recent page (scheme, host and port as visited, then `/`), when the policy
  opens it, titled `Frequent.name`: the end shared by two or more differing page titles (split at
  " - ", " | ", " · " and dashes with spaces round them: "… - YouTube" and the front page's own
  "YouTube"), else the front page's title if visited, else "" and the row shows the host. Where the
  front page doesn't open (a list of single pages), the row is the most visited page that does,
  under its own title, as before. Before, every row was the most visited page, so YouTube showed as
  the video watched most. Nothing saved changes: `frequent.txt` is read as before.
- **Tab previews hold between rows (0.9.56):** the tab rows have 8 dp gaps, and on every move the
  preview asked which row was under the finger: in a gap, none, so the card was removed and the Tabs
  view showed until the next row added a new one, a flicker at each crossing. Now a move changes the
  card only on reaching a different row (`rowAt`); in a gap, past the rows or off the list it stays,
  and only the Cancel bars take it away. Letting go opens the tab shown unless over Cancel (before,
  only over that tab's own row). The card is made once per gesture (`makeCard`), one size (the
  pictures' shape when any tab has one), and `show` changes its title and picture or note in place
  and glides it to the row with `translationY` (120 ms, decelerating; a jump when animations are
  off). Temporary tabs have rows too, with "No preview for temporary tabs" (`Row.unavailable`), as
  they're never pictured. A redraw of the list mid-gesture (a tab behind renaming itself) keeps the
  gesture and the tab shown instead of cancelling it.
- **Previews kept over the app's own screens (0.9.56):** `onStop` cleared the preview pictures, so
  opening History or Settings (`SettingsActivity`, over the browser) cleared them as leaving
  the app did. They're now cleared in `onTrimMemory` at `TRIM_MEMORY_UI_HIDDEN`, which Android sends
  only when none of the app's screens shows: Home, another app, the screen off. `onStop` still
  closes Reader, Find across tabs, a download's Save question (refusing it) and Recently closed,
  stops a tab drag and saves the tabs.
- **Tab opened behind (0.9.56):** `openBehind` shows `openedBehindButton`, a `Ui.button` floated at
  the bottom of `content` (pill: `rounded(PAPER, radius 24, stroke BLUE)`, 6 dp elevation, a polite
  live region) reading "Opened in a new tab · Switch to it" ("temporary tab" for one), "Switch to
  it" bold in blue. A tap selects that tab. It hides after `OPENED_BEHIND_MS` (6 s, through
  `getRecommendedTimeoutMillis`), and when any other tab is selected, the tab list opens or that
  tab closes (`discardTab`). It replaced a toast that couldn't be tapped.
- **Completion finds sites (0.9.56):** `AddressCompletion.known` adds after each host its whole
  site (`WholeSite.of`: youtube.com for m.youtube.com, not bandcamp.com for an artist's page) when
  that opens now, so "you" completes to youtube.com after visits only to m.youtube.com, which
  phones are sent to. During general access the list has no youtube.com to offer, so before, nothing
  was. Hosts `KnownHosts.partsOnly` names (file delivery, fonts, YouTube's streams and pictures,
  trackers, ads) are skipped from every source: on the list for a site's sake, they'd otherwise turn
  "goo" into googlevideo.com.
- **Links for other apps (0.9.56):** `onLoadRequest` hands `tel:`, `mailto:`, `sms:`, `smsto:`,
  `mms:`, `mmsto:` and `geo:` links to Android before the list is asked ([OtherApps]), only when the
  load comes from a tap (a page can't open apps by itself), and the page stays. The request is
  `ACTION_VIEW` with `CATEGORY_BROWSABLE`, so only apps that accept links answer; phone and message
  apps that don't get `ACTION_DIAL` or `ACTION_SENDTO`, which also only fill things in. With no app
  for it, a dialog offers to copy the number or address. Holding such a link offers **Open in …
  app** and **Copy**. Every other scheme that isn't the web's or the engine's (`intent:`, `market:`,
  an app's own) stays refused, with its own reason (`OtherApps.REFUSED`): such links can open another
  browser or an installer. A page's Web Share button (`navigator.share`) opens Android's share sheet
  with its title, text and address (`onSharePrompt`); before, it did nothing.
- **Icon buttons (0.9.55):** `Ui.iconButton` is an `ImageButton` tinted with the ink, on
  `pressable(rounded(fill, stroke = LINE))`, at least 48 dp: the menu, Back, Forward, Reload, a
  tab's close, a bookmark's rename and remove, and Find's arrows and close. Unavailable ones dim.
- **Press feedback (0.9.53):** `Ui.button` returns a `PressButton`, which wraps whatever background
  it's given (`Ui.pressable`) in a `RippleDrawable` masked by that background: a 12% wash of the
  ink (of white on the blue fill) inside the button's own shape, only while pressed or focused
  from a keyboard, so Pure Black stays black at rest. One that already ripples is kept. Rows that
  open something (`twoLines`) get `Ui.rowPress`, a rounded wash 8 dp past the text on each side
  (`rowParams` pulls the row out by as much, so the text stays in line). The root view, only a
  place for focus to rest after "Go", draws no focus highlight (`defaultFocusHighlightEnabled`):
  a keyboard's Enter washed the whole screen grey.
- **Find options (0.9.53):** `FindField` lays Aa, Word and .* beside the text, never over it, each
  a 48 dp target; when the hint and they don't fit (a narrow phone, large text) they take a second
  line under the text, and stay there while typing. Off: the field's colour, a quiet outline and
  grey letters (over 5:1 in every theme). On: a blue outline and bold blue letters over a faint
  blue, black in Pure Black. A background brings its insets as padding, so each draw sets the
  letters' padding again.
- **Pure Black outlines (0.9.53):** the address and find fields, black like the bar, get a 1 dp
  `Ui.LINE` outline. Grouped settings rows also use that outline around a black interior.
- **History without page loads (0.9.37):** YouTube moves to the next video or Short by changing the
  address with no page load, so `onPageStop` never came and history missed it. `onLocationChange`
  now records when no load is under way, and `onTitleChange` updates the entry when the page
  renames itself afterwards. Every such address change was already checked against the list.
- **Shorts controls.** The top-level YouTube script `shorts-controls.js` marks a playing
  Short after 2½ seconds without interaction. Its stylesheet leaves the gesture layer, title, creator
  and captions in place. The current Gecko session can ask `BrowserScroll` to hide its bar on
  a Shorts address. The normal dynamic toolbar handles both positions. Pause, a tap or
  navigation restores the controls without entering Android video fullscreen.
- **Returning to Shorts from a creator.** Mobile YouTube sometimes restores only one item from a
  longer feed. When the creator is tapped, `shorts.js` remembers the adjacent IDs from YouTube's
  thumbnails in the document's memory. On Back to the same Short, a vertical swipe on the player
  can open the requested neighbor if the feed still has just one item. This replaces the current
  address in the same tab, under the normal page checks. YouTube builds a fresh feed there, so
  blocking autoplay can leave the video waiting for a tap. A working feed handles its own swipes.
- **History and temporary site data (0.9.47):** **Save browsing history** alone decides History,
  Frequent and whether Recently closed is kept across restarts (`historySaved`). **Use temporary
  site data** (`private`) only makes regular tabs' sessions private (`usePrivateMode`), so cookies and
  site data go when the browser closes. Before, it also stopped all three, and Frequent said "Temporary
  site data is on, so new visits aren't counted", which read as if History were off.
- **Address completion (0.9.47):** `AddressField`, the address bar's `EditText`, fills in the rest of
  an address after the cursor, selected, as Firefox's bar does. `AddressCompletion.complete` matches
  what's typed against the start of a known address (case ignored; a typed `https://` or `http://` is
  kept, and `www.` matched only when typed). `MainActivity.knownAddresses` reads the candidates once
  each time the bar takes focus. In order: Frequent's sites and saved history (both only with
  history on), open tabs except temporary ones, bookmarks, then the list's sites and its single pages
  (whose host isn't allowed, completed to the page). Only those `policy.allowsPage` opens now, so a
  site seen during general access stops being offered when it closes. A completion is offered only
  after text is added at the end, never after Backspace. Keyboards that compose (Gboard) replace the
  word with each key, so the completion is taken away before the keyboard's change and put back after.
  A Backspace while it shows only takes the completion away: the keyboard's delete is refused and the
  keyboard restarted (`deleteSurroundingText`), or, with a shortened composing word, the word is put
  back as the keyboard had it, as Firefox does. A word committed as it stands keeps the completion,
  so Go opens it. Moving the cursor keeps it as text. Nothing is sent: `complete-addresses`, on by
  default, in Settings › Browser. A host matches in any capitals, a path only exactly (0.9.49): the
  list can allow `/Guide` and not `/guide`.
- **The bar asks for the keyboard (0.9.47):** a tap that gave the bar focus over a YouTube video
  focused it without Android asking for the keyboard (no request reached the input method; seen in
  0.9.46 too, three times in three). The bar now asks itself once the tap ends (`showSoftInput`).
- **YouTube's icons (0.9.49):** YouTube's buttons (play and pause, full screen,
  settings, like, share, a pop-up's ✕) draw icons fetched from `fonts.gstatic.com/s/i/` (Google's
  icon service) and `www.gstatic.com/youtube/img/`. Refused, every button was blank. Both are YouTube
  companion paths, as below; Google's fonts (`fonts.gstatic.com/s/<family>/`) and the rest of
  gstatic.com stay out.
- **Bars built into a picture (0.9.49):** a film letterboxed in a 16:9 frame (trailers often are)
  left black bars in the small window, which took the frame's shape. While full screen or in the
  small window, `fill.js` copies the shown video's frame into a 32 by 120 canvas every 1.5 s and
  counts the rows black (no channel above 28) at the top and at the bottom; the smaller of the two,
  as a share of the height, plus half a row. It counts once two copies agree, then only shrinks (a
  lighter frame shows a dark scene wasn't bars). Below 3% or above 30% is none, and a black frame,
  an upright picture or one that can't be read says nothing. Each new picture (`currentSrc`, size)
  starts again. It goes with the size message as `bars`; `VideoWindow.ratio`, `videoInPage` and
  `pageInWindow` take the picture between the bars, so the window has its shape and the page is
  fitted so it covers the window, the bars outside. Full screen is unchanged.
- **YouTube's watching check (0.9.48):** YouTube's player loads Google's BotGuard script from
  `www.google.com/js/th/`. Refused, YouTube stopped each video after about a minute with "Something
  went wrong. Refresh or try again later." (on the emulator, every time; reported on a Pixel).
  `Pages.COMPANION_PAGES` gives a site a path on another host, for parts only: never a page, never
  a frame, and not the rest of the host. YouTube, as a site or a single page on the list, gets that
  path. `Settings.allHosts` adds the host for the connection rules, as for reCAPTCHA. Tested: with it,
  a video played on past 1:37; without, the error within 80 seconds. Embedded in another site, the
  player makes the check at `jnn-pa.googleapis.com/$rpc/google.internal.waa.v1.Waa` instead; refused,
  it stopped after 45 seconds, and allowed the same way (0.9.65) it played for the whole test.
- **Where a full-screen video sits (0.9.48):** on an upright screen (the phone kept upright,
  auto-rotate off), a video that isn't zoomed to fill or in the small window is placed by the
  browser: `fill.js` marks it `data-allowlist-place` ("centre", or "top" for a wide one when
  Settings › Browser › Music and video › Wide videos at the top in full screen, `video-top`, is on, sent with
  the fill message), and `fill.css`, under `@media (orientation: portrait)`, pins it to the screen,
  whole (`object-fit: contain`), at that position, with the elements it sits in unable to hold it
  (`data-allowlist-place-path`). YouTube, entering full screen this way, left the video where its
  smaller player had put it, at the top. The video box has an opaque black background so YouTube's
  ambient lighting cannot show through the space around the picture, even after a seek. Turned
  sideways, nothing changes. The player's own controls stay where the player puts them.
- **Long-press a link (0.9.37):** `ContentDelegate.onContextMenu` with an http(s) `linkUri` shows the
  address, **Open in new tab** (behind the current one, in a temporary tab's own session when
  pressed there), **Open in temporary tab** when that option is on, and **Copy link**. Nothing
  shows for other elements, so text selection is unchanged.
- **Video quality (0.9.37):** Settings › Browser › Music and video › Video quality (`VideoQuality`, the
  `video-quality` preference: 240p to 1080p or no limit, 360p by default). The guard's `quality.js`
  runs at document start in every frame, connects for the choice, and answers players' size
  questions: `MediaSource.isTypeSupported` with a width and height, and
  `navigator.mediaCapabilities.decodingInfo`, are told larger sizes aren't supported (a size is
  named by its shorter side or its width's 16:9 height, so upright and wide videos count right).
  YouTube asks but chooses for itself, so when a video in its player (`.html5-video-player`) plays
  larger than the choice, the script calls the player's `setPlaybackQualityRange` once for that
  video with its best level at or below the choice. Below the choice YouTube keeps adapting, and a
  higher pick in its own menu stands for that video. Forcing a level in every case was tried: it
  stopped YouTube choosing lower when a device or connection needed it.
- **Music:** a foreground media service with Android's media notification keeps a playing page
  going when the screen locks. Its controls (also the picture-in-picture window's buttons) follow
  the player that last started playing: another tab's player takes them only by starting, not by
  sending its title or turning active, because a player paused by another one starting can still
  send those afterwards and would take the controls back paused. Every start of the service
  (`startForegroundService`) is answered with `startForeground`, paused or not, and with no player
  left it stops only after that: otherwise Android ends the app 10 seconds later.
- **Playback buttons** in Settings › Browser › Music and video apply to the lock screen, notification,
  headphones and picture-in-picture window. Back defaults to 15 seconds. Forward uses Next if
  the site offers it to the media session, otherwise 30 seconds. Each button can prefer the
  corresponding track action or always jump by 15 or 30 seconds. Changing either preference updates the active
  player immediately. Each tab keeps its own track actions and playback position in memory.
  For a finite timeline, `MediaControls` uses the last reported position, elapsed playing time
  and playback rate to calculate a bounded target for GeckoView’s `seekTo`. Without a usable
  timeline, only the available track actions are offered. If a paused seek causes an immediate
  restart, the browser pauses the player again unless the listener requested playback.
  `VideoFill` sends the same choices to YouTube full screen. `youtube-player.js` retains the
  site's working track buttons when selected and substitutes jumps on finite timelines.
  For an upright screen and a wide, uncropped picture it measures the caption windows and
  places them below the video if they fit. The mobile progress bar follows when space allows.
  Leaving full screen or entering picture-in-picture removes the custom controls and offsets.
- **YouTube caption size** lives in the browser’s local preferences (`youtube-caption-size`).
  `YouTubeCaptions` sends the chosen size in CSS pixels to each YouTube document and
  forwards changes until that document disconnects. `youtube-captions.css` overrides the
  player’s inline font, line height and cached width, including on new cues after PiP.
  The player still supplies the text, timing, colours and language. The rendering check
  in `youtube-focus.test.cjs` covers replacement cues and four lines even on offline builds.
- **Full-screen video in a window of its own:** `ContentDelegate.onFullScreen` lends the page's
  session to `VideoActivity` (`FullScreenVideo` holds it while lent), opened over `MainActivity`
  in the same task without an animation. Only that activity supports picture-in-picture, and when
  it shrinks Android moves it to a task of its own (its own `taskAffinity`, so the launcher and
  links still find the browser's task): the browser stays in recent apps, and its other tabs can
  be used while the video plays. First the browser gives the page its whole screen as it always
  did (`wholeScreen`: Android's bars and the address bar go), and the video window opens once that
  has settled; the window takes the session only after its own GeckoView is laid out, so the page
  moves between two views of the same size. Moved straight from the browser's normal view, YouTube
  left full screen as it arrived. The page comes back when it leaves full screen (`takeBackVideo`:
  Back, or its own button; a page that doesn't leave within 1.5 s is given back anyway), when the
  small window's ✕ is pressed (the video pauses), when its tab is chosen in the browser (or the
  note shown in its place, "Playing in the small window", is tapped), when the tab is closed or a
  schedule closes the site, when its page crashes, or when Android closes the window. Typing an
  address, Reload, Forward or the menu's Back on that tab bring it back first; the phone's Back on
  the note leaves the browser and lets it play. One video at a time: another tab going full screen
  pauses the one in the small window and takes its place. A temporary tab's video stays out of the
  recent-apps screen, as the tab does. On the way between windows the page is kept running
  (`setKeepActive`) so it isn't hidden for a moment, which would pause YouTube; the browser then
  treats it as any page (hidden if it's off screen). Android 11 and earlier leave a window
  expanded from the small window in its own task, so closing it brings the browser's task forward.
  `MediaSession.Delegate.onFullscreen` gives the video's size, so a wide one turns the phone
  sideways (`VideoWindow`) unless Android's auto-rotate is off (`ACCELEROMETER_ROTATION`, watched
  while the video window is started so a change applies at once). The video window is black, and
  so are the browser's root, window and the engine's clear colour while the video is away; after a
  video the screen was turned for, they stay black until the screen has turned back, and the
  browser shows its page colour again if it's used meanwhile. GeckoView marks a page inactive when
  its surface goes, and sites such as YouTube pause then. While the video window is started and its
  video plays, or it's the picture-in-picture window, `SessionPictureInPicture.setKeepActive` keeps
  it running, so shrinking to the small window doesn't pause it. Background play: once the window
  is stopped (the screen off) the page is made inactive (`pageOffScreen`), as any page off screen
  is, whatever Settings › Music says, and nothing keeps it running until the window starts again.
  Its sound goes on unless the site pauses itself then, as YouTube does for viewers without
  Premium; the browser doesn't hide the screen being off to prevent that.
- **Entering picture-in-picture.** Android 12 and later normally handle Home automatically
  (`setAutoEnterEnabled`). A sideways switch or choosing an app from Recents can instead send
  `onUserLeaveHint` and decline in-place PiP. In that case the video window follows the
  [AndroidX app-switch approach](https://developer.android.com/jetpack/androidx/releases/core#core-pip).
  It starts a private, translucent `AppSwitchVideoActivity` behind the chosen app. Only after
  Android accepts PiP does that window take the same Gecko session at its held size. Android
  can report PiP before the layout shrinks. The window stays transparent until both events
  have happened, so neither the background nor Gecko's video surface flashes full screen over
  the chosen app. Expanding PiP restores visibility even if the first small layout was skipped. A one-use
  request ties the handoff to the outgoing player. A pause, return, stop or native PiP entry
  cancels it. No Play command is sent. Android 8–11 keep the in-place request on the leave hint.
  Screen lock, focus loss and simply looking through Recents never trigger the fallback.
  Before the window shrinks, the
  GeckoView's `SurfaceView` is held at its full-screen size (`setFixedSize`), so Android scales the
  picture and the page never sees its window get small: YouTube leaves full screen and pauses when
  it does. The ✕ pauses the video and leaves full screen. Expanding lets the surface follow the layout again, but only once the GeckoView is laid out at nearly its held size
  (`releaseWhenFull`, at most 1.5 s later), so the engine never gets the small window's size on the way back:
  told that and then the full size at once, it could keep a picture too short for the screen.
  While pinned, `VideoFill.pip` tells the full-screen documents, and `fill.js` marks the shown video
  and every element it sits in (through shadow hosts); `fill.css` hides everything else, so the
  small window shows only the video and not, say, YouTube's list of videos up next. There the
  video is also pinned whole and centred (`object-fit: contain`), and the window has the video's
  shape (`pipParams`, with the video's place on the screen as the source rectangle). Since the
  surface stays at its full-screen size, `fitPipPage` lays the GeckoView out larger than the
  window and centred, scaled evenly so the video covers the window (`VideoWindow.pageInWindow`):
  no bars and nothing stretched. Leaving the window puts the layout back. In the window the
  elements around the video lose any transform, filter, clip, containment or transparency (any of
  which would hold the pinned video inside a moved or dimmed player), and the page behind is
  black. `fill.js` reports the shown video's picture size (`videoWidth`/`videoHeight`, again on
  `resize`), which the window's shape follows (`videoShape`). If the page leaves full screen while
  the window is open, `fill.js` stays connected and keeps its marks until the window closes, and
  the app keeps the video's size.
- **Bars in full screen:** Android 12 on uses `BEHAVIOR_DEFAULT`, so one swipe up from the bottom is
  the home gesture (and auto-enters picture-in-picture) instead of first revealing the bars and
  handing the page the swipe. Bars revealed from the top overlay the video (the video window doesn't
  pad for them) and are hidden after three seconds. They are hidden again as the small
  window expands, and when the browser gets the focus back (`onWindowFocusChanged`).
- **Zoom to fill:** in full screen, `VideoActivity.dispatchTouchEvent` feeds a `ScaleGestureDetector`
  and cancels the page's touch when a second finger lands; spreading turns fill on, pinching turns
  it off (the `video-fill` preference, `VideoFill`). The guard's `fill.js`, in every frame, connects
  to the app only while its document is full screen, and marks the one video it shows (playing
  first, else the largest, searching open and closed shadow roots). `fill.css`, a user-origin
  stylesheet so its important rules outrank the page's inline styles, gives that video
  `object-fit: cover` and pins it to the screen. The elements the video sits in are marked too and
  lose any transform or containment, which would otherwise make the pinned video cover that element
  rather than the screen: YouTube gives its player an empty transform, so a player box left smaller
  than the screen (after the small window) showed as a black frame. Back from the small window,
  `fill.js` also fires `resize` on the page, at the next frame and half a second later, so the
  player measures itself again. While filling, the root no longer pads for the
  display cutout (`fitCutout`; Android 9 to 14 also need the short-edges cutout mode), so every
  pixel is used. Nothing announces it: no hint and no messages.
- **Cookie notices** (Settings › Browser › Privacy › Hide cookie notices, `hide-cookie-notices`, on
  by default, no restart): the guard's `consent.css` hides the boxes of well-known consent services
  (OneTrust, Cookiebot, Didomi, Quantcast, Usercentrics, TrustArc, Sourcepoint, Funding Choices and
  others) and `consent.js` finds any other notice by what it is: an element that floats over the
  page (fixed, sticky or a dialog), reads as a cookie or consent notice (at most 2,500 characters)
  and offers choices. It hides it, with whatever dims the page behind it and its scroll lock.
  When it covers the page until a choice is made (aria-modal, a backdrop, or 40% of the screen),
  it then presses the refusal it offers (`refuses`: Reject all, Necessary only and the like, never
  Accept), since such a notice can hold back what the page does. Hidden first, it never fades out.
  New page parts are checked as they're added, then the whole page 0.4 s after changes, for 30 s.
  `CookieNotices` sends each page only whether it's on (`{"hide": …}`); nothing comes back.
- **An ad in the small window:** while YouTube's player is marked `ad-showing`, `fill.css` shows a
  small "Ad" in the small window's corner, since the window hides the player's own labels.
- **Cleaner links when they open:** `MainActivity.betterAddress` asks `CleanLink.forOpening` in
  `load` (typed and shared addresses) and in `onLoadRequest` (links and redirects), before the list
  decides. The two Privacy switches (`skip-redirects`, `remove-tracking`, both on by default) are
  read as each page opens, so they need no restart. Opening removes only identifiers: click ids and
  share ids, not campaign tags, affiliate codes or `mkt_tok` (an email's unsubscribe page may need
  it). The changed address is loaded instead and the request denied; if the next request within
  ten seconds cleans to the same address again (a site adding the part back), it goes through.
- **Copy clean link:** `CleanLink` removes click and campaign parameters (a list for every site and
  a few per site, such as YouTube's `si`) and unwraps Google, Facebook, Instagram and YouTube
  redirect links. The item appears only when cleaning changes the link: in the held-link menu, in
  `PageSelection` (a `BasicSelectionActionDelegate` that adds it after Copy and turns off other
  apps' text actions) and in the address bar's text menu.

## Where things are

| Path | What it is |
|---|---|
| `app/src/main/kotlin/com/example/allowlistbrowser/` | The app. The rule-deciding parts are plain Kotlin and unit-tested: `Allowlist`, `Pages`, `Policy`, `Settings`, `Pin`, `Waiting`, `ListFile`, `Requests`, `Verses`, `AddressText`; so are `FindPattern`, `ReaderText` and `Usage`/`StartOrder`. |
| `CleanLink.kt`, `PageSelection.kt` | Copy clean link, and the menu over text selected on a page. |
| `app/src/main/assets/guard/` | The guard WebExtension (`guard.js`), Reader and Find across tabs (`page.js`), pure black backgrounds (`oled.js`, `oled.css`), cookie notices (`consent.js`, `consent.css`), zoom to fill (`fill.js`, `fill.css`), pages inside pages (`embed.js`), returning to Shorts (`shorts.js`) and video quality limits (`quality.js`). |
| `app/src/main/assets/verses/verses.md` | The built-in verses. |
| `app/src/main/assets/notices/` | About text and the engine's licence notices. The privacy policy is added at build time from `privacy.html` (one copy for the web page and the app). |
| `app/src/test/` | Kotlin unit tests and the guard tests (`node --test app/src/test/js/*.test.cjs`). |
| `tools/` | Engine updates, licence inventory and notices, the release-key script. |

## Building

- `./dev.sh test`: unit tests. `./dev.sh build`: the personal debug APK for the emulator.
- `./gradlew assemblePublicRelease`: the public APKs (arm64-v8a for most phones, armeabi-v7a for
  32-bit phones, x86_64 for emulators), the same app in each, unsigned. `tools/sign-release.sh`
  builds them signed: it asks for the key's password, checks it opens the key (three tries), shows
  the certificate, and passes the password to Gradle in `ALLOWLIST_KEY_PASSWORD` for that one build
  with the configuration cache off, so it's never written to disk. Where the key is comes from
  `~/.allowlist-release/signing.properties` (`storeFile`, `keyAlias`; made once by
  `tools/make-release-key.sh`). `./gradlew bundlePublicRelease`, run on its own, makes the Play bundle with
  both ARM types (~171 MB to upload; Play sends a Pixel ~97 MB). Run `./gradlew lintPublicRelease`
  before a release: 0 errors expected. GeckoView's experimental calls go through
  `FullScreenVideo.keepActive`, which opts in.
- `./update.sh` checks Mozilla for a newer GeckoView, updates, re-audits the licence inventory,
  tests and builds.

## Licences

The original code is under the GNU GPL version 3 ([LICENSE](LICENSE)), with three additional terms
and one additional permission in [NOTICE](NOTICE): keep the line naming the original, mark a changed
version as not the original (its own name, icon and application ID), no right to the name or icon,
and permission to combine the code with GeckoView and the listed runtime libraries. The app shows
NOTICE's terms and the GPL under About and licences › Licence for this app
(`assets/notices/app-licence.txt`, joined into screen-width paragraphs by `AppLicence.reflow`;
`AppLicenceTest` keeps it in step with NOTICE). GeckoView is Mozilla's,
under the MPL 2.0 with other bundled licences; its notices are in the app (About › Engine
licences). `tools/preserve-engine-source.py` keeps the engine's exact source: Mozilla's release
tarball when the engine was built from the release's revision, or, when Firefox for Android's build
differs (162: one Android commit on top of desktop 162.0), the exact revision's archive from
Mozilla's GitHub repository, whose header names the commit. `tools/verify-license-materials.py`
requires every licence file the pinned engine bundles to appear in the notices. The Bible text is quoted under each publisher's terms and isn't part of the GPL
grant.
