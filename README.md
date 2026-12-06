<div align="center">
  <img src="docs/chadflix/chadflix-logo.png" alt="ChadFlix" width="100%">

  <img src="docs/chadflix/home.jpg" alt="Movies tab" width="100%">

  <h1>ChadFlix for Android TV</h1>

  <p>The ChadFlix look and home page on <a href="https://github.com/aradhyas8/Alder">Alder</a>, a Stremio app for Android TV. Built for and tested on the Nvidia Shield TV Pro.</p>

  <p>
    <a href="#features"><b>Features</b></a> ·
    <a href="#before-you-install"><b>Before You Install</b></a> ·
    <a href="#install"><b>Install</b></a>
  </p>

  <p><b><a href="https://paulgithitgub.github.io/ChadFlix-Alder/">Try ChadFlix In Your Browser →</a></b><br>
  <sub>Use the arrow keys, Enter and Backspace. Made-up titles; nothing streams.</sub></p>
</div>

An unofficial fork of Alder. This page lists only what ChadFlix changes. Playback, source picking and Stremio sync
are Alder's own: see [Alder](https://github.com/aradhyas8/Alder).

## Features

<table>
  <tr>
    <td width="50%" valign="top"><img src="docs/chadflix/trailer-preview.gif" alt="Trailer preview on Home"><br><b>Trailer Previews.</b> Rest on a movie or show on Home and its trailer plays inside the card.</td>
    <td width="50%" valign="top"><img src="docs/chadflix/search.jpg" alt="Search"><br><b>Search.</b> The title you rest on fills the top with its trailer, ratings, story and cast. Filters and Sort sit above the posters.</td>
  </tr>
  <tr>
    <td valign="top"><img src="docs/chadflix/continue-watching.jpg" alt="Continue Watching row"><br><b>Continue Watching.</b> Pick up where you left off. Each poster shows the time left and new episodes, and the one you're on shows when it ends.</td>
    <td valign="top"><img src="docs/chadflix/directors-cast.jpg" alt="Directors and Cast picker"><br><b>Directors &amp; Cast.</b> Pick a director or actor from a pop-up, or type a name, to see their films.</td>
  </tr>
  <tr>
    <td valign="top"><img src="docs/chadflix/letterboxd-friends.jpg" alt="Letterboxd Following"><br><b>Letterboxd Following.</b> See your friends' activity: what they watched, liked and saved.</td>
    <td valign="top"><img src="docs/chadflix/letterboxd-yours.jpg" alt="Your Letterboxd lists"><br><b>Your Letterboxd.</b> Your watchlist, liked films, diary and recommendations, each as a list.</td>
  </tr>
  <tr>
    <td valign="top"><img src="docs/chadflix/letterboxd-lists.jpg" alt="Letterboxd lists"><br><b>Letterboxd Lists.</b> Your lists and lists you've liked, with Popular This Week and the Top 250 below.</td>
    <td valign="top"><img src="docs/chadflix/showing-tile.jpg" alt="Showing tile"><br><b>Showing Tile.</b> The first card of each genre row picks its list, like Trending, New Releases, Most Watched or Top Rated.</td>
  </tr>
  <tr>
    <td valign="top"><img src="docs/chadflix/customize-home.jpg" alt="Customize Home"><br><b>Customizable Home Page.</b> Turn rows on or off and reorder them, separately for Movies, Shows, Services and Letterboxd.</td>
  </tr>
</table>

**Settings › Advanced › Confirm Before Exit** is on by default for each TV. Turn it off to leave a movie or episode
with one press of Back when the player controls are hidden. Trailers and live TV always skip the prompt.

**Subtitles** use your profile’s size, color and background while keeping bold and italic dialogue. Tracks labeled
Image keep their original artwork. The subtitle menu expands to show the language, image label and, under More,
the track’s role. With subtitles on, the player prefers full dialogue over signs-only tracks. At startup it can
restore your chosen add-on or select one in your language, including Indonesian, Croatian, Serbian and Bosnian.
If an add-on arrives after the stream starts loading, it appears in the menu and the current track continues.
Selecting the new file yourself reloads the stream at your position.

Letterboxd in ChadFlix comes from [Stremboxd](https://stremboxd.com), a Letterboxd add-on for Stremio by esp4ce
([code on GitHub](https://github.com/esp4ce/stremio-letterboxd-addon)). Set it up at
[stremboxd.com/configure](https://stremboxd.com/configure) and install it in Stremio. Friends and your diary need its
Full access sign-in. Some features need a paid Stremboxd Supporter plan, including staying signed in and auto-sync.
Without it, sign in again at stremboxd.com/configure when ChadFlix says you're signed out.

## Before You Install

ChadFlix plays what your Stremio add-ons find. Set these up once, on a computer or phone:

1. **Stremio account.** Sign up at [stremio.com/register](https://www.stremio.com/register).
2. **Real-Debrid.** Sign up at [real-debrid.com](https://real-debrid.com) and buy a premium plan. Signed in, open
   [real-debrid.com/apitoken](https://real-debrid.com/apitoken) and copy your API token.
3. **Torrentio.** Open [torrentio.strem.fun/configure](https://torrentio.strem.fun/configure). Set **Debrid Provider**
   to Real-Debrid, paste the token into **API Key**, then press **Copy Link**.
4. **Add it to Stremio.** Sign in at [web.stremio.com](https://web.stremio.com), open the add-ons page, paste the link into
   the search box and install it.

Keep that link private: it holds your Real-Debrid token. ChadFlix loads your add-ons when you sign in on the TV.

## Install

Claude installs ChadFlix on your TV over your home network. After that, ChadFlix updates itself.

You need a Mac, Windows or Linux (Ubuntu 22.04+ or Debian 12+) computer on the same network as the TV, and the
[Claude desktop app](https://code.claude.com/docs/en/desktop-quickstart) with a paid plan, which the Code tab needs.

### 1. Turn On Network Debugging

On an Nvidia Shield (Android 11):

1. Go to **Settings › Device Preferences › About** and press **Build** seven times.
2. Go to **Settings › Device Preferences › Developer options** and turn on **Network debugging**.
3. Note the address it shows, like `192.168.1.50:5555`.

On other TVs with Android 13 or newer (untested, menu names vary):

1. Go to **Settings › System › About** and press **Android TV OS build** seven times.
2. Go to **Settings › System › Developer options › Wireless debugging**, turn it on and allow it on this network.
3. Note the address it shows. When Claude asks for a pairing code, choose **Pair device with pairing code**: that
   screen has its own port and a code.

### 2. Ask Claude

In the Claude desktop app, open **Code**, choose **Local** and an empty folder, then paste this with your TV's address
in the first line:

```text
My TV's network debugging address is: <IP:PORT>

Install ChadFlix on that TV.

1. Find adb on this computer. If it's missing or has no pair command, show me Google's license
   and ask me before downloading Android SDK Platform-Tools from
   https://developer.android.com/tools/releases/platform-tools
2. Download ChadFlix.apk into this folder, from this address only:
   https://github.com/PaulGitHitGub/ChadFlix-Alder/releases/latest/download/ChadFlix.apk
   Check its SHA-256 against the asset's "digest" in:
   https://api.github.com/repos/PaulGitHitGub/ChadFlix-Alder/releases/latest
   Stop if they differ or you can't read the digest.
3. Ask me whether the TV says "Network debugging" (like an Nvidia Shield) or "Wireless debugging".
   Only for Wireless debugging, ask me for the pairing address and code, then run:
   adb pair <PAIRING IP:PORT> <CODE>
4. Run: adb connect <IP:PORT>
   Then check with: adb devices
   If it says unauthorized, wait for me to allow this computer on the TV.
5. Ask me to confirm nothing is playing on the TV, then run:
   adb -s <IP:PORT> install -r ChadFlix.apk
   If that fails, tell me why. Don't uninstall anything or change TV settings without asking.
6. Check it with: adb -s <IP:PORT> shell pm path team.cyborgs.chadflix
   Then run adb disconnect <IP:PORT> and remind me to turn network debugging off.
```

If you built ChadFlix yourself before, Android refuses this update because the signing key differs. Uninstall that
copy first. The settings on the TV are lost. Your Stremio account stays.

### 3. Allow the Computer

When the TV asks to allow debugging, choose **Allow**. On a Mac, also allow local network access if macOS asks.

### 4. Finish on the TV

1. Open **ChadFlix** and sign in to Stremio with the code on screen. It installs next to Alder if you have it.
2. Turn network debugging off again. While it's on, never forward its port on your router.

## Updates

ChadFlix offers new versions itself: choose **Install** when it asks, then again when Android asks. The first time,
allow ChadFlix to install apps. Android 11 closes ChadFlix when you do: open it again and choose
**Settings › About › Updates** to finish. Your profiles and settings stay.

---

Unofficial; not supported by the authors of Alder. Based on [Alder](https://github.com/aradhyas8/Alder) by aradhyas8,
GPL-3.0 ([LICENSE](LICENSE)). This product uses the TMDB API but is not endorsed or certified by TMDB.
