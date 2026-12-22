# Changelog

Write each entry the way you would advertise it to a viewer on the sofa:

- Lead with what the viewer gets, in their words. Say "Torrentio without Real-Debrid", not "P2P sources".
- Start each entry with a short **bold** headline, then one or two short sentences. Keep each entry and sub-bullet under 25 words before any settings path.
- Use the names that Alder shows on the screen, in **bold**. Say where to find a setting.
- Put each entry under one heading: `### New`, `### Easier to use` or `### Fixes`, in that order, most important first.
- Group small fixes by where the viewer sees them: "Small fixes for Google TV: …".
- Put one feature in one entry. When three or more lines of a release are about the same feature or screen, write one
  bold headline with one short sentence, then its parts as sub-bullets indented by exactly two spaces (3 to 5), in the
  order a viewer meets them: set up, first use, while using it, good to know. No sub-bullets under sub-bullets.
- Each sub-bullet: a bold title of up to 4 words, then up to 25 words before any settings path. End a group with
  **Good to Know.**: up to three short facts, 30 words in all.
- Mark at most five entries (a group counts as one) to show them first in **What's new**, with `<!-- Spotlight -->`; the
  first is the release's headline. Add a picture with `<!-- Spotlight: whats-new/name.webp -->`, and put
  `<!-- Detail: whats-new/name.webp -->` above a sub-bullet or a plain entry. A group's sub-bullets never take Spotlight.
- Pictures are full 1920×1080 WebP screenshots in `app/src/main/assets/whats-new/`, never enlarged from a smaller one. A
  picture must not be needed to understand the text. Ship pictures for this release and the one before; remove older ones.
- Put a bold settings path at the end of the entry to show it on its own line.
- Long detail, privacy beyond one sentence and links go in a `>` blockquote under the entry. The app does not read it and it
  is not translated.
- In each translation, copy every `<!-- … -->` line and every indent exactly, and translate only the text.

Put changes that are not released under `## Unreleased`. Before each release, read all of `## Unreleased` again and rewrite
each entry that does not follow these rules. Then rename that heading to the version number.

<!-- ChadFlix: give each release its own section here, named as versionName. Do not rename Unreleased: it is Alder's. -->
## 1.4-chadflix.31

### New
<!-- Spotlight: whats-new/31-ai-rows.webp -->
- **AI Search Rows.** With **Show** on **Auto**, movies and shows get a row each. Press **OK** on a row's first tile to filter it.

### Easier to use
- **Stremio Isn't Running.** When a file on this TV can't play because Stremio is closed, ChadFlix now says so.

### Fixes
- **Smoother First Scroll.** On a Shield, the first scroll after an update no longer stops for a moment.
- **Episode Alerts.** An alert for a new episode now waits until one of your add-ons has it.
- **Notify Me.** Once a movie you're waiting for is out, opening its page checks right away for something to play.
- **Watch Party Picture.** A movie no longer starts with parts of the picture black after the lobby.
- **Captions with React.** In a watch party, long captions keep their lines when you open **React** over the buttons.
- **Cleaner Text.** Movie facts no longer show a faint box behind them on bright pictures.

## 1.4-chadflix.30

### New
<!-- Spotlight: whats-new/30-my-lists.webp -->
- **My Lists.** Find your saved lists, likes and Letterboxd lists in one place. Letterboxd lists need the **Stremboxd** add-on.
  <!-- Detail: whats-new/30-opened-list.webp -->
  - **Open a List.** Its page shows the story and cast of the poster you're on, with **Filter** and **Sort** beside them.
  <!-- Detail: whats-new/30-list-placement.webp -->
  - **Show on a Page.** Pin a list to the top of **My Lists**, or add it as a row on **Movies** or **Shows**.
<!-- Spotlight: whats-new/30-notifications.webp -->
- **Notifications.** Open the bell to see what's new. Choose your alerts in **Settings → Notifications**.
  <!-- Detail: whats-new/30-notification-controls.webp -->
  - **Pop-up Banner.** Choose which alerts also pop up at the top right, or keep them all in the bell.
  <!-- Detail: whats-new/30-notification-friends.webp -->
  - **Letterboxd Friends.** Choose which friends and which activity reach the bell. This needs the **Stremboxd** add-on.
<!-- Spotlight: whats-new/30-page-navigation.webp -->
- **Page Navigation.** In **Settings → Customize Home**, keep **Classic Ticks**, use **Side Index** to jump between rows, or choose **Icons Only**.
<!-- Spotlight: whats-new/30-ai-search.webp -->
- **AI Search.** **Ask AI** has a new name. Say what you want to watch. Choose **Ask Again** for more. It needs the **BingeCat** add-on.

### Easier to use
<!-- Detail: whats-new/30-watch-party-icon.webp -->
- **Watch Party Icon.** Start a room with the two-person icon beside **Watchlist** on a movie's page. Everyone needs their own source.
<!-- Detail: whats-new/30-right-to-show.webp -->
- **Right to Show.** On a hidden episode, press **Right** to see its picture and story. Move away and they hide again.
<!-- Detail: whats-new/30-subtitle-reflow.webp -->
- **Two-Line Subtitles.** Subtitles split into three or more lines now show in two when they fit.
<!-- Detail: whats-new/30-next-episode.webp -->
- **Next Episode.** When you're caught up, a show's page names the next episode, with its date when it's known.

### Fixes
<!-- Detail: whats-new/30-broken-link.webp -->
- **Automatic Source Fallback.** When a stream link is broken, ChadFlix tries the next source by itself and tells you.
- **Stop Leaves Playback.** Watching alone, press **Stop** on your remote to leave, even with **Confirm Before Exit** on.
<!-- Detail: whats-new/30-error-popup.webp -->
- **Pop-up with Try Again.** When something can't load, a pop-up says why, then shrinks to one line. Choose **Try Again** to reload.

## 1.4-chadflix.29

### New
<!-- Spotlight: whats-new/29-home.webp -->
- **Home Is Back.** **Home** is the first tab for every profile. To hide or move it, open **Settings**, choose **Customize Home**, then **Tabs**.

### Easier to use
- **No Comes First When You Exit.** Press **Back** during playback and **No** is already selected. HDR and Dolby Vision show the paused picture dimmed behind the question.
- **Episode Names on One Line.** Hold OK on an episode. Its menu shows the name, season and episode together, like **Soubise · S4 E2**.
- **Sharper Posters.** Title art and **Notify Me** posters load in higher resolution.

### Fixes
- **Films in Theaters.** Films still in theaters play when a good copy is found. **In Theaters Only** appears only without one.

## 1.4-chadflix.28

### New
<!-- Spotlight: whats-new/28-lobby.webp -->
- **Watch Party.** Watch a movie in sync with friends on their own TVs.
  <!-- Detail: whats-new/28-host.webp -->
  - **Host a Watch Party.** Select **Watch Party** on a movie's page, after **Trailer**. You're the host.
  <!-- Detail: whats-new/28-join.webp -->
  - **Join with a Code.** Friends enter the **Room Code** in **Join Room**, first in **Quick Settings**. Everyone presses **Ready**, then the host presses **Start for Everyone**. **Settings → Profile & Add-ons → Join Room**
  <!-- Detail: whats-new/28-controls.webp -->
  - **The Host Moves the Movie.** Anyone can pause or play. Only the host can skip or move through the movie, and guests see **Only the host can move the movie.**
  <!-- Detail: whats-new/28-chat.webp -->
  - **Chat and Reactions.** Press **React** to send a reaction. For **Chat**, press **Pair Phone** and scan its code with your phone. Faces in the corner show who's watching.
  - **Good to Know.** Up to six people can share a room. Everyone needs this version of ChadFlix or newer. People in a room see your profile name and the movie you're watching.

  > **Back in the Room.** If a TV drops, it shows **Reconnecting…** and rejoins by itself. Press **Leave Room** to go, and the others can keep watching. A room that cannot be joined says why: **Room Unavailable**, **Invite Expired**, **Room Full**, **You Were Removed** or **Too Many Tries**.

### Easier to use
<!-- Spotlight: whats-new/28-player.webp -->
- **Player Buttons Sit Lower.** In the player, the timeline and buttons now sit closer to the bottom of the screen, for every movie and show.
- **New Profile Colors.** Profiles now come in orange, green, blue, violet and rose, with white initials.
- **Gold Ends at.** **Ends at** on a title's page is now gold.

## 1.4-chadflix.27

### New
<!-- Spotlight: whats-new/27-bell.webp -->
- **A Bell for Notifications.** The bell beside **Settings** on **Home**, **Search** and **Calendar** lists films that are **Now Available** and **New Episodes** from **Notify Me**.
<!-- Spotlight: whats-new/27-calendar.webp -->
- **Movies or TV in the Calendar.** Switch between **Movies** and **TV** beside **Filters**. The buttons now sit in two short rows, and each profile keeps its choice.

### Easier to use
<!-- Spotlight: whats-new/27-theaters.webp -->
- **Films in Theaters Leave New Releases.** Films still only in theaters now leave rows like **New Releases**, and **Search** marks them **In Theaters Only**. A film with a good copy to stream says **In Theaters · Stream Available**.
<!-- Spotlight: whats-new/27-player.webp -->
- **Clearer Player Buttons.** Only the button you're on turns white. **Pause** keeps a thin ring while you're on another button.

### Fixes
<!-- Detail: whats-new/27-continue.webp -->
- **Sharper Continue Watching.** **Continue Watching** posters are sharper, and the time left now shows only on the poster you're on.
- **Letterboxd Friend Count.** The number of new **Friends** activities now sits on the corner of the **Letterboxd** mark, like the bell's.

## 1.4-chadflix.26

### New
<!-- Spotlight -->
- **Move Home Rows.** Hold **OK** to pick up a row. Move it up or down, then press **OK** to put it in place. **Settings → Customize Home**
<!-- Spotlight -->
- **A New Look for Ask AI.** Choose **Movies** or **Shows** for a grid of posters. With **Auto**, scroll sideways through each row.

### Easier to use
<!-- Spotlight -->
- **Search Opens on Voice.** When **Voice** is available, press **OK** as soon as **Search** opens to start speaking.
<!-- Spotlight -->
- **TV Premieres This Month.** In **All Upcoming TV**, **This Month** now includes premieres through the last day of the month.

### Fixes
- **Plain Posters.** **Continue Watching** now uses posters without ratings printed on them whenever possible.

## 1.4-chadflix.25

### New
<!-- Spotlight -->
- **A Bigger Calendar.** Dates share each line, with bigger posters and the cast's faces under the story. Days without releases are never shown.
<!-- Spotlight -->
- **Blur Spoilers in the Calendar.** **Movies** and **TV** now sit at the top of the **Calendar**, beside a new **Blur Spoilers** switch for TV.
<!-- Spotlight -->
- **Try Asking Cards.** In **Ask AI**, each **Try Asking** card shows 4 posters, with its question under the card. **Recent** is gone.
<!-- Spotlight -->
- **Reorder and Hide Tabs.** Put the tabs at the top in any order, or hide the ones you don't use. **Settings → Customize Home → Tabs**

### Easier to use
- **An Endless Upcoming.** **Upcoming** in the **Calendar** starts today and keeps going as you scroll, up to a year ahead.
- **Fewer Minor Films.** **At Home** in the **Calendar** now shows only popular films.
- **Notify Me on Title Pages.** The **Calendar**'s **Notify Me** pill is gone. Select **Notify Me** on a title's page. Hold menus show **Stop Notifying** when a title already notifies you.
- **Settings in a New Order.** **Settings** rows are in a clearer order, with **Clear Dialogue** last in **Picture & Sound**.
- **Letterboxd and TalkBack.** TalkBack now reads the friend count on the **Letterboxd** tab.

### Fixes
- **Continue Watching.** Movies left in their end credits no longer stay in **Continue Watching**.

## 1.4-chadflix.24

### New
<!-- Spotlight -->
- **TV in the Calendar.** Switch the **Calendar** from **Movies** to **TV** to see new episodes of shows you're watching. In **Filters**, choose **All Upcoming TV** for premieres.
<!-- Spotlight -->
- **New Episode Alerts.** New episodes of shows you're watching appear in **Notify Me**. Hold **OK** on a show, then select **Notify Me** to follow or mute it. **Settings → Customize Home → General → New Episode Alerts**
<!-- Spotlight -->
- **A New Calendar Look.** Each day's releases are listed beside a large picture of the movie you're on. **Only Days with Releases** in **Filters** skips empty days.
- **1440p Previews.** Trailer previews can play in 1440p when available. **Settings → Advanced → Preview Quality**

### Easier to use
<!-- Spotlight -->
- **Calendar and Letterboxd Icons.** The **Calendar** and **Letterboxd** tabs now show icons. The number of new **Notify Me** alerts now shows on the Calendar icon.

### Fixes
- **Back to the Calendar.** **Back** from **Notify Me** returns to the same week and movie in the **Calendar**.
- **Small Fixes for Search.** The **AI** button is ready as soon as **Search** opens.
- **Trailer Previews.** Previews hide the black bars of widescreen trailers more reliably, even when text runs across them.

## 1.4-chadflix.23

### New
<!-- Spotlight -->
- **Release Calendar.** A new **Calendar** tab shows the movies coming out each week, with **Filters** for type, genre and lesser-known foreign films.
<!-- Spotlight -->
- **Notify Me.** For an upcoming movie, select **Notify Me** on its title page. When a good source appears, it shows on **Movies** and in **My Lists**.
<!-- Spotlight -->
- **A New Ask AI.** With BingeCat, Ask AI has a fresh look, **Try Asking** ideas and your recent prompts. Select **AI** beside **Voice** in **Search**.
<!-- Spotlight -->
- **Like and Save Seasons and Episodes.** Hold **OK** on a season or episode to like it or add it to a watchlist.
- **Coming This Week.** A new row on **Movies** shows this week's releases. Hide it like any other row.

### Easier to use
<!-- Spotlight -->
- **Fewer Obscure Foreign Titles.** Rows and the **Search** page now skip little-known foreign titles, while favorites like Parasite and Squid Game stay. **Settings → Customize Home → General → Hide Lesser-Known Foreign Titles**
- **Cast Names Stay Readable.** When names are long, Search shows four cast members at full size instead of shrinking them.

### Fixes
- **Small Fixes for Letterboxd.** Changing **Sort** on a list keeps the posters on screen until the new order arrives.
- **Playback and Posters.** ChadFlix uses less memory during playback and keeps your posters ready when you come back.

## 1.4-chadflix.22

### New
<!-- Spotlight -->
- **Ask AI.** With BingeCat and voice search, select **AI** beside **Search**. Say “cozy British mysteries” to find movies and shows.
<!-- Spotlight -->
- **Trailer and Preview Quality.** Trailers and previews default to 1080p. Choose up to 4K for trailers when available. **Settings → Advanced**.

### Easier to use
- **Catch Up on Letterboxd.** A red number counts new updates from **Friends**. In lists with **Sort**, press Left or Right to switch direction, then **OK** to apply.
- **Watched Shows.** When you’ve seen every episode so far, the poster says **Watched** until a new episode airs.
- **Back During the Credits.** Press **Back** once during the credits to exit without a prompt. **Continue Watching** drops the movie or moves to the next episode.
- **Time Left on Posters.** Shading behind the time left makes it easier to read on **Continue Watching** posters.
- **Player Menus.** In **Audio** and **Subtitles**, Spanish follows English. Headings are centered, and the checkmark sits at the end of the selected row.
- **Settings and Subtitles.** See your choices before changing a setting. A larger preview shows where subtitles fit, including in the **Black Bar** when there’s room.

### Fixes
- **Fewer Repeats on Home.** Movies and shows in **Continue Watching** appear less often in other rows. You’ll also see fewer films that are still only in theaters.
- **Cast and Directors.** Select a director to see titles they directed. Cast names now line up with their photos in search results and lists.

## 1.4-chadflix.21

### Easier to use
<!-- Spotlight -->
- **Smoother Season Switching.** Episode lists keep up when you move between seasons.

## 1.4-chadflix.20

### New
- **Trailers Keep Their Words.** Trailer previews no longer cut off words at their edges, like a title or a date. Very wide films keep thin bars.

### Easier to use
- **Continue Watching Reads Clearly.** The time left, like **1h 17m Left**, sits in a small dark pill, so it reads clearly on any poster.
  ![Continue Watching with 1h 17m Left, 1h 25m Left and 1h 30m Left in small dark pills on the posters](docs/whats-new/1.4-chadflix.20/20-continue-watching.webp)
- **Cleaner Pictures for Older Titles.** Films and shows in **Continue Watching** that you last played before 1.4-chadflix.18 also get a picture without the title printed on it.

### Fixes
- **Specials Show Their Own Length.** A special no longer shows the show's length (every Severance special said **49m**). It shows its own, or none.

## 1.4-chadflix.19

### New
<!-- Spotlight: whats-new/info-episodes-left.webp -->
- **Episodes Left in the Season.** The player's **Info** follows the episode's name with **2 Episodes Left**, or **Season Finale** on the last. Rating, year and time left are gone; **Ends at** stays.

## 1.4-chadflix.18

### New
<!-- Spotlight: whats-new/subtitle-preview.webp -->
- **See Your Subtitles in Settings.** In **Settings → Subtitles**, a small TV sits beside **Subtitle Size**, **Subtitle Color**, **Subtitle Background** and **Subtitle Position**, and its sample line changes as you choose.
<!-- Spotlight: whats-new/episode-story.webp -->
- **The Whole Episode Story.** In **More Episodes**, the episode you're on opens to its whole plot, and its picture shows the day it aired, like **S1 E1 • 18 Feb 2022**.
- **Pinned Settings Marked.** A setting pinned to **Quick Settings** shows a small gold pin after its name. Hold **OK** on a setting to pin it. Pin a subtitle look, and **Quick Settings** shows the same small TV.
  ![Subtitle Color with its gold pin beside the other subtitle settings and the small TV](docs/whats-new/1.4-chadflix.18/18-pinned-setting.webp)
- **More Studios.** Search's **Studio** filter adds **Netflix**, **Sony Pictures**, **Amazon MGM Studios**, **Apple Studios** and **Neon**.

### Easier to use
<!-- Spotlight: whats-new/one-hold-menu.webp -->
- **One Menu for Every Poster.** Hold **OK** on a poster anywhere, from Home to Search to Letterboxd, for the same menu, named for the film: **Add to a Watchlist**, **Add to Liked Movies** and **Remove from** a list.
<!-- Spotlight: whats-new/ready-sources.webp -->
- **Only Sources Ready to Play.** Sources your debrid service hasn't downloaded yet stay out of the list. If that's all an add-on found, **Sources** says so.
<!-- Spotlight: whats-new/search-across.webp -->
- **Search Results Across the Page.** Press **Back** from your results and the keys close, so the results slide left and fill the screen. **Keyboard** brings the keys back.
- **Roomier Menus.** Hold menus, **Showing**, **Sort** and other pick lists have taller rows and more space around their words.
- **Clearer Watchlists.** Names up to 32 letters show whole on two lines, cards say **3 Titles**, and short lists show whole posters. A name that won't work keeps the box open and says why, and removing a title from a watchlist asks first.
- **One Line of Facts.** Home, the title page, Search, the player's **Info** and **Sources** list the age rating, year, genre and length in the same order, with lengths like **47m** and **1h 5m**.
- **Settings That Explain Themselves.** The hint describes the choice you're on, like each **Source Choice** preset or each **Subtitles by Default** value. A cut-off setting shows its full name in the hint, and **Clear Local Storage** says exactly what goes and what stays.
- **Removed, Not Lost.** After **Remove from Continue Watching**, a note says where to put it back: **Settings › Customize Home › Hidden from Continue Watching**. The remote stays where it was in the row.
- **Mark a Whole Season.** Hold **OK** on a season for **Mark 13 Episodes as Watched**, with the real number left to mark. **Cancel** comes first.
- **Hide Says Which Row.** The hold menu reads **Hide All Genres · Trending** instead of a plain Hide Row.
- **Change Source.** The player's button is now **Change Source**, and **Back** from the source list lands on it. The Settings group is called **Sources**.
- **Updates Show Their Check.** **Updates** shows **Checking…**, then **Up to Date · Checked Just Now**.
- **Short Lists Stay Simple.** A list of 3 titles or fewer drops the **Showing** card and **Sort**, so it starts with the first poster.
- **More in Your Language.** **Settings**, **Customize Home**, the genre lists and Letterboxd's sort names now follow the app's language.

### Fixes
- **Continue Watching Up to Date.** Back on Home from a movie or an episode, its card shows the new time left from the first moment.
- **Names Shown Once.** **Continue Watching** shows a picture without the title printed in it, so a show's name appears only once.
- **No Black Card Before Trailers.** A trailer preview keeps the card's picture until the trailer shows one, so the card never goes black first.
- **Whole Cast Names.** Every name in a title page's cast shares one size and sits whole on up to three lines, never cut.
  ![Interstellar's cast with Matthew McConaughey's name whole on two lines](docs/whats-new/1.4-chadflix.18/18-cast-whole-names.webp)
- **Small fixes for Search:** results without a poster show their year, **Up** from a key goes to **Keyboard** or **Voice** above it, the remote stays on **Sort** after sorting, and posters are bigger at Large text. **Directors & Cast** reopens on the person you chose, ticked, and holding **OK** on a recent person removes them.
- **Small fixes for Letterboxd:** counts say **Movies**, a long list reads **First 100 Movies**, then **200+ Movies** as more load, scores show as a star, and an empty list says **No movies to show.**
- **Small fixes for More Episodes:** rows no longer repeat **Episode 5** beside **S1 E5**, episodes of an hour or more read **1h 5m**, and a cut title keeps its length right after it. An episode stopped past 90% is marked **Watched**, as **Continue Watching** moves on, and the show's name shows in white when its logo is too dark.
- **Small fixes for the player:** no subtitle line over the black screen while a new source loads, **More** in the subtitle list opens on the ticked language, and the **Still Watching?** and lower-quality cards light only the button you're on.
- **Small fixes for Sources:** a row with no tags is one line high, **As the Add-on Writes It** keeps rows to two lines with a 👤 💾 ⚙️ key above them, and a failed add-on says so in a plain sentence.
- **Small fixes for menus and boxes:** only the focused button is filled, the name box is solid at Large text, the empty watchlist picker says **No watchlists yet. Select New Watchlist to make one.**, and **Open Search** is no longer cut on the left.
- **Small fixes for Settings:** quick **OK** taps no longer open a hold menu, Customize Home's **Continue Watching · Always First** row wraps at Large text, its empty column reads **Nothing is off.**, and add-ons with the same name show their version.

## 1.4-chadflix.17.1

### Fixes
- **Title Pages Stay Open.** Title pages no longer close ChadFlix when a long story first opens.

## 1.4-chadflix.17

### New
<!-- Spotlight -->
- **Hold OK for More.** Hold **OK** on a poster, a season, a recent search or a profile to see more, like **Add to a Watchlist** or **Hide Row**.
  ![Holding OK on a poster opens Add to a Watchlist, Add to Liked Movies and Hide Row](docs/whats-new/1.4-chadflix.17/17-hold-ok-for-more.jpg)
- **Skip Intro Stays Up.** **Skip Intro** now stays for the whole intro, comes back after a rewind, and you can reach it with the controls up. **Back** hides it.
  ![Skip Intro appears in Severance's intro and stays while it runs](docs/whats-new/1.4-chadflix.17/17-skip-intro-stays-up.gif)
- **Next Episode When the Credits Start.** **Next Episode** now appears as the credits begin, with the time the next episode ends under it. Press it to start the next one straight away; otherwise it starts when this one ends.
  ![Next Episode appears as the credits begin, with the time the next episode ends](docs/whats-new/1.4-chadflix.17/17-next-episode-credits.gif)
- **In Theaters.** Films only showing in cinemas stay out of your rows. Where they do show, the poster says **In Theaters** and counts down to **Streaming**.
- **Hide Watched Movies.** Movies you've finished, or logged in your Letterboxd diary, can stay out of Home, Discover and Search's catalogue. Elsewhere they're marked **Watched**. **Settings → Customize Home → Hide Watched Movies**
  ![A film you've seen marked Watched in Search](docs/whats-new/1.4-chadflix.17/17-hide-watched-movies.jpg)
- **Spoiler-Free Episodes.** With **Blur Episode Thumbnails** on, an episode you haven't started also hides its story in **More Episodes** and on Home, and its picture stays blurred on **Sources**.
  ![More Episodes for Severance with the unstarted episodes' pictures and stories hidden](docs/whats-new/1.4-chadflix.17/17-spoiler-free-episodes.jpg)
- **Episode Runtimes.** **More Episodes** shows each episode's runtime, the time left and **Watched**. An episode counts as **Watched** once you reach the credits or it plays on into the next one, and its bar stays where you left off. Starting it again keeps it **Watched**.
  ![More Episodes with each episode's runtime and the time left on the one you started](docs/whats-new/1.4-chadflix.17/17-episode-runtimes.jpg)
- **Trailers Without Black Bars.** Trailer previews fill the picture, leaving out black bars that are part of the trailer, for shows and movies alike.
  ![The Boys trailer filling the whole card on Home](docs/whats-new/1.4-chadflix.17/17-trailers-without-black-bars.gif)

### Easier to use
- **Smoother Search.** Results stay on screen while you type, then the new ones swap in at once. Later results join the ends of the rows, so nothing jumps.
  ![Search results staying on screen, then the new ones swapping in at once](docs/whats-new/1.4-chadflix.17/17-smoother-search.gif)
- **Smoother Movies and Shows.** Switching between **Movies** and **Shows** swaps the page in one step.
  ![Switching between Movies and Shows in one step](docs/whats-new/1.4-chadflix.17/17-smoother-movies-and-shows.gif)
- **A Tidier Title Page.** Icons sit above the buttons, and **Trailer** comes before **More Episodes**.
  ![The title page with its icons above Play, Trailer and More Episodes](docs/whats-new/1.4-chadflix.17/17-tidier-title-page.jpg)
- **Clearer Lists.** A list page names itself at the top, with its owner and film count.
  ![A Letterboxd list page named at the top with its owner and film count](docs/whats-new/1.4-chadflix.17/17-clearer-lists.jpg)
- **The Episode You're Watching.** The player's **Info** shows the playing episode and its own plot, and the loading screen names the show and episode.
  ![The player's Info showing the playing episode and its own plot](docs/whats-new/1.4-chadflix.17/17-episode-youre-watching.jpg)
- **The Next Episode's Length.** In **Continue Watching**, a show waiting on an episode you haven't started shows that episode's full length, like **47m Left**. With new episodes, the poster keeps **3 New**.
  ![Continue Watching with Severance waiting on its next episode, showing its full length](docs/whats-new/1.4-chadflix.17/17-next-episode-length.jpg)
- **Simpler Show Lines.** On Home, a show's line ends at its seasons and age rating. Movies show their age rating once it's known.
  ![Reacher's line on Home ending at 4 Seasons and its age rating](docs/whats-new/1.4-chadflix.17/17-simpler-show-lines.jpg)
- **Tidier Menus.** Hold menus open on **Add to a Watchlist**, on/off settings use switches, episodes read **S1 E3** everywhere, and counts read **13 Episodes** and **2 Seasons**.
  ![More Episodes for Severance reading 2 Seasons and 9 Episodes](docs/whats-new/1.4-chadflix.17/17-title-case-counts.jpg)

### Fixes
- **Back Where You Left Off.** If the TV closes ChadFlix in the background while you're watching, the episode or movie picks up where you left it.
- **Pictures in What's New.** Highlights now show their pictures on the TV.
  ![What's New opening on Hold OK for More with its picture](docs/whats-new/1.4-chadflix.17/17-whats-new-pictures.jpg)
- **Smoother Sources.** A source that isn't cached on your debrid service moves on to the next one, and **Sources** closes after **Next Episode** or **Lower Quality**.
- **Matching Episode Lengths.** An episode's minutes are the same on its **Continue Watching** card, its line on Home, **More Episodes** and the title page's **Ends at**.
  ![The same 44 minutes on the Continue Watching card and in More Episodes](docs/whats-new/1.4-chadflix.17/17-matching-episode-lengths.jpg)
- **Small fixes for Search:** posterless and broken results are left out, and cast names are no longer cut.
- **Small fixes for the player:** no Play icon on the last frame when leaving, and **Back** from **Subtitle Position** stays on **Position**.
- **Fresher Ratings.** Saved ratings update in the background.

## 1.4-chadflix.16

### New
<!-- Spotlight -->
- **See Where Subtitles Will Sit.** While watching, choose **Position**: a sample line appears on the picture exactly where subtitles will go, with the picture's edge marked. **Black Bar** is skipped when a film has none. The same choice is the **Subtitle Position** row in **Settings → Subtitles**. **Audio & Subtitles → Appearance → Position**
  ![The subtitle sample on the paused picture at Low, just above the marked edge of the picture](docs/whats-new/1.4-chadflix.16/16-subtitle-position-preview.jpg)

### Easier to use
<!-- Spotlight -->
- **A Roomier Title Page.** **Play** and **Trailer** sit side by side, **More Like This** joins **Like** and **Watchlist**, and the plot gets more room.
  ![The Details page for The Dog Stars with Play and Trailer side by side](docs/whats-new/1.4-chadflix.16/16-title-page-play.jpg)
  ![More Like This focused beside Like and Watchlist on the Details page](docs/whats-new/1.4-chadflix.16/16-title-page-more-like-this.jpg)

### Fixes
<!-- Spotlight -->
- **Smoother Browsing.** Moving around Home, **Movies** and **Shows** is much smoother. Holding Left or Right keeps the row moving, and the pause after leaving the remote alone is gone.
  ![Movies with Continue Watching](docs/whats-new/1.4-chadflix.16/16-smoother-browsing.jpg)

## 1.4-chadflix.15

### New
<!-- Spotlight -->
- **Your Own Quick Settings.** Hold **OK** on any setting to **Add to Quick Settings**. Press **Right** on an item to remove it, or open **Reorder** to move it. **Settings → Quick Settings**
  ![Adding Confirm Before Exit to Quick Settings, then moving it up with Reorder](docs/whats-new/1.4-chadflix.15/15-quick-settings.gif)
<!-- Spotlight -->
- **A Clearer Sources List.** Sources are sorted by size and filtered by your audio language. Each row shows its quality, like **Full Blu-ray** or **Web**.
  ![The Sources list sorted by size, with Full Blu-ray, Slow Start and format labels](docs/whats-new/1.4-chadflix.15/15-sources-list.jpg)
<!-- Spotlight -->
- **Confirm Before Exit.** Press **Back** in a movie or episode to see **Exit?** over the paused picture. Turn it off to leave with one press. **Settings → Sources → Confirm Before Exit**
  ![Back in a movie: Exit? appears over the paused, blurred picture, and No resumes](docs/whats-new/1.4-chadflix.15/15-exit-confirm.gif)
- **Subtitle Position.** Pick where subtitles sit: **Black Bar**, **Low**, **Standard**, **High** or **Highest**. **Low** is the default. **Settings → Subtitles → Subtitle Position**
  ![Stepping Subtitle Position from Low to Highest in the player's Appearance menu](docs/whats-new/1.4-chadflix.15/15-subtitle-position.gif)
- **Up Next Sooner.** The next episode is offered in the last 30 seconds, and again if you rewind.
- **Easier on the Eyes in HDR.** **Highlight Reduction** dims ChadFlix controls and subtitles during HDR and Dolby Vision. **Settings → Picture & Sound → Highlight Reduction**

### Easier to use
<!-- Spotlight -->
- **Subtitles Follow Your Settings.** Your subtitle style is used every time. When a text track in the same language exists, it replaces a picture-based one, which is now labelled **Image**.
<!-- Spotlight -->
- **Time Left in the Corner.** Focused posters show the time left and **Ends At** in a shaded corner, on **Continue Watching** too. Titles you haven’t started show their runtime.
  ![Continue Watching with the time left and Ends At in the poster corner](docs/whats-new/1.4-chadflix.15/15-poster-corner-times.jpg)
- **Know What’s Loading.** While a stream starts, you’ll see its resolution, size and format instead of the source’s name.
  ![The loading screen showing 4K, 66 GB, Dolby Vision and Atmos 7.1](docs/whats-new/1.4-chadflix.15/15-loading-page-facts.jpg)
- **A Clearer Pause Screen.** Pausing no longer covers the picture with the title and year.
- **Neater Scroll Markers.** Row markers turn from dots into a pill as you move, centred on each row. Search, Details, Settings and **Sources** have them too.
  ![The scroll marker growing from a dot into a pill while scrolling Movies](docs/whats-new/1.4-chadflix.15/15-scroll-dots.gif)
- **A Tidier Title Page.** **Details** has more even spacing and slimmer buttons, and every button fits on screen.
  ![The Details page for Breaking Bad](docs/whats-new/1.4-chadflix.15/15-details-spacing.jpg)
- **Watchlists Fill the Screen.** In **My Lists**, a watchlist opens in the full-screen poster grid.
- **A Calmer Exit from HDR.** When you leave HDR or Dolby Vision, the title’s artwork fades in, blurred, behind **Exit?**.
  ![Exit? over the title's blurred artwork when leaving an HDR movie](docs/whats-new/1.4-chadflix.15/15-hdr-exit-blur.jpg)

### Fixes
- **Small fixes for Letterboxd:** plots show again in expanded lists, list rows are tighter, and ranked lists no longer show the rank under the plot.
  ![Letterboxd Lists with tighter rows](docs/whats-new/1.4-chadflix.15/15-letterboxd-rows.jpg)
- **Small fixes for Details:** cast names no longer break in the middle of a word.
- **OpenSubtitles fix:** subtitles from the OpenSubtitles add-on load again.

## 1.4-chadflix.14

### New
<!-- Spotlight -->
- **Watchlist Covers in My Lists.** Spot your watchlists by their poster collages. **My Lists** now uses the same layout as **Letterboxd**.
<!-- Spotlight -->
- **Find Your Place on Home.** A slim scroll rail at the left edge of **Home** shows where you are as you move between rows.

### Easier to use
<!-- Spotlight -->
- **See How Much Is Left.** When you’re partway through a title, its remaining time replaces the full runtime.
- **Switch Profiles from Home.** Select the profile icon to open **Switch Profile** directly.
- **Choose Which Rows You See.** On **Movies**, **Shows** and **Services**, **Hide Row** turns off that tab’s row toggle. Turn it back on to restore the row.
- **A Shorter Continue Watching Menu.** Hold **OK** on a **Continue Watching** poster for its actions. **Info** has been removed from this menu.
- **Smoother Scrolling and Tab Switches.** After a pause on the home screen, more artwork is ready for your first scroll on **Movies** and **Shows**. Switching tabs is smoother too.

## 1.4-chadflix.13

### New
<!-- Spotlight -->
- **A New Mix Every Day.** Genre rows on **Home** keep each list’s order as the daily picks change. Choose **More** for the full list.

### Easier to use
- **More Room Between Choices.** The **Audio & Subtitles** menu sits just above the play bar, with more space between its columns.

## 1.4-chadflix.12

### Easier to use
<!-- Spotlight -->
- **Menus that take up less room.** Lists are smaller, with the title centred above the choices.
- **See more of the picture while you pick a language.** **Audio & Subtitles** is narrower. **More** opens one full list at a time.
- **A neater time-left tag.** On **Continue Watching** posters, the time left now sits in a small rounded tag.
- **Consistent wording.** Menus and buttons use the same capital-letter style everywhere, and **Hide Row** is shorter.

## 1.4-chadflix.11

### New
<!-- Spotlight -->
- **Save a title from its poster.** Hold **OK** for **Add To A Watchlist**, **Add To Liked Movies** or **Add To Liked Shows**. **Continue Watching** has the same choices.
- **Find your favorites in My Lists.** Open **My Lists** for **Liked Movies** or **Liked Shows**. Use **Like** on a title page, or like a poster from its menu and get a quick confirmation.
<!-- Spotlight -->
- **See when it ends.** Focus a title to see **Ends At** when its running time is known. If you’ve started it, you’ll see the time left too.
<!-- Spotlight -->
- **Explore more of a genre.** Choose **More** at the end of a genre row to open **Search** with that genre already selected.
- **Choose what you see in All Activity.** Open **Showing** to pick friends and activities. **Rated** is selected by default, and the newest activity comes first without a **Sort** menu.

### Easier to use
<!-- Spotlight -->
- **Pick up where you left off.** A corner tab in **Continue Watching** shows what’s waiting, like **2 New · 40 Min Left**. Trailers stay off in this row.
<!-- Spotlight -->
- **Fresh rows every day.** On **Movies** and **Shows**, genre rows bring you fresh picks each day from the list you chose in **Showing**.
- **Scroll down Home more smoothly.** While you rest on a card, the next rows get ready so your first trip down **Home** is smoother.
- **A clearer view of trailers.** Ratings and **Letterboxd** friend badges fade two seconds into a trailer.
- **Less repetition in genre rows.** On a row like **Action**, the line under the title skips the genre you already see in the row name.

### Fixes
- **Hold OK to open the menu.** Holding **OK** on a card opens its menu without starting playback.

## 1.4-chadflix.10

### Easier to use
<!-- Spotlight -->
- **Continue a movie with one press.** In **Continue Watching**, OK on a movie picks up where you left off. Hold OK and choose **Info** for its title page.
<!-- Spotlight -->
- **Titles line up on the title page.** A title's logo or name always starts at the same height, so pages look the same from one title to the next.
- **Tidier logos on Home.** The logo on the focused card sits neatly in its bottom-left corner.

## 1.4-chadflix.9

### Easier to use
<!-- Spotlight -->
- **More of the story on Movies and Shows.** The focused title's story shows four lines, and it sits closer to the line above it.
<!-- Spotlight -->
- **A tidier Audio & Subtitles menu.** The menu stays centred and nothing moves when you open **More**. Long lists scroll after five rows, and long track names fit.

## 1.4-chadflix.8

### Fixes
- **Small fixes for Letterboxd lists:** a **Sort** a list can't use, like **Recently Added** on the **Top 250**, now shows the list in its own order instead of an empty page. Cast names break between words, not in the middle of one.
- **Small fixes for What's New:** fix entries read as a title and a sentence, and the button says **Got It**.

## 1.4-chadflix.7

### Easier to use
<!-- Spotlight -->
- **Filters Opens In The Middle Of Search.** **Filters** is now a pop-up over **Search** with **Genre**, **Year**, **Directors & Cast**, **Studio** or **Network**, **Language**, **Movies** or **Shows** and **Clear All Filters**. Every row and column is reachable with the remote.

## 1.4-chadflix.6

### New
<!-- Spotlight -->
- **Letterboxd Lists Show The Film You're On.** A list page shows the focused film's title, up to five lines of plot, its cast and **Sort**. Cut-short plots come whole from TMDb.
<!-- Spotlight -->
- **Search Looks Like Your Lists.** **Search** uses the same page, with trailers playing in the picture as on **Home**. All filters sit behind one **Filters** button, with **Sort** under it.

## 1.4-chadflix.5

### New
<!-- Spotlight -->
- **A Letterboxd tab.** With Stremboxd installed, your friends' activity and Letterboxd lists move from **Movies** to their own tab. Reorder rows or turn them On or Off. **Settings → Customize Home → Letterboxd**
<!-- Spotlight -->
- **All your friends' activity.** On **Letterboxd**, **All Activity** shows what friends watched, by day. Filter by **Friends** and **Action**, **Sort** **Newest First** or **Oldest First**, and **Clear All Filters**.
<!-- Spotlight -->
- **An A24 row.** **Movies** has an **A24** row, On from the start. **Trending** shows A24's released films from every year. **Settings → Customize Home → Movies**
<!-- Spotlight -->
- **A cleaner loading screen.** While a title loads, you see its name and progress, not buttons. **Skip Intro** and **Next Episode** fill as they count down.

### Easier to use
- **Showing names its filter.** The **Showing** card at the start of a row always shows its filter, for example **Top Rated**, even when you're on another row.

### Fixes
- **Small fixes for Movies:** a row with no name now shows its add-on's name, for example **Public Domain Movies**.
- **Small fixes for lists:** press **Down** right after a list closes and it now moves, instead of being lost.

## 1.4-chadflix.4

### New
<!-- Spotlight -->
- **Trailer previews on Home.** Rest on a movie or show and its trailer plays inside the card, with sound. Move on and the poster is back at once. **Settings → Picture & Sound → Trailer Previews**
<!-- Spotlight -->
- **A tidier Settings.** Each section's name sits above its options. Rarely changed options moved to **Advanced**. Home options are in **Customize Home → General**, and **Profile & Add-ons** holds your profiles and add-ons.
<!-- Spotlight -->
- **Like and Watchlist on the title page.** The title page shows **Like** and **Watchlist** buttons, and the cast with their portraits.
- **Directors & Cast in a pop-up.** In **Search**, **Directors & Cast** opens over the posters, two rows for directors and two for cast.

### Easier to use
<!-- Spotlight -->
- **Smoother scrolling.** Moving up and down the rows is smoother on SHIELD. Holding a direction moves through the posters without the title and story flashing past, and the card you stop on is always fully on screen.
- **Calmer title page.** The title page fades in once, without the cast or buttons jumping, and **Resume** is selected first.
- **Better Back in Search.** **Back** from filtered posters reopens the menu you used. **Back** from the top row goes to the top bar.
- **One font everywhere.** Every screen uses the same typeface.
- **Even buttons.** Buttons in the same column or row are the same size.
- **Clearer names in Settings.** Labels and values are in Title Case, and **Highest Resolution**, **Subtitle Size** and **Blurred Background** have clearer names.

### Fixes
- **Small fixes for Settings:** **More Filters**, which only showed a message, is gone. **Up** from the first option goes back to its section.
- **Small fixes for the title page:** long show pages fit without scrolling, and the art's shade is only as dark as it needs to be.

## 1.4-chadflix.3

### New
<!-- Spotlight -->
- **A new Search.** The movie or show you rest on fills the top with its logo, ratings, story and cast. The filters sit in one row above the posters, and the posters move one row at a time.
<!-- Spotlight -->
- **Keyboard and Voice in the top bar.** Open **Search** and the magnifier becomes **Keyboard** and **Voice**. Search starts on **Voice**.
<!-- Spotlight -->
- **Sort in one place.** Choose **Popular**, **Top Rated**, **Newest** and more from **Sort** at the right of the filter row.
- **A pill that glides.** Moving between **Movies**, **Shows**, **Services** and **My Lists**, the white pill stretches to the next page and settles.

### Easier to use
- **Simpler filters.** The filters are **Genre**, **Year**, **Directors & Cast**, **Studio** and **Language**. **Clear** and **Country** are gone.
- **Faster to Search.** Press **Left** onto the magnifier and Search opens as quickly as any other page.
- **Tidier top bar.** No grey pill is left on the page you came from.
- **Easier to read.** Titles keep clear of the top bar, and cast photos show whole faces.
- **Even buttons.** Filter chips, **Sort** and the title page's buttons fit their words.

### Fixes
- **Small fixes for Search:** opening Search no longer lands in **Directors & Cast**. **Back** in **Custom Range** returns to **Year**, and **All** shows its tick.
- **Settings:** **Audio Language** is back in **Picture & Sound**.

## 1.4-chadflix.2

### New
<!-- Spotlight -->
- **Browse everything in Search.** Open **Search** and choose **People**, **Genre**, **Year**, **Studio**, **Language** or **Country** on the left. The movies or shows that match fill the screen.
- **Your way through Search.** Pick **Popular**, **Top Rated**, **Newest** or **More** above the posters. In **Genre**, set **Match** to **All** or **Any**. Rest on a poster to see its story, ratings and cast. **Voice Search** and **Keyboard Search** sit above the filters.
<!-- Spotlight -->
- **Watchlists.** Make your own lists in **My Lists**. Select **New Watchlist** and give it a name. To add a movie or show, hold **OK** on it and select **Save To Watchlist**. Each profile has its own lists on this TV.
<!-- Spotlight -->
- **New title page.** Movies and shows show the logo, details, cast and a column of buttons: **Play**, **More Episodes** and **More Like This**.
<!-- Spotlight -->
- **More Episodes.** On a show, select **More Episodes**. The seasons are on the left. Each episode shows its picture, name and story on the right.

### Easier to use
- **Simpler My Lists.** **My Lists** shows your watchlists, **Saved Movies** and **Saved Shows** on one screen.
- **Filter your saved titles.** The first card in **Saved Movies** and **Saved Shows** is **Showing**. Press **OK** on it to choose a genre, a year or the order.
- **Cleaner posters.** Posters in **My Lists** and **Continue Watching** no longer show a rating. The title page still does.
- **Settings with OK.** In **Settings**, press **OK** or **Right** to change a value. Press **Left** to go back to the menu.
- **Smoother top bar.** **Left** and **Right** move to the next tab you can see, and from the last tab to **Settings** and back.

## 1.4-chadflix.1

### New
<!-- Spotlight -->
- **Alder 1.4 inside.** ChadFlix now has the changes from Alder 1.4. The ChadFlix look, rows and player menus stay the same.
<!-- Spotlight -->
- **Titles in your language.** Titles, stories, posters and episode names follow the app language, not only English. Select **Settings → Language → App language**.
<!-- Spotlight -->
- **Fallback audio language.** With **My language first**, ChadFlix plays your language, then a second language, then English. To choose the second language or turn it off, select **Settings → Picture & Sound → Fallback audio language**.
- **New episode badges.** Choose how the **+1** on a series poster counts, or turn it off. Select **Settings → Profile → New episode badges**.

### Easier to use
- **The sharpest picture first.** When you press **Play**, ChadFlix picks the sharpest copy your TV can show. Your language and quality choices still come first. **Add-on's order** is now called **Any release**.
- **Faster start.** **Continue Watching** shows at once when ChadFlix opens, and background pictures load faster.
- **More in My Lists and Discover.** Above the posters, see the year, genre, seasons and ratings of the title you select. Its art shows behind its name.
- **A new What's New.** What's New fills the screen and shows the highlights first.

### Fixes
- **Full row names.** **More like** rows show the whole movie name.

## 1.3.1-chadflix.2

### New
<!-- Spotlight -->
- **Updates in ChadFlix.** ChadFlix finds new versions. It asks you before it installs them. To find a new version yourself, select **Settings → About → Updates**.
<!-- Spotlight -->
- **Audio & Subtitles menu.** In the player, move to **Audio & Subtitles** and wait a short time. A menu opens with the columns **Audio** and **Subtitles**. Each column shows the track in use, the best English track and the best track in the original language of the title. Each language shows once. Select **More** to see all tracks, and the codec and channels of each audio track. Subtitles from add-ons join the list when they arrive.
- **Appearance.** The **Audio & Subtitles** menu has a third column, **Appearance**, next to **Subtitles**. It has the rows **Size**, **Color** and **Background**. Move right from **Subtitles** to **Appearance**. Press **OK** or **Right** to change the value of a row. The change is at once. A sample line shows above the menu. Press **Left** or **Back** to go back to **Subtitles**. When you move to **Appearance**, **More** closes.
<!-- Spotlight -->
- **Info pop-up.** In the player, move to **Info**. A pop-up shows the logo, the year, the age rating, the length, the story, the ratings and the video and sound badges. The badges are only in this pop-up. The video continues to play. Move to another button to close the pop-up. **OK** on **Info** does nothing.
- **All Genres row.** **Movies** and **Shows** start with an **All Genres** row after **Continue Watching**. It shows titles from all genres. On **Shows**, it does not show news, soap or talk shows. Select the **Showing** card at the start of the row to change the list, for example **Top Rated**. To move or hide the row, select **Settings → Customize Home**.

### Easier to use
- **End time at the top left.** The player shows the end time at the top left, for example **Ends at 2:40 PM**. The clock and the name at the top left are gone. Trailers and live TV show no end time.
- **Audio and subtitle names.** **Audio** and **Subtitles** show only the language, for example **Korean**. Names of add-ons and providers no longer show. Names that uploaders put on tracks no longer show. Under **More**, a commentary, an audio description, a forced track or an SDH track also shows that word. The word comes from the flags of the track or from a word in its name. Only the word shows. Under **More**, audio tracks also show codec and channels, for example **Dolby TrueHD Atmos 7.1**. A track with no language shows **Track 2**. The number is the place of the track in its column. **Off** does not count.
- **Column width.** Each column is as wide as its longest row. The space between the columns is the same. A long name, for example **Portuguese (Brazil)**, no longer pushes **Appearance** off the screen.
- **Menu over HDR.** When the video is HDR, the **Audio & Subtitles** menu dims the picture more. The text in the menu is easier to read.
- **No picture size.** The player always shows the whole picture. **Zoom** and **Stretch** are gone.
- **No Sleep Timer.** The player no longer has a Sleep Timer.
- **No Clear dialogue in the player.** To turn **Clear dialogue** on or off, select **Settings → Picture & Sound → Clear dialogue**.
- **No subtitle timing.** The player no longer has controls to move subtitles earlier or later. If subtitles are out of time, select **More** and select a different subtitle.
- **Simpler badges.** The badges in the player no longer show the audio language, the subtitle language or the debrid service. **REMUX** now shows as **BLU-RAY**. The channels, for example **5.1**, always show when ChadFlix knows them.

## Unreleased

## 1.4

### New

- **Movies in your language.** Titles, stories, posters and episode names follow Alder's language, not only English. Select **Settings → Language → App language**.
- **Torrentio without Real-Debrid.** Choose a **P2P** source from Torrentio and play it right in Alder, without a debrid account.
- **Meet the new Discover tab.** Browse movies, shows and anime in **Discover**. Filter by genre, decade or streaming service in your country.
- **Anime has its own tab.** Open **Anime** when your add-ons offer an anime catalog. Pick a series to browse its seasons and episodes.
- **Watch at your speed.** Choose 0.75× to 2× in **Playback speed**. Alder remembers your choice for the next episode.
<!-- Spotlight -->
- **Use an external player.** Choose a video app installed on this TV. Alder passes it the stream, playback position and selected subtitle. **Settings → Streams → Video player**.
- **Find more sources.** Alder checks more add-ons for each title. Slower debrid add-ons have up to 45 seconds to answer.
- **Fill more of your TV screen.** Choose **Zoom** or **Stretch** to make black bars smaller. **Audio & subtitles → Sync & Style → Picture**.
- **Read comfortably from the sofa.** Make text, posters and buttons larger across Alder. **Settings → Picture & Sound → Text and poster size → Large**.
- **Hear lossless surround sound.** Alder can send Dolby TrueHD and DTS-HD to compatible audio equipment. When direct output fails, Alder decodes the same track on the TV.
- **See Letterboxd scores in Alder.** Show a film’s Letterboxd rating beside IMDb or on its own. Add a free **MDBList key** to use Letterboxd. **Settings → Profile → Ratings**.
- **New episodes at a glance.** A **+1** on a series poster means one episode came out since you last watched. Count aired episodes left in the season or turn badges off. **Settings → Profile → New episode badges**.
- **Use Alder in Arabic.** Read menus, buttons and settings in Arabic. **Settings → Language → App language → العربية**.
- **Send a crash report from your TV.** If Alder crashes, you can send a report the next time you open it. The report leaves out your account details.

### Easier to use

- **Home opens in half a second.** **Continue** shows right away, even after a night off, and background pictures come in faster.
- **The sharpest picture, first.** Press Play and Alder picks the sharpest copy your TV can show, not the first one an add-on lists. Your language and quality choices still come first. The **Add-on's order** choice is now called **Any release**.
- **See the updated My Alder.** The README shows how title details appear above the posters.
- **More space in My Alder.** The title and its details have more room below the filters.
- **Brighter art in My Alder and Discover.** The title you select lights up behind its name, and the posters stay easy to see.
- **See more in Discover.** Above the posters, see a title's year or run, genre, seasons and ratings, like in **My Alder**.
- **See more in My Alder.** See a title's year, genre, seasons and ratings. If you add it on this device, see the date too.
- **See Alder in action.** New pictures in the README show Home, Search, My Alder, and the player on a TV.
- **A cleaner look from Home to playback.** Browse with consistent poster cards and smoother transitions. See more of the picture behind the player controls.
- **Find your saved titles in My Alder.** **My Alder** puts your list in a poster grid you can filter by **Genre** or **Year**. Alder asks before removing a title.
- **Put your favorite tabs first.** Show, hide or reorder tabs, including tabs from your add-ons. **Settings → Profile → Tabs**.
- **Change streams and keep your place.** **Change stream** leaves the picture visible while you choose. The new stream picks up at the same point.
- **Compare streams before you press Play.** Check file size, audio format, seeders and debrid status. You can also show the original listing. **Settings → Streams → Source list → As the add-on writes it**.
- **Get to the right title faster.** **Search** puts closer matches first. Type “Matrix” and **The Matrix** appears ahead of the short film called “Matrix”.
- **Find subtitles that match your video.** Alder puts matching subtitles first. Choose **Gray** when you want softer text in a dark room.
- **Keep your place in Movies and Shows.** When you return to a row, the poster you left is still in focus.
- **Find what’s new in Alder.** The release notes show sharper TV pictures, full titles and settings paths.
- **Know what to try when a stream fails.** Alder names the add-on or service that failed and suggests a next step.

### Fixes

- **Full row names.** **More like** rows show the whole movie name, and long row names end with a whole word instead of stopping mid-word.
- **Keep your audio language.** **My language first** tries your language, then English. Select **Settings → Picture & Sound → Fallback audio language** to try another language before English or turn fallback off.
- **Keep your watch progress offline.** Alder saves where you stopped on the TV and sends it to Stremio again when it can connect.
- **Resume from the same spot.** **Continue Watching**, the title page and the player now use the saved position. This also works if you press **Play** before the title page finishes loading.
- **See Skip intro on more episodes.** The button appears on more anime and MKV videos. It can also reappear when you go back into the intro.
- **Keep browsing when an add-on fails.** One failed add-on can no longer clear **Home**. Adding an add-on also keeps your existing list intact.
- **Fewer pauses on large 4K files.** On TVs with enough memory, Alder can keep up to 200 MB of video ready to play.
- **See why an add-on found no sources.** The source list shows which add-ons came back empty and what happened.
- **Stay on the same stream through short dropouts.** A brief network interruption gives the current stream a chance to recover.
- **Load more subtitle files correctly.** Alder handles subtitles from SubDL and OpenSubtitles, subtitles in ZIP files, and Arabic, Polish and Russian text more reliably.
- **Stay paused when you come back.** A video you paused stays paused when you leave Alder and return.
- **See the right Watch Next items on Google TV.** The row follows the active profile. Alder also keeps its channel logo and shows a clearer launcher icon.
- **Open Alder on older TVs again.** Fixed a startup crash on Android 6 and 7 and reduced memory use on older devices.
- **Get the right 4K label and source.** Wide 4K films show **4K**, and **Best picture** can choose a 4K source even on TVs that report a lower resolution.
- **Keep locked profiles behind their PIN.** Alder asks for the PIN when you enter a locked profile from the profile picker.
- **Keep sign-ins tied to this TV.** Android backups exclude Alder profiles, sign-ins and PINs. Sign in again when you move to another TV.
- **Reopen Alder after switching back to an older build.** Fixed a startup crash when Alder reads a profile saved by a newer build.
- **Keep Search results steady as add-ons reply.** Visible posters load first. If a poster still fails after a retry, its card shows the title name.
- **Keep remote focus when the screen updates.** Focus stays on the title page while its details refresh. Removing the last **Continue Watching** poster moves focus to the next row or the top bar.
- **Keep Discover results in step with your filters.** Fast filter changes show the latest results. Larger text leaves room for the filter bar, and Right works across **Discover** and **My Alder** filters in Arabic.

## 1.3.1

### Fixes
- **Alder.apk download.** The release file uses the Alder.apk name.

## 1.3

### New
<!-- Spotlight -->
- **Alder in your language.** Alder shows menus, buttons and settings in Spanish, Portuguese, French, German, Hindi or Italian. Alder uses the TV language. To change it, select **Settings → Language → App language**.
<!-- Spotlight -->
- **Trailers on the title page.** Select **▷ Trailer** on a movie or show to play its trailer. Alder does not add trailers to your watch history.
- **Subtitle colors.** Choose White, Yellow, Cyan, Cream, or Warm white in **Settings → Subtitles** or while you watch in **Audio & subtitles**.
<!-- Spotlight -->
- **Live TV and sport.** If your add-ons have TV channels, sport or events, select **Live** at the top. Select a channel to play it. To choose a source, hold OK.
<!-- Spotlight -->
- **Directors and cast.** See directors and lead actors on the title screen. Select a person to see their other works. A label shows the title and year of the focused poster. Select **ⓘ** to see the full story and all cast members with portraits.
<!-- Spotlight -->
- **Chapter markers and chapter snap.** See chapter marks and intro marks on the progress bar. Press Up on the bar to jump between chapters.
<!-- Spotlight -->
- **Clear dialogue.** Turn on **Settings → Clear dialogue** to boost voices above music and loud effects on TV speakers. You can also turn it on while you watch.
- **Foreign audio subtitles.** Alder can start subtitles automatically only when the audio is in a different language. Select **Settings → Subtitles → Foreign audio only**.
- **Still watching?** If you do not press a remote button for 3 episodes, Alder stops before the next episode. Select **Play** or **Exit to Home**.
- **Sleep timer.** In the player, select **Audio & subtitles**, then select **Sleep**. Choose **After this episode** or **In 60 min**.
- **Mark episodes as watched.** Hold OK on an episode in the episode guide. Select **Mark as watched**, **Mark as unwatched**, or **Mark previous episodes watched**. Hold OK on a season button to mark all episodes of that season.
- **New episode tags.** A tungsten tag shows on Continue Watching when a new episode is available.
- **Protect unreleased episodes.** Alder shows the air date for future episodes and disables playback until they air.
- **Default tab.** Choose which tab opens when you start Alder. Select **Settings → Profile → Default tab**.
- **Show or hide tabs.** Turn tabs on or off in **Settings → Profile**.
- **Featured rows on Home.** Show top recommendations and popular titles below Continue Watching. Turn on **Settings → Profile → Featured on Home**.
- **Hide rows.** Hold OK on a title in a row, then select **Hide row**. To put it back, select **Settings → Profile → Hidden rows**.
- **30 GB file limit.** Select **30 GB** in **Settings → Largest file**.
- **Blur episode thumbnails.** Turn on **Settings → Profile → Blur episode thumbnails**. Alder blurs pictures of unwatched episodes to prevent spoilers.

### Easier to use
<!-- Spotlight -->
- **House Lights logos.** Alder uses the tungsten mark on the TV banner, transparent app icon, and small transparent logo. The profile picker and Settings headers use vector art.
- **Content ratings on the title page.** A badge shows the content rating, for example PG-13, R, or TV-MA, before the year.
- **Compact Up next prompt.** The Up next card uses a smaller width, smaller text, and a single Next episode button.
- **QWERTY Search keys.** The Search keyboard uses QWERTY letter rows. The microphone icon stays dim until voice search is available.
- **Audio and subtitle tabs.** Select **Subtitles**, **Audio**, or **Sync & Style**. Active, preferred, and recent tracks appear first. Adjust subtitle sync in the panel.
- **Clearer title page.** Cast names stay clear in dark glass capsules.
- **Clearer menus.** Add-on lists, Search, and choice menus use glass that is easy to read.
- **Clearer player controls.** The control bar shows more video. Player tags and panels use dark glass.
- **What's new showcase.** The update screen shows important changes first. Select **See all changes** to read the full list.
<!-- Spotlight -->
- **Direct play.** When you select Play, Alder starts the video directly. A progress indicator shows while Alder finds the best source. To see all sources, hold OK.
<!-- Spotlight -->
- **Cinematic video start.** When you select Play, Alder shows the title art and bottom controls immediately. The progress bar pulses with warm light while Alder connects to the source, and the video fades in smoothly.
- **Format and debrid badges in the player.** Open the player controls to see badges for resolution, Dolby Vision, HDR, Dolby Atmos, DTS, audio language, subtitles, and your debrid service below the title.
- **Faster access to Audio & subtitles.** Press Left once from Play / Pause in the player to open **Audio & subtitles**.
- **Live subtitle sync.** Adjust subtitle delay with Left and Right while the video plays. This works for embedded subtitles and add-on subtitles.
- **Close player controls.** Press Back to close the controls while the video plays. Press Back again to leave the player.
- **Exact subtitle remembered.** When you play a video again, Alder uses the exact subtitle track that you selected before.
- **Update notification dot.** A dot on your profile avatar shows when a new version of Alder is ready.
- **Install an update from the profile menu.** Select your profile avatar, then select **Install update**. Alder installs version 1.3 over version 1.2.
- **Faster update checks.** Alder checks for new releases every 4 hours instead of once a day.

### Fixes
- **Subtitle language list in Audio & subtitles.** All add-on subtitle languages appear under Subtitles. Quick sync sits below the list so remote focus moves smoothly.
- **Up next episode card.** When credit times are available, Alder shows Up next only after the credits start. The fallback starts in the final 15 to 25 seconds.
- **Skip intro button.** Alder reads MKV intro chapters first. Alder filters IntroDB segments with low confidence and stops false prompts at the start of a video.
- **Remote focus and scroll in Audio & subtitles.** When you select a track, remote focus stays on it and the list keeps its position. The list moves smoothly and stays in its panel.
- **Smoked glass overlay in Audio & subtitles.** The Audio & subtitles sheet uses the Alder smoked glass recipe for high contrast over video.
- **Cleaner title page.** The light around **Play** and **Resume** sits in the center. Cast names stay inside the screen margins. Action buttons align in the center.
- **Install on Fire TV.** Alder installs on Fire TV and Fire OS devices without a package parse error.
- **Support older TV devices.** Alder supports Android 6.0 and Fire OS 6 devices, such as Fire TV Stick 4K.
- **Cleaner player controls.** The audio, subtitle, format, and debrid badges sit in one row below the title, and the top progress bar no longer appears while you seek.
- **Back button on Android 16.** The Back button closes panels and player controls correctly on Android 16.

## 1.2

### New
- **Sources in your language.** Select a language above the source list. Alder shows only the sources in that language.
- **All audio and subtitle languages.** Select them in **Settings**. Each profile keeps its own languages.
- **Alder keeps your player choices.** The next episode starts with the audio and the subtitles that you selected.
- **Remove titles from Continue Watching.** Hold OK on a title. To put it back, select **Settings → Profile → Hidden from Continue Watching**.
- **See the debrid service.** The source list and the player show the service, for example **RD** for Real-Debrid.

### Easier to use
- **Help when there is no source.** Alder tells you why. Scan the QR code to set up the add-on on your phone. Then select **Try again**.
- **See your subtitles quickly.** The player shows the audio and the subtitles that play.
- **What's new after each update.** To read it again, select **Settings → About → What's new**.

### Fixes
- **Fixed sources that did not show.** Add-ons with an http:// address work. Some add-ons do not block Alder now. Dolby Vision sources show on all TVs.
- **Fixed skip forward.** Some movies, for example .ts files, do not start again from the beginning.
- **Fixed empty pages.** When an add-on gives no details, Alder uses the next add-on. All AIOMetadata catalogs show.
- **Fixed sign-in problems.** A profile stays after Stremio signs it out. Alder tells you when 2 profiles use the same account.
- **Fixed updates on Fire TV.** Alder does not stop during an update.
- **Fixed language problems.** Subtitles and audio tracks match in all add-ons.

## 1.1

- Each profile keeps its own streaming add-ons. Add-ons that you add or remove in Stremio show in Alder on the next page.
- Continue Watching shows correctly when Home opens for the first time.
- The **Audio & subtitles** panel in the player opens correctly.
- In **Search**, the selected poster is no longer cut off at the top.

## 1.0

- **Press Play and it plays.** Alder picks a good source and starts it. Hold OK on **Play** to see every source.
- **Automatic fallback.** When a stream fails, Alder tries the next one from the same second.
- **Only what your TV can play.** Alder checks your TV for 4K, HDR, Dolby Vision, HEVC, AV1 and DTS. It hides files that the TV cannot play.
- **Profiles.** Up to 5 profiles, each with its own Stremio account. A PIN is optional.
- **Stream preferences in plain words:** **Best picture**, **Balanced** or **Fast start**.
- **Series.** The next episode keeps the same release and quality. **Skip intro** is built in.
- **Continue Watching on the Google TV home screen.**
- **Frame-rate matching.** The TV changes to the film's frame rate.
- **Sync with Stremio.** Watch progress matches your phone and computer.
- **Updates.** Alder finds new versions on GitHub and installs them.
