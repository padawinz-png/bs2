# BrowserScrape

Android app that scrapes the web page you have open in Chrome.

## How it gets the Chrome page

Android doesn't let one app read another app's web page directly, so there are two routes:

1. **Share (always works):** in Chrome tap ⋮ › Share › **Scrape page (BrowserScrape)**. The app opens and scrapes that URL.
2. **Chrome tracking (optional, no sharing needed):** turn on *BrowserScrape: Chrome page tracker* in Settings › Accessibility. It reads only Chrome's address bar. Then either tap **Use Chrome page** in the app, or add the **Scrape Chrome page** Quick Settings tile and tap it while you're in Chrome.
   - On Android 13+ for a sideloaded APK, first open Settings › Apps › BrowserScrape › ⋮ › *Allow restricted settings*, or the toggle stays greyed out.

## What it scrapes

The page is loaded in an in-app WebView so JavaScript-rendered content is included, then `app/src/main/assets/extract.js` collects the page's images, videos and a summary (title, address, counts, username, browser). There are three tabs: **Summary**, **Images** and **Video** (each can be hidden in Settings). Use a tab's **Load** button to scrape the page as it is now (with the bottom panel folded down to the tab row, a **Load** button sits right after the last tab); the in-app page keeps its own sign-ins and cookies.

## Images tab

Lists are sorted by file size, largest first, unless you change **Settings › Browser › Default list order** (also used by the Video lists). The Sort button still changes the order for the moment.

Shows the page's images as a grid of thumbnails, each with its real resolution (read from the image file), file type and size. Tap a thumbnail to see the image full size; swipe left or right for the next or previous image, pinch to zoom. In the preview, the green 👍 at the bottom right skips to the next image (on the last one it closes the preview), and the red 👎 at the bottom left deletes the image from the list at once (like Remove selected) and shows the next one.

**Selection mode:** the tick-box icon next to select all (also on the Video tabs). While it's on (highlighted), tapping anywhere on a thumbnail (or a video row) ticks or unticks it instead of opening the preview, and a long press ticks everything from the last tapped one to this one, for quick mass selections. Ticked thumbnails get a blue frame. Tap the icon again to go back to previews. It's one switch for Images and all video lists. Tick images and press **Block selected** to block them for the project: they are hidden now and never load into the Images tab again, on any page, until you unblock them under Projects › Blocked images › Manage. Tick images (or long-press a thumbnail), then use the icon row above the grid: select all / none, download, block, remove (the count of selected images is shown next to them). **Sort** orders them by file size or resolution (largest or smallest first); images whose size is not known yet are listed last.

## Video tab

Collects `.mp4` videos. Open the **Video** tab and press its own **Load** button (or the tab row's Load when folded, or the autoswiper): the videos on the page are added below the ones already listed, without duplicates. Images aren't changed while the Video tab is open. Videos come from `<video>`/`<source>` tags, links to .mp4 files, `data-src`/`data-video`/`data-url`/`data-mp4` attributes, and .mp4 files the page has fetched. Streamed videos (`blob:` addresses) can't be saved and are skipped. Each video shows a thumbnail (the page's poster image, or a frame from about 1 second in), its resolution, and below it the type, file size, length, site and folder (measured in the background, like images). **Sort** (top right) orders them by file size, resolution or length, largest or smallest first, or back to page order. Tap a video to play it; tick videos to the download or remove icons, or **Clear**. Downloads go to the project's folder, in the username folder that was current when the video was loaded.

**Video file name filter** (in the project editor): videos whose file name contains any entry are hidden from the Video tab (case ignored, `*` matches anything). Example: with `clip_240p.mp4`, `clip_720p.mp4` and `clip_source.mp4`, add `_240p` and `_720p` to keep only the source file. The header shows how many are filtered; removing a filter brings them back.

## X projects (Video tab = X videos)

In a project whose base URL is x.com (or twitter.com), the **Video** tab is replaced by the X video list described here; there's no separate X tab. For x.com (Twitter) videos, which the Video tab can't see because X plays them as streams. The app quietly reads the post data X loads (it lists the real .mp4 files in several qualities). X also loads data for posts you never see (the next pages of the timeline, recommendations, ads), so **Load** only adds videos whose player is at least half visible on screen at that moment (not posts X keeps ready just above or below the screen, and not quoted posts), and never ads. Scroll so the videos you want are showing, then press the Video tab's **Load** (or the tab row's Load when folded / autoswiper); load again after scrolling to add more. It looks and works like the Video tab: thumbnail, resolution, size, length, @user, Sort, select, download selected, remove selected, Clear. **Quality** picks which file to download: Best, 1080p max, 720p max, 480p max or Smallest. Files are named `user_postid_N_720p.mp4`. GIFs on X are short .mp4 files and show up here too, marked GIF.

## Instagram projects (Video tab = Instagram videos)

In a project whose base URL is instagram.com, the **Video** tab is replaced by the Instagram video list described here, and the Images tab also gets story and highlight photos. Other projects are not affected. Works like the X video tab, for instagram.com (log in inside the app if needed). Instagram also plays videos as streams, so the app reads the post data Instagram loads (and the data built into the page), which lists real .mp4 files in a few qualities. Scroll so the posts or reels you want are on screen, or open one, then press the Video tab's **Load**. Only videos showing on the page are added, and ads are skipped. Videos inside carousels are numbered. Quality, Sort, select, download selected, remove selected and Clear work as in the other video tabs. Files are named `user_postcode_N_720p.mp4`. **Stories and highlights:** open one in the app's browser and press Load. On a story (`/stories/user/id/`) you get the story shown; on a highlight (`/stories/highlights/id/`) you get every video in that highlight, so you can pick. Without an id in the address you get all of that person's current stories. Story files are named `user_story_id_…mp4` or `user_highlight_hid_id_…mp4`. **Picking posts from a profile:** on an Instagram profile grid, each post gets a square select box in its corner, with a thin black outline (tapping it doesn't open the post). Tick the posts you want, then press **Load** on the Images tab (or the tab row's Load while the Images tab is open). With posts ticked, Load adds only the images of those posts and nothing else from the page: every image of a carousel, full size, tagged with the post owner's username. Then the ticks are cleared. With nothing ticked, Load works as usual. If Instagram hasn't loaded a post's data yet, the app fetches it itself (from Instagram's web API, or the post's page), so any ticked post works. Photos work too: with a story or highlight open, Load on the **Images** tab adds all of its photos at full size (every photo of the highlight, not just the one showing).

## Editions

- **full**: everything, including Chrome tracking (accessibility service + Quick Settings tile).
- **lite**: share-only, no accessibility service. Use this if Play Protect blocks the full APK.

Build with `./gradlew assembleFullDebug` or `./gradlew assembleLiteDebug`.

## TikTok video tab

In a project whose base URL is tiktok.com, the **Video** tab is replaced by a TikTok video list. It works like the X and Instagram video tabs: the app reads the post data TikTok loads (and the data built into the page), which lists each video's real .mp4 files. Scroll the feed until the videos you want are showing, open a video, or open a profile's grid, then press **Load**: videos on screen (and videos whose thumbnails are on screen) are added, ads are skipped. Quality, Sort, select, download selected, remove selected and Clear work as in the other video tabs. Files are named `user_videoid_1_720p.mp4`.

TikTok projects open the **desktop site** (TikTok's phone site keeps sending videos to its app). Pinch to zoom. Any project can switch **Desktop site** on or off in the project editor.

Links that try to open a site's app (TikTok's `intent://`, `snssdk…://` or `tiktok://` links, which showed `net::ERR_UNKNOWN_URL_SCHEME`) are skipped so the page stays open, or replaced with the web address the link offers instead.

## Projects

The project editor has two tabs: **Settings** (everything below) and **Users**, a list of every username that has had images or videos downloaded in the project (or was saved with **Add username** in the pick tool), with when the last one was saved (most recent first). Download counts are kept for numbering files but aren't shown. Each user has:
- **Shared name:** connected usernames all show under one name everywhere in the app (Users tab, people window, image and video labels, username pickers): the name their files are saved as. Each project keeps its own username behind it, hidden; only **Folder name** lists them, since that's where you pick which one becomes the shared name.
- **Rename**: changes the username (for a connected user, the shared name). Its counts, linked page and connections follow, and files saved under the old name are moved to `Users/<new name>` and renamed to match (shown with the progress bar on the main screen).
- **Delete**: removes the username from the list (and any connection). Downloaded files are kept.
- **Connect**: pick a username from any project (shown as "name — project") to connect with, so both save to one folder; e.g. John1 on one site and John2 on another. If only one of them already has downloads, its folder and name are used. If both have folders, or neither does, you're asked which one to use. After that, downloads for either username go to `BrowserScrape/Users/<chosen name>/images|videos`, named `<chosen name>N`, numbered on from both. The user's row shows what it's connected to and where it saves; **Disconnect** undoes it. In the Connect list, users already connected together show as one row, `name — project1, project2, project3`; this user's own group is marked ✓ (connected) at the top. Picking a row connects with that whole group. Pick anyone else to add them to the same group, so more than two usernames can share one folder.
- **Folder name** (connected users only): choose which of the connected usernames is used for the folder and file names. After you confirm, the main screen moves every connected username's files (from `Users/<name>` and from the old pre-0.41.0 `<project folder>/<name>` folders) into `BrowserScrape/Users/<chosen name>/images|videos` and renames the files to `<chosen name>N` (numbers are kept where free; clashes get the next free number). The progress bar at the top shows it, and ✕ stops it. Afterwards the old images, videos and username folders are deleted if they're empty. Folder names are matched whatever their case. If nothing is found, a message lists the folders it looked in. Files the app can't move (for example ones saved before the app was reinstalled, in Downloads) are left where they are and counted as failed.

The project menu (top left) lists **New project** and **Edit project** first, then your projects.

The button at the top left picks the active project or creates a new one. A project has a name and a base URL. When you open it, the app loads that site in a large page view and hides the URL bar, the action buttons and the status line, so there is more room for browsing. Tap **Load** on the Images tab to scrape the page as it is now. The built-in **Default** project has no base URL, so it shows the full controls for scraping one-off links.

Each project keeps its own settings (edit them with **Edit “name”…** in the project menu):
- **Blocked images.** Tap **Block** on an image and it stops showing in that project. Unblock images under Manage.
- **Minimum file size** in KB, and **minimum width** and **minimum height** in pixels (two boxes). Images below any of them are hidden. Minimums saved before 0.43.0 as one total were converted: `800x600` became width 800 and height 600; a plain pixel count became a square of the same area (480000 → 693 × 693).
- **Filter words**: type one and tap **Add** (remove with the ✕ on its chip), e.g. `sidebar, footer, ad*`. Images inside any element whose tag, id, class or name matches a word are not loaded into the Images tab (the page itself is unchanged). A word matches a whole name or a dash/underscore-separated part of one; `*` matches anything. Several names in one entry, separated by spaces (e.g. `object-cover size-full`), match only elements that have all of them.
- **Download folder.** Pick any folder, or use the default, Downloads/BrowserScrape. Users' files go to `Users/<username>` inside it; files without a username go to Downloads/BrowserScrape/<project name> (or straight into a picked folder).

At the right of the tab bar, the down arrow shrinks the bottom panel to just the tab row (largest page view), the up arrow makes it tall enough for two rows of images, and the triple arrow makes it full screen; tap the highlighted arrow again (or Back) to return. When folded down to the tab row, a **Load** button appears right after the last tab; it does the same as the open tab's Load. On the Images tab, **Load** scrapes the page as it is now and adds new images below the ones already listed. **Remove selected** takes the ticked images off the list (Load won't bring them back until you tap **Clear**, which empties the list). **Block** hides an image in the project for good; it isn't shown on images that already meet the project's size or resolution minimums. Each project shows its site's favicon once the site has loaded.

On the Images tab, tick images (or use the select-all icon) and tap the download icon. The person icon (also on the Video tabs) sets the username of the ticked images or videos: pick one from the project's Users list, or type a new one. They're then downloaded into that user's folder and named after it, replacing the username they were loaded with.

How downloads are saved:
- **Folders:** `BrowserScrape/Users/<username>/images` for images and `BrowserScrape/Users/<username>/videos` for videos (in Downloads, or `<picked folder>/Users/<username>/…`). The same username in different projects shares one folder. Items without a username go to `BrowserScrape/<project name>/images` or `/videos`. Files saved before 0.41.0 stay in their old `<project folder>/<username>` folders; **Folder name** on a connected user moves them.
- **Names:** `<username>1.jpg`, `<username>2.jpg`, … (the project's name when there's no username). The next number is one more than the highest of the files already in that folder and the app's own count, so numbering keeps going even if you move files away. The project editor shows how many images and videos you've downloaded with that project.
- **Metadata removed:** before saving, the app strips metadata without touching the picture or video: EXIF (camera, GPS, dates), XMP, IPTC and comments from JPEG; text/time/EXIF chunks from PNG; EXIF/XMP from WebP; comments and app blocks from GIF (animation looping is kept); user data, metadata and XMP boxes plus creation dates from MP4/MOV (blanked in place so the video data doesn't move). Colour profiles are kept, and a photo that relied on EXIF rotation keeps just its rotation so it isn't shown sideways.
- **Progress:** while it runs, the refresh button at the top is replaced by a progress bar showing each step (downloading with %, removing metadata, saving as the new name). Tap ✕ to stop.

## Autoswiper

**Autoswiper:** the ⏩ icon in the bottom row (next to the tabs). Tapping it opens a prompt to choose:
- **Direction:** Left, Right, Up or Down. Right and Down move on to the next item; Left and Up go back.
- **Time between swipes:** from 0.2 seconds to 10 seconds.
- **Stop when nothing changes:** after 1 to 50 swipes in a row with no change, or Never.
- **Load between swipes:** on loads the page after every swipe and adds the new images or videos to the open tab. Off only swipes, and checks for changes by looking at the address, scroll position and images on screen.

Then press **Start**. While it runs the icon becomes ■; tap it to stop. Your last choices are remembered. Swipes work like a real finger swipe, so sites with swipeable galleries respond to them. With Up or Down, when the "nothing changed" limit is reached, the autoswiper first looks for a visible **Load** or **Load more** button (also Show, See or View more). It clicks it, resets the count and keeps going. It stops only when there's no such button, or after 3 clicks in a row that brought nothing new. The autoswiper options are no longer in Settings.

**Users window:** the people icon in the top row opens a full-screen window with two tabs and a search box.
- **Users:** every username in every project. Connected usernames show once, under their shared name, with the projects they're in. Tap a user to open it: for each of its projects you see when it was last used, its linked page (tap to switch to that project and open it, bin icon to delete the link), **Settings** (opens that project's Users tab, with Rename, Connect, Folder name and so on) and **Link the open page** (links the page open on the main screen to it). **Delete user** removes the username (all of a connected user's usernames) from the projects' lists; downloaded files and linked pages are kept.
- **Linked pages:** every linked page in every project, grouped by project. Pages whose user was deleted are marked "(user deleted)". Tap one to open it, or the bin icon to delete it; a button deletes all pages of deleted users at once.

**Linked pages:** the link icon in the top row (left of the pick icon). **Link this page to a username…** saves the open page's address on a username in the project: pick one from the Users list (🔗 marks users that already have a page) or type a new one (filled in with the current username). The menu then lists every linked page of the project (↗ name) so you can open it with one tap, and **Manage linked pages…** opens the users window's Linked pages tab, where pages can be deleted by hand. Linked pages are kept when their user is deleted (they come back with the user if the name is added again). In the project editor's Users tab, linked users show their page with **Open** (goes back to the main screen and opens it) and **Unlink page**.

## Top and bottom menus

**Settings › Top and bottom menus** chooses the icons of the top menu (next to the project button) and the bottom menu (next to the tabs):
- the arrows change the order, ✕ takes an icon off (once a function is nowhere it's listed under **Not shown**, where + puts it back), ⇅ moves it to the other menu or into a dropdown, or copies it into a dropdown while keeping it where it is,
- **Add icon** adds a function that isn't shown, **New dropdown** makes a dropdown icon: give it a name, pick one of six icons and tick the functions it holds. Ticked functions are copied in: they keep their own icons and stay in other dropdowns, so a function can be both an icon of its own and in one or more dropdowns. Tapping a dropdown in the menu lists its functions with their icons (with their state, e.g. "Stop the autoswiper") and runs the one you tap. ✎ edits a dropdown, ✕ deletes it and puts its functions back as their own icons,
- functions: Refresh, Users, Linked pages, Pick tool, Settings, Autoswiper, Autoclicker, Show only the tabs, Taller bottom panel, Full screen, and Edit menus (opens this screen),
- a function has at most one icon of its own (in either menu), plus any number of dropdowns. Settings can be moved (also into a dropdown) but not taken off its last place, so the screen stays reachable. **Reset** (top right) brings back the original menus.

## Autoclicker

The target icon in the bottom row (by default). It opens its settings:
- **Click interval:** a number, and ms, sec or min.
- **Stop after:** **Loop** (until you press Stop), or an **Amount of time** (mm:ss) and/or a number of **Cycles** (clicks); with Loop off it stops at whichever comes first.
- **Load after every click:** when ticked, each round is: click, wait the **Delay before Load** (a number, and ms, sec or min), Load the page (like the Load button: new images and videos are added), and when the Load has finished, wait the click interval before the next click. The bar shows "loading" meanwhile. If a Load doesn't finish within 30 seconds, clicking carries on.

**Activate** closes the settings and shows a floating bar at the top of the page with one button that steps through:
1. **Activate:** draws a target in the middle of the page. Drag it where you want to click.
2. **Select:** locks the target there (it turns red and can't be moved).
3. **Ready:** starts clicking at the target; the bar shows the clicks so far and the time.
4. **Stop:** stops clicking and goes back to **Activate**. Reaching the time or cycle limit does the same.

The ⚙ on the bar changes the settings (not while clicking), ✕ closes the autoclicker, and dragging the bar's text moves the bar if it covers the spot you want. Tapping the menu icon (■ while open) also closes it. Clicks are real taps sent to the page in the app, like the autoswiper's swipes; clicking stops when you leave the app or switch project.

**Refresh:** the ↻ icon in the top row reloads the page. Rotating the screen keeps the page open.

## Load images and videos together

A switch in the project editor. When on, every Load (the folded tab row's Load, the Images and Video tabs' Load, and the autoswiper) adds new images and new videos at once, whichever tab is open. In X and Instagram projects the videos go to their X or Instagram video list.

## Pick tool

The pick icon (left of the settings gear) turns on pick mode: tap anything on the page and it's highlighted. Then:
- **Add image**: add the picked image to the Images tab (it finds images under overlays too)
- **Add username**: saves the picked text as a username in the project's Users list, without downloading anything (handy for connecting it to another project's username first).
- **Username location**: use the picked text as the username. It shows in Summary as `Username: x`, new images and videos are tagged with it, and downloads go to `BrowserScrape/Users/<username>/images|videos`. The element's classes are saved to the project; under Edit project › Username from page, switch on the classes to read the username from. Several can be on (sites show the username in different places depending on the page and scrolling): each newly picked one is switched on, and on every load the first one found on screen wins, in the order shown.
- **Done** (or Back) leaves pick mode

## Settings

The gear next to the URL field opens Settings:
- tick which of Summary, Images and Video appear in the tab bar
- (full edition) turn Chrome tracking on
- identify as Google Chrome 159 for Android instead of an app's built-in browser (on by default); Summary shows the spoofed browser, the real one, and what the website reads
- clear the cache (cached pages and temporary files; projects, sign-ins and downloads are kept)
- check for updates, or let the app check automatically once a day

## Updates

The app updates itself from the `updates` branch of this repo, which holds `update.json` and the latest `BrowserScrape-full.apk` / `BrowserScrape-lite.apk`. The app compares versions, downloads the APK for its edition and hands it to Android's installer, which asks you to confirm. The repo must be public for this to work, since the app can't sign in to GitHub.

To publish a new version: bump `versionCode`/`versionName` in `app/build.gradle.kts`, then run `scripts/publish-update.sh "release notes"`.

Every build must be signed with the same key or Android refuses the update. Set `signing.storeFile` (and optionally `signing.storePassword`, `signing.keyAlias`, `signing.keyPassword`) in `local.properties`; the keystore is never committed.

## Build

Requires JDK 17+ and the Android SDK (platform 35).

```
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Or open the folder in Android Studio and press Run.

## Code map

| File | Role |
|---|---|
| `MainActivity.kt` | UI, share-intent handling, tabs, export menu |
| `WebScraper.kt` | Loads the page in a WebView, waits for it to settle, runs `extract.js` |
| `assets/extract.js` | The in-page extraction logic |
| `ScrapeResult.kt` | Formats results per tab and builds CSVs |
| `Exporter.kt` | Writes files and opens the share sheet |
| `ChromeWatcherService.kt` | Optional accessibility service that tracks Chrome's current URL |
| `ScrapeTileService.kt` | Quick Settings tile |
| `CurrentPage.kt` | Stores the last Chrome URL |
| `UsersActivity.kt` | The users window (Users and Linked pages tabs) |
| `LinkedPages.kt` | Pages linked to usernames, kept when a user is deleted |
| `MenuConfig.kt` / `MenuEditorActivity.kt` | Top and bottom menu icons and dropdowns, and their editor |
| `AutoClicker.kt` | The autoclicker: settings, floating bar, target and clicks |
