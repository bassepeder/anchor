<p align="center">
  <img src="docs/icon.svg" width="120" alt="Anchor icon">
</p>

<h1 align="center">Anchor</h1>

<p align="center">
  <img src="docs/screenshots/home.png" width="200" alt="Home">
  <img src="docs/screenshots/sites.png" width="200" alt="Sites">
  <img src="docs/screenshots/places.png" width="200" alt="Places">
  <img src="docs/screenshots/rules.png" width="200" alt="Rules">
  <img src="docs/screenshots/home-dark.png" width="200" alt="Home in dark mode">
</p>

Anchor is an Android app that blocks adult content and endless feeds, in Chrome and in every other app, and hides the apps you don't want on your phone. It runs as device owner, so it can't be uninstalled or switched off in Settings.

Stricter settings apply right away. Looser ones need an unlock. You ask for one in the app, then restart the phone a set number of times, hours apart. The recommended preset is 3 restarts 12 hours apart, slow enough that you can't lift a block on impulse.

For the first hour after you turn protection on, everything can still be changed or turned off without an unlock. Use it to check that the apps you need still work.

## What device owner means

Device owner is the highest management role Android has. It was built for company-managed phones. A phone has at most one device owner, and it can only be set over adb on a phone with no accounts on it.

- Device owner lets Anchor lock settings, hide apps, set Chrome's policies, force its own always-on VPN, block its own removal and install its own updates.
- Home > Turn Anchor off lifts every block, but Anchor stays device owner, so you can turn it on again without a computer. After the first hour, turning it off takes an unlock.
- To uninstall a release build, turn it off and then tap Give up device owner on Home. The only other way is a factory reset from recovery mode, which wipes the phone.
- Android treats the phone as managed and may show a notice saying so. You can't add a work profile, and apps that check for management, such as some banking and company apps, may behave differently.
- There's no account and no Anchor server. Your position never leaves the phone. Anchor only goes online for DNS lookups (Cloudflare, or the network's own DNS when that's blocked) to download the adult-site list and its own updates, both from GitHub, and to load the map from OpenStreetMap while you're picking a place.

Try a debug build first. adb keeps working there and can remove it.

## Setup

<p align="center">
  <img src="docs/screenshots/onboarding-welcome.png" width="200" alt="Welcome">
  <img src="docs/screenshots/onboarding-presets.png" width="200" alt="Presets">
  <img src="docs/screenshots/onboarding-friction.png" width="200" alt="Unlock friction">
  <img src="docs/screenshots/onboarding-finish.png" width="200" alt="Summary">
</p>

The setup wizard starts from one of four presets. Each one adds to the one above it.

| Preset | Blocks | Unlock |
|---|---|---|
| Essentials | Adult content, bypass tools | 2 restarts, 6 hours apart |
| Balanced (recommended) | + social feeds, short videos | 3 restarts, 12 hours apart |
| Focused | + gambling, dating, strict YouTube | 3 restarts, 12 hours apart |
| Just a phone | + video and streaming, no new apps | 5 restarts, 24 hours apart |

## Sites

- Adult content and bypass tools (proxies, Tor, translation proxies) are always blocked. Social feeds, short videos, video and streaming, gambling and dating can each be switched on.
- You can block your own sites, including paths like `youtube.com/shorts`, and add sites to an "Always allowed" list when something is blocked by mistake.
- Known adult sites come from the [HaGeZi NSFW list](https://github.com/hagezi/dns-blocklists), refreshed weekly. Sites on it that belong to a category, such as Tinder under Dating, are only blocked while that category is on.
- Cloudflare for Families is the upstream DNS. It also blocks malware and some piracy and archive sites. Sites on your "Always allowed" list are looked up without its filtering.

## Places

A place allows a few blocked sites while you're there, such as YouTube at the gym. Block the site under Sites, add the spot under Places, on a map or by standing on it, then allow the site there.

- It only works while location is on. Anchor never turns it on or asks you to. Leave it off, turn it on when you arrive, and Anchor finds your position by itself, also when it's closed.
- Turning location off blocks the sites again right away. Leaving with location still on does too, usually within a couple of minutes.
- With no recent, precise position, or one from a mock location app, the sites stay blocked. The same goes after a restart.
- Saving a place is free. Allowing a site there, or making a place with sites bigger, needs an unlock. Removing a site or a place is instant.
- The map never opens at your own position, since loading that area would give it away. OpenStreetMap does see which areas you look at.
- Places need Anchor's DNS filter, and location set to **Allow all the time** with precise location on.

## Apps

- Any app can be hidden with one tap. Hidden apps stay installed and keep their data.
- Every browser except Chrome and Brave is hidden, including ones installed later. So are apps in the categories you've switched on.
- The phone, SMS, home screen and Settings apps can't be hidden.

## Chrome and Brave

Chrome is locked down with managed policies: the blocklists, no incognito, no secure DNS of its own, SafeSearch, YouTube restricted mode, Google's adult-site filter and no article feed. You can check them on the phone at `chrome://policy`.

Brave gets the same policies. It's built on the same code, but check `brave://policy` to see that it follows them. If it doesn't, only the DNS filter works there: whole sites are blocked, but not paths like `youtube.com/shorts`, and private tabs stay available.

## DNS filter

- On by default. It runs on the phone as an always-on VPN that only handles DNS lookups, so blocking works in every app.
- It forces SafeSearch on Google, Bing and DuckDuckGo, and YouTube restricted mode, in every app.
- It catches apps that try to use public resolvers such as Google, Cloudflare, Quad9, NextDNS or AdGuard directly.
- On networks that block outside DNS, like some gym, hotel and office Wi-Fi, Anchor uses the network's own DNS servers. Everything on Anchor's lists stays blocked.
- Anchor tests its own tunnel when the screen turns on and every few minutes. If it's stuck, Anchor rebuilds it. If that doesn't help, it closes the tunnel, so you're online without the filter rather than not at all.
- If you use AdGuard, turn Anchor's filter off. Anchor then frees the VPN slot for the AdGuard app, and can lock Private DNS to your own hostname (`xxxxxxxx.d.adguard-dns.com`) so it can't be switched off.

## Rules

- The number of restarts an unlock needs (1-5), the hours between them (1-48) and how long an unlock stays open (10-60 minutes).
- Strict YouTube.
- Freeze apps, which stops any new installs.
- Lock developer options, which turns off developer options and USB debugging. Release builds only, on by default.

## Updates

A release build installs new GitHub releases by itself, so a locked phone doesn't need adb or sideloading to update. Android only accepts updates signed with the same key.

## Always locked

- In Settings: VPN, Private DNS, date and time, extra users, app cloning, private space and factory reset.
- Release builds also turn off safe mode and sideloading.

## Build and install

- [Build](docs/build.md): build the debug or release APK yourself.
- [Install](docs/install.md): put it on a phone and make it device owner over adb.

## Testing on a debug build

Before moving to a release build, check on the debug build that:

- Blocked sites fail in Chrome and in other apps, and `chrome://policy` lists the policies.
- Google image search is SafeSearch-filtered in the Google app too.
- A place allows its sites when you turn location on there, and blocks them when you turn it off.
- Samsung Internet is hidden, and a newly installed browser gets hidden.
- Banking apps work with the filter on.
- The adult-site list downloads (Sites tab), and the unlock flow works.
- With the filter off, AdGuard works and the Private DNS lock holds.

## Built-in lists

Categories live in [`categories.txt`](app/src/main/assets/categories.txt). The format is documented at the top of the file.

## Limits

- Factory reset from recovery mode can't be blocked. It is the way out if something breaks.
- Shorts and Reels inside the YouTube and Instagram apps can't be blocked. Hide those apps instead.
- If Anchor crashes or has to close its tunnel, sites aren't filtered until it's running again, which takes up to about 10 minutes.
- On a network where Anchor has to use the network's own DNS, adult sites that only Cloudflare knows about aren't blocked.
- A page or video that's already open when you leave a place can keep playing until it loads something new.
- Freeze apps can stop app updates too.

## AI policy

If your code was summoned by a prompt, don't bring it to me. Seriously, go rethink your life decisions.
