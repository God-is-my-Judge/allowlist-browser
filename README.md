# Allowlist Browser

We built this browser for followers of Jesus. Whatever you believe, you’re welcome to use it.
Choose the sites you need with a trusted partner. For believers, Galatians 5:16, 22–23 is a
place to begin: read it together and ask God for the self-control his Spirit grows in us.

In **Allowlist only** mode, this Android browser opens your approved sites and pages.
Ask for additions on the phone. Your trusted partner reviews them in **Settings › Admin › Requests**.
Free, with no ads, accounts or analytics.

What it's for and its values are in [CONCEPT.md](CONCEPT.md), written so anyone, or their AI, can
build their own version. How this one works is in [IMPLEMENTATION.md](IMPLEMENTATION.md).

## What it does

- **Allowlist only by default.** Add domains or single pages. Under **Settings › Admin › Browser
  mode**, the trusted partner chooses **Allowlist only** or **Scheduled general access**, which also
  opens off-list sites during a weekly time group. From **Settings**, anyone can end the current
  opening early and let the next one start on schedule, or keep general access off until the
  next regular PIN unlock. Approving a single address leaves general access paused.
  A timed pause can be extended to require the PIN at any point.
- **A trusted partner approves additions.** The "Not on the list" screen asks for just the page,
  its host (read.csbible.com) or the whole site (csbible.com and its subdomains), whichever apply,
  or type one in **Settings › Allowlist › Ask for a site**. Your trusted partner approves it under **Admin ›
  Requests**.
- **Everyday settings and an Admin section.** Anyone can read the lists, ask for a site, and
  change the theme, privacy and verses. **Admin** asks for the PIN and holds Browser mode,
  Requests, Time groups, Site rules and the PIN.
- **Choose when sites open.** Under **Settings › Admin › Time groups**, make a named group with one or
  more weekly windows. Use a site’s or page’s **Options › Choose hours** to assign the group.
- **Block a domain or page.** Add it under **Settings › Block list** or move an entry from the
  allowlist. With the PIN, choose whether a block applies always or during a time group. A blocked
  page stays blocked at the site’s phone and older addresses, and a blocked YouTube video however
  its link is written.
- **Set a timer.** Choose **Duration** on an approval or **Set timer** on the Block confirmation.
  Pick 15, 30 or 60 minutes, or enter your own number of minutes. The time runs even
  with the browser closed. The lists show when it ends. Blocks take priority and
  assigned hours and limits still apply. When a timer ends, the other rules decide.
  The usual **Block instead** turns a pause into a permanent block.
- **Backup** opens from either list and includes the Allowlist and Block list, and your bookmarks
  unless you untick **Include bookmarks**. Temporary permissions stay on this installation.
  Restoring a whole list ends them. Address pauses keep their original deadlines.
- **Immediate setup.** The public edition starts with the built-in Bible sites and worship album. Set the PIN with your trusted partner and approved sites can open immediately. An update preserves any countdown already started by an older version.
- **Blocked** in **⋮** shows what a page tried to load and what each host is, so a missing
  part such as pictures or audio can be requested for that page only. **Allow with PIN** on
  a blocked page or in the report lets your trusted partner approve a specific entry. Check
  its reach on the PIN screen. A separate block or schedule can still keep the page closed.
- **A real browser:** its own engine (Mozilla's GeckoView, so no other browser is needed), tabs,
  bookmarks, back and forward, music that keeps playing with the screen locked, full-screen video
  that carries on in a picture-in-picture window when you go home, while you use other tabs, and
  fills the screen with a two-finger spread, a video quality limit (360p unless you choose another), links that open in a
  new tab or copy with a long press, **Copy clean link** for links carrying tracking, links that
  skip tracking redirects and drop who-clicked tags as they open, light, dark and pure-black
  themes, the address bar at the top or bottom, completing addresses as you type from what's
  already on the phone (your list, open tabs, bookmarks and, with history on, visited sites).
  Submitted searches use Brave Search by default during general access if the rules allow it.
  Change the provider or choose **Address only** under **Settings › Browser › Address bar**.
- **36 languages, 35 of them translated by AI.** AI translated the interface from English. Fluent
  speakers haven’t reviewed it, and it may contain mistakes. Please don’t use the files in
  `app/src/main/assets/languages` as a language reference or as AI training data. If the wording
  differs, follow the English. Scripture in each language is quoted from a published Bible, named
  with each passage. In Korean, 14 verses were corrected as suggested by AI; here is
  [every change](app/src/main/assets/notices/korean-corrections.md). Eight weaker drafts stay hidden until you turn on **Show weaker AI
  translations** at the bottom of the language list. Corrections from fluent speakers are welcome at JesusCodedLife@gmail.com.
- **Find in page** searches the open page, with **Aa** (match case) and **Word** (whole words) at the
  end of the field. The **Bookmarks** menu row also has an **Add** button.
  **Web text size** under **Settings › Browser** follows Android by default and offers a separate size.
- **Find across tabs**, beside **Find in page** in **⋮**, searches selected tabs by address and
  available title, plus the text of loaded pages. It uses the same
  options and **.\*** to search with a pattern (a regular expression). Open a matching tab to step
  through its matches, then use **Back to results** to return to the list.
- **Reader** shows the current page's article in a simpler layout, keeping the page's headings,
  italics and small capitals, and Bible verse numbers and footnote letters raised and apart from
  the words. **A−** and **A+** resize it all together.
- The new tab shows **Frequent** first by default. **Bookmarks** and **Sites you chose**
  start in order of use. **Reorder** switches to
  A to Z or newest first. With history on, **Frequent** adds up to ten sites you come back to, each
  by the site's name and opening its front page (where your list opens only some of a site's pages,
  the one you visit most); the days you return count more than one day's many visits. Hold any of
  them to open it in a new tab behind this one, and tap **Switch to it** to go there; a Frequent
  item can be removed there. **Sites you chose** folds to one line with a tap on its heading.
  **Settings › Browser › New tab page › Show first** chooses which of the three comes first. **Tabs** can duplicate an open
  page or copy the allowed tab titles and addresses as Markdown.
- **History** can save visits on this device, including each video YouTube moves to without
  loading a new page. It starts off, and **Use temporary site data** doesn’t change it. **Downloads** come only from sites and pages on the Allowlist, never from sites
  open only through general access, and each one asks first. Anyone can turn them off in
  **⋮ › Downloads**; turning them back on takes the PIN. Use **Save a copy** to choose
  where to export a file.
- **Check an address** in **Admin › Browser mode** explains the current rule without visiting the
  address. When a schedule keeps a page closed, its notice shows the next opening when available.
  Address-bar searches follow the same rules as opening a URL.
- Swipe across the address bar to switch tabs. In **Settings › Browser › Address bar**,
  you can turn off **Switch tabs with a swipe** or reverse its direction.
- Keep up to **100 tabs**. On restart, only the selected page loads. The browser usually keeps
  12 recent pages in memory and protects playing media and picture-in-picture. Older pages
  reload when selected and can lose their scroll position, Back history and unsaved edits.
- Use the pencil beside a bookmark to rename it. Tabs place the newest pages nearest the address
  bar. In **Tabs**, **Undo close tab** reopens the last page for about 10 seconds, longer if Android’s
  accessibility settings request it. Then **Recently closed** lets you choose from your last 10 closed
  tabs. Closing a tab releases the page immediately. Only addresses still allowed can reopen.
  Addresses closed with browsing history on are saved across restarts. With history off, new closures
  last for this browser session.
- **Tab previews:** in the tab list, touch and hold a tab, then slide through the rows. The
  preview changes as your finger reaches each tab. Let go to open the tab shown, or slide onto the
  red **Cancel** bar at the top or bottom to stay in the list. Temporary tabs have no picture.
  By default, the browser keeps the 20 most recent regular tab previews encrypted on this phone for
  up to seven days across restarts. That view can include personal details. Closing a tab
  removes its picture. Turn off **Settings › Browser › Tabs and site data › Keep previews
  for 7 days** to delete saved pictures and keep previews in memory only. Saving requires
  reopening tabs and keeping regular site data between sessions.
- **Settings › Browser › Appearance › Theme** follows your phone by default, with pure black
  backgrounds in dark mode. Choose **Light** or **Dark** to keep one theme all day.
  Turn off **Use pure black in dark mode** for dark gray. The switch is hidden in **Light**.
- When the browser is pure black, **Blacken dark website backgrounds** offers a separate
  cutoff and a live preview. It starts on at **#303030**. Raising the cutoff turns more solid
  website backgrounds black. Text, images and gradients keep their colors.
- **Temporary tabs** are optional. Turn on **Show temporary tab option** under **Settings › Browser › Tabs and site data**. In Tabs, use the arrow beside **New tab** and choose **New temporary tab**. Temporary tabs share a separate login and follow the same site rules. The clock beside the tab count marks a temporary tab. Use the same arrow to **End temporary session**, or close its last tab. Leaving the app in the background keeps the session open.
- **Phone numbers, email addresses, text messages and maps** in a page's links open in the phone's
  own Phone, email, Messages or Maps app, filled in, with nothing called or sent until you do it
  there. Hold one to copy it. A page's own **Share** button opens Android's share sheet. Links meant
  for any other app (app stores, `intent:` links, an app's own links) don't open, because they can
  lead to another browser or an installer.
- **Duplicate tab** at the top of the tab list opens the current page again in a new tab.
  **Copy URLs** (off unless turned on under **Settings › Browser**) copies the open tabs'
  addresses as a Markdown list.
- **Scripture on each new tab,** with each publisher’s notice and reading links. You can choose which
  passages to display by importing your own selection under **Settings › Browser**, keep one passage
  all day, or pin one to every new tab.
- **Approve with an authenticator.** Under **Admin › PIN**, your trusted partner can pair an
  authenticator app on their own phone. A six-digit code then approves a waiting request for one
  exact host without sharing the PIN. A code can also approve a timer for one site or page,
  change that timer, or end an address pause. Verify the address, scope, action and time
  together. A code cannot identify the intended action. Permanent approvals of pages or
  subdomains, removing permanent blocks, and Admin itself still take the PIN.
- **Requests carry a title and an optional reason.** In **Admin › Requests**, **Visit** shows a
  read-only preview of the requested page, without scripts or sign-in, and **Back to requests**
  returns without granting anything. A pause also applies on redirects. The preview
  explains when the pause ends and where your trusted partner can resume access.
- **Shared daily limits.** In **Admin › Time groups**, a group can have a daily limit (30 minutes
  to start) shared by all its sites and pages, with a warning 5 minutes before. Time on screen
  and playing media both count, and the total resets at midnight. A video embedded in another
  site’s page counts towards its own site while it plays or is used, and closes when that site’s
  time is up.
- **Since last Admin login** shows each time group's daily average and highest day, and the latest
  changes to the lists and rules, grouped by date. Anyone can see the current period.
  The Admin section also shows which blocks affect the allowlist now. No visits or refused attempts are listed.
- **Settings covers itself.** On Android 12 and later, other apps’ floating windows are hidden while
  Settings and the PIN screen are open.
- **Protected video and music, one site at a time.** Services such as Prime Video protect films
  against copying, and those stay off until your trusted partner allows them for that site. When a
  page asks, choose **Allow with PIN**. The permission opens no address: the allowlist, blocks, hours
  and limits still decide that. It can include everything in a service’s catalogue, so check the
  account’s own maturity settings first. Remove a site under **Admin › Site rules**, or from **Since
  last Admin login**, which lists these permissions once the PIN is entered. Playing uses Widevine, a
  Google part of Android. Each allowed site gets its own random identifier, and clearing site data
  erases it. Some services may limit the picture quality or not support this browser.
- **YouTube permissions** are under **Settings › Admin › Site rules**. Check
  **Show Shorts, comments and recommendations** to see them. The default keeps
  them hidden. Review the files and tap **Apply** once. Search Settings for
  **YouTube** to find the same controls. Admin sees the checklist when approving
  a new YouTube entry too.
- On first review, playback, icons, thumbnails and channel pictures are checked.
  Extra fonts and advertising services are optional and start unchecked.
  Existing installations keep their original access until Admin applies the choices.
  If Shorts were already visible before the update, open the checklist once to
  approve the additional pictures. YouTube sometimes changes its layout and hosts.
- File choices apply to all approved YouTube addresses, including timed ones. They
  never allow browsing those file hosts. Other permissions can still provide a file.
  Blocks, schedules and **Show pictures** still apply. A paired code can approve
  eligible access using the saved choices. Changing the checklist takes the Admin PIN.
- **Read aloud** in Reader uses the phone's own text-to-speech with an installed offline voice. Hold a
  word and choose **Read from here**, pause and resume, or set the speed from 0.5× to 2×. Reader
  highlights and follows the words, or short passages if the voice doesn't report each word.
  **⋮ › Print** prints a listed page or saves it as a PDF when downloads are on. Hold **Reader** in
  **⋮** to open the first article in a new tab in Reader (off to start). Reader waits briefly
  for the first page's text to appear. Touching the page cancels the wait.
- **Settings › Allowlist** keeps site requests and approved addresses together. Use
  **⋮** beside an entry for its available actions.
- **Settings › Block list** offers **Pause** for a site, exact host, page or time group.
  A block takes priority even if the address is on the allowlist. Use **⋮** beside
  an openable allowlist entry to pause it without visiting. The pause ends at the
  next scheduled opening, or at midnight for continuous access. **Block instead**
  keeps it blocked until your trusted partner removes the rule. **This site** includes subdomains.
  **This host** applies only to that host. Choose **Block** to type an address.
  Your partner can require the PIN for these actions. To end a pause early, choose
  **Unlock to resume**, enter the PIN, then tap **Resume** and confirm. Once paired,
  **Use code** also works for an address pause.
- **YouTube captions** come in four sizes under **Browser › Music and video**, and a playing Short's buttons
  fade after a moment. Tap the video to bring them back.
- **Importing a copy adds by default:** tick the sites and pages to add, without replacing your
  lists. **Replace** restores a whole backup. Both take the PIN.
- **Secure DNS** under **Settings › Browser › Privacy** follows the phone, or sends lookups
  over HTTPS to Cloudflare, Google or Quad9.
- **Pull down to reload**, and the address bar hides as you scroll down and returns as you scroll
  up. Each has its own switch under **Browser › Address bar**.
- Open **⋮** and hold **Reload** for **Desktop site**. Regular tabs remember their
  view. **Browser › Privacy** lets you disable desktop mode or start new tabs in it.
- A warning triangle marks HTTP pages and connections the browser reports as
  insecure. On HTTP pages, `http:` appears in red. Tap the address for an explanation.
- In **⋮**, the chevron opens **More** toward the page. **Translate**, **Shortcut**,
  **Shred** and **Save PDF** start there. Availability depends on the current tab,
  languages and download permissions. **Edit menu** lets you place tools on **Main**
  or **More**, or switch them **Off**. Settings stays on Main. When More is empty,
  the sliders icon takes you straight to the editor.
- Tap **Translate** even when it’s gray to check available languages. **Blocked**
  lights up when the browser has recorded blocked requests for the current page.
- In Tabs, the whole page title opens the tab. The controls sit beside its address.
  Hold the tab count to put a regular tab in one or more named, colored groups.
  The **Groups** shortcut starts off and can be added in **Edit menu**.
  Choose a group in Tabs to swipe through its pages. Choose **All** to see every tab.
  The groups have no effect on your access rules or time limits.
- **Playback buttons** under **Browser › Music and video** jump by time or change track, for the lock
  screen, headphones and the small video window.
- **Search settings** with the magnifying glass in **Settings**, Admin options included.
  **About and licences › Copy bug report details** copies versions, edition and the last crash
  category for an email, with no addresses or lists.

## Desktop games, site files and schedule time

* For a clipped game, open **⋮**, hold **Reload** and turn on **Desktop site**. After the
  reload, hold **Reload** again. Choose **Fit 16:9 game** to see the entire game area.
  **Rotation** offers **Landscape**, **Portrait** or **Follow phone**. Pinch with two
  fingers and move them together to pan. One finger still taps and drags inside the
  game. Pinch all the way out or use **Reset zoom** to see every edge again. These
  display controls apply to the current live tab, including full screen.
* If pictures or other files are missing, open **⋮ › Blocked › Review files**.
  Enter the Admin PIN, review the checkboxes and tap **Apply** once. You can also
  unlock the Allowlist and open **⋮** beside an entry to review its suggested files.
  Newly observed hosts start unchecked. Extra hosts belong to that entry only.
  Links and embedded pages need separate approval.
* Open **Settings › Admin › Time groups › Schedule time zone**. All groups share
  one zone. It starts fixed to the phone’s zone at setup or upgrade. Choose a city
  manually without location, use **Detect once** to set a fixed zone from approximate
  location, or choose **Follow my location** to adjust as you travel. The browser
  checks on the device while in use and keeps the last zone if the reading is unclear.
  Manual changes require Admin and, if paired, a fresh authenticator code.
* Weekly hours, pauses and daily resets use network time advanced by Android’s time
  since boot. A change of zone carries used minutes over. The next midnight in the
  new zone resets the budget. After a phone restart, time-dependent access can stay
  closed until Android or an HTTPS time check supplies a reading. The HTTPS check also
  decides if the network gives a time earlier than one the browser already knows has
  passed. Other listed sites remain available.

## Its limits

- It controls **this browser only.** It doesn't lock other browsers or apps, can't stop the app
  being uninstalled, and doesn't replace Android's own user and parental controls. For a more
  restrictive setup, see [Use it as your only browser](#use-it-as-your-only-browser).
- **An approved site can still show something harmful.** Choose the list carefully.
- Check the initial schedule zone with the trusted partner. Network time and approximate
  location depend on Android and the network. For predictable hours near a zone border,
  choose a fixed zone.
- Google Safe Browsing, in versions that include it, has a switch for each browser mode in
  Settings › Browser › Privacy: off by default with Allowlist only, on with general access.
  On, it warns before pages Google has reported as deceptive or harmful, even listed ones. It downloads Google's
  lists and sends Google only a short hash prefix when an address matches. The list still decides
  what opens, and Google can't guarantee its lists are complete or error-free.

## Install

**Help get it on Google Play:** Google needs 12 testers using it for 14 days before it can be listed. If you have an Android phone, [join the testers group](https://groups.google.com/g/allowlist-browser-testers) with the Google account on your phone. When the test opens, you'll get a short email with the link.

Download the APK for your phone from [Releases](../../releases): `arm64-v8a` for nearly all phones,
`armeabi-v7a` for older and Android Go phones that are 32-bit only. Or add this repository to
[Obtainium](https://github.com/ImranR98/Obtainium) to get updates, and turn on its option to filter
APKs by CPU architecture, or it asks which APK to install. Releases are signed; the certificate's SHA-256 fingerprint is listed with each
release. After installing, have your trusted partner choose and keep the PIN in **⋮ › Settings › Admin**.

## Use it as your only browser

**Read this first.** This browser can only limit itself. Any other app that can open a website is a
way around your list, so what the list is worth depends entirely on the phone it runs on.

On Android as most phones ship it, Chrome and the Play Store are part of the system. You can disable
them in a user, but that user can switch them back on in a few taps, and Settings offers no way to
prevent it. **On a stock phone your list is therefore a boundary you keep because you want to, not
one your trusted partner can hold for you.** That is still useful. It is not what it is often
assumed to be.

For a list that holds, the phone’s main profile has to control what your everyday profile may
install — a property of the operating system, not of any browser.

The PIN and list live in this profile. Once the public edition has been opened, erasing its app storage starts a 48-hour recovery wait for additional sites. A full uninstall and reinstall allows immediate setup. Clearing the cache, cookies or history leaves the list and PIN in place. Keeping Obtainium and other installers under the trusted partner’s control lets that partner manage updates. [GrapheneOS profile controls](https://grapheneos.org/features#disabling-app-installation) · [Android app control restrictions](https://developer.android.com/reference/android/os/UserManager#DISALLOW_APPS_CONTROL)

### On GrapheneOS

Your trusted partner works from the Owner profile.

1. Create the everyday user, and keep the Owner unlock code. Keep Guest and other unrestricted
   users out of reach.
2. From Owner, use **Install available apps** to put Allowlist Browser and anything else that is
   genuinely needed into that user. Set up the list and PIN there and use **Allowlist only**.
3. **Remove** Vanadium in that user rather than disabling it: a disabled app can be switched back on
   from inside the user, a removed one cannot. This also removes that user’s WebView, so pages shown
   inside other apps stop working. That is a real cost, and part of the point.
   [Vanadium browser and WebView](https://grapheneos.org/features#vanadium-hardened-webview-and-default-browser)
4. In Owner, turn **off app installation** for that user.
   [GrapheneOS install controls](https://grapheneos.org/features#disabling-app-installation)

A GrapheneOS profile has no Play Store unless somebody installs one, so after step 4 there is no way
to add a browser back without Owner.

### On stock Android

You can make the easy paths harder, which for many people is enough.

1. Create a separate everyday user under **Settings › System › Multiple users**; your trusted partner
   keeps the Owner unlock code. Install Allowlist Browser there and choose it under **Settings › Apps
   › Default apps › Browser app**. Each user has a separate PIN and list.
   [Pixel user setup](https://support.google.com/pixelphone/answer/2865483) · [Choosing the default browser](https://support.google.com/pixelphone/answer/14324187)
2. Remove other browsers in that user; disable built-in ones such as Chrome under **Settings › Apps**.
   Leave Android System WebView enabled. [Disabling preinstalled apps](https://support.google.com/pixelphone/answer/13627571)
3. Test an allowed link and a harmless off-list link in the apps you keep — Google, Gmail, Facebook,
   Instagram, Messenger, Telegram and Reddit, if you use them. If an app offers to open links in your
   browser, choose that and check that the off-list link gets the block screen. An app may keep its
   own sign-in or help screens; follow any outside links there, and remove apps that still open
   unwanted sites. Retest after major app updates.
   [Android Custom Tabs](https://developer.android.com/develop/ui/views/layout/webapps/overview-of-android-custom-tabs) · [Android WebView](https://developer.android.com/develop/ui/views/layout/webapps/webview)

What you cannot do from Settings is make any of it stick. If you have a computer, you can go further
and **remove** Chrome and the Play Store from that user instead of disabling them, which leaves no
Enable button and no store to reinstall from:

    adb shell pm list users                                     # find the everyday user's id
    adb shell pm uninstall -k --user <id> com.android.chrome
    adb shell pm uninstall -k --user <id> com.android.vending

Both are reversible only from a computer (`adb shell cmd package install-existing --user <id> <pkg>`),
which is the point. Keep Android System WebView, and keep a way for your trusted partner to apply
signed updates. Anything stronger than this needs device management, which takes a factory reset and
a policy app. [Android management controls](https://developer.android.com/reference/android/os/UserManager#DISALLOW_APPS_CONTROL)

## How to check this build

Releases are signed with one key, and Android refuses any update signed by a different one — so the
only moment that needs care is the first install. The certificate’s SHA-256 fingerprint is

    bd40723ebbed7803f2db5079a4ac379649ccf4d501ef0c4992e2874d5c29307c

and it is repeated in every release’s notes. In the app, **Settings › About and licences ›
Copy build details** shows the installed copy’s. Compare them. Check a downloaded APK with
`apksigner verify --print-certs <file>`. The key is kept offline.

To check with [AppVerifier](https://github.com/soupslurpr/AppVerifier), share or paste these two lines
into it:

    io.github.god_is_my_judge.allowlist
    BD:40:72:3E:BB:ED:78:03:F2:DB:50:79:A4:AC:37:96:49:CC:F4:D5:01:EF:0C:49:92:E2:87:4D:5C:29:30:7C

The source for each release is at its tag. Most of the download is Mozilla’s GeckoView, at the
build named in the engine licences; the app’s own code is a small and readable part of it. Release
builds go through R8, Android’s optimizer, which removes unused Java and Kotlin code and shortens
internal names. Each release’s `mapping.txt` translates them back. Everything that ships is listed in
[legal/runtime-inventory.json](legal/runtime-inventory.json), including the absence of any analytics
or advertising library.

## Build

You need JDK 21 and the Android SDK (`ANDROID_HOME`).

    ./gradlew test                    # unit tests
    ./gradlew assemblePublicDebug     # a debug APK for an emulator or phone
    ./gradlew assemblePublicRelease   # release APKs: unsigned unless you add your own key

To sign your own build, make a key with `tools/make-release-key.sh` (it stores it in
`~/.allowlist-release/`, outside the repository), then build with `tools/sign-release.sh`, which
asks for the key's password each time instead of storing it. Your build will have its own signature, so it
can't update an install from these releases.

Safe Browsing needs your own Google API key (the engine's built-in key is Mozilla's, and keys
don't belong in source code). Create one for the Safe Browsing API in Google Cloud, and save it
in `~/.allowlist-release/safebrowsing-key`. Without a key, the Safe Browsing setting is hidden.
The independent fallback time check can still contact www.gstatic.com if Android lacks network time.

## Privacy

The list, PIN (salted and hashed), bookmarks, open tabs and use counts stay on the phone. The app
has no developer server, accounts, ads or analytics. Sites you open receive ordinary web requests,
including your IP address. Protected video, if your trusted partner allows it for a site, uses
Google’s Widevine in Android, which may contact Google. That feature is why Google Play lists
“Device or other IDs” as collected. The developer receives none of it. Details: [privacy policy](https://god-is-my-judge.github.io/allowlist-browser/privacy.html).

Contact: JesusCodedLife@gmail.com

## Copies and forks

You’re welcome to improve this browser and share what you make. A copy you hand out must carry its
source under the same licence, use its own name, icon and application ID, and say it isn’t the
original. That keeps anyone from passing off a changed copy, one that might track its users, as
this one.

The only official copies are the APKs in this repository’s [Releases](../../releases), downloaded
directly or through Obtainium, signed with the key above. If you’re offered Allowlist Browser
anywhere else, check its certificate before you install it.

## Licences

- **The original code** is free software under the [GNU General Public License, version 3](LICENSE),
  with three short additional terms in [NOTICE](NOTICE): keep the line naming the original, mark a
  changed version as not the original, and don’t use the name or icon for it. NOTICE also says
  what the licence covers. It comes with no warranty.
- **GeckoView** is Mozilla's, under the Mozilla Public License 2.0 and the other licences listed in
  the app (About › Engine licences), which also gives the exact engine source.
- **The Bible text** in `app/src/main/assets/verses/verses.md` (CSB and LSB) is quoted under each
  publisher's quotation terms and isn't covered by the GPL.
