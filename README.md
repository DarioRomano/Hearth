# Hearth

A household's cooking and shopping in one place: shared shopping lists, notes,
a recipe book you can fill by photographing recipes, and a "ran out" list so
nothing gets forgotten on the next shop.

Hearth runs on your own NAS. One small container holds the database and serves
a web app for your PC; the Android app talks to the same server. Your data
stays at home.

![The web app: a shopping list in all three looks, Haku and Milo's page, notes and a recipe](docs/screenshots/web.png)

![The Android app](docs/screenshots/android.png)

![Haku and Milo's page](docs/screenshots/cats.png)

## Features

- **Households.** Sign up, start a household, and invite people with a
  six-character code. Everyone in it sees the same data, live, on the web and
  on their phones.
- **Shopping lists.** As many as you like. Each is either shared with the
  household or private to you. Type "2 l milk" and the quantity is split out,
  or paste a whole list at once (one item per line). Things to buy are sorted
  by aisle (fruit & veg, bakery, dairy & eggs, ...) in the order you walk a
  shop, and what the household often buys is one tap away. Tick items into the
  cart, clear them when done (with Undo), share or copy the list as text.
  **"I'm at the shop"** tells the others' phones, so they can add what's
  missing (see [News on your phone](#news-on-your-phone)).
- **Say it.** Tap the microphone on a list and say "milk, eggs and bread":
  each becomes its own item. On Android, long-press the app icon for
  *Add by voice* or *Shopping list*, or share text from any app (a recipe's
  ingredients, a message) into Hearth to add it line by line.
- **Receipts.** Take a picture of the receipt after shopping; that's all it
  needs. Hearth reads the shop, the day, the total and the prices, and keeps
  them under **Spending**. Then it offers to tick off what you bought and to
  mark the staples as in stock again; you check the matches before anything
  changes. On Android, long-press the app icon for *Photograph a receipt*. A
  photo taken without signal waits on the phone until Hearth can read it. The
  same receipt photographed twice counts once, and the photo itself isn't kept.
- **Spending.** What the household spent on groceries each month, compared with
  the month before, and what **got more expensive**: the same product in the
  same shop, against the first price in the year before. Correct or remove a
  receipt there if something was misread. With an AI key the server reads the
  receipts. Without one, the Android app reads them on the phone: less
  accurate, and good for the monthly total but not for comparing prices.
- **Shopping without signal (Android).** Lists are kept on the phone: they
  open in a shop with no connection, and ticking, adding and removing are sent
  to Hearth when the connection is back. A **home-screen widget** shows
  what's left on the list; tap a thing to tick it off.
- **Ran out.** Flag anything that ran out ("eggs"). Flagged items appear at the
  top of *every* shopping list until someone buys them. Hearth remembers them
  as staples, so next time it's one tap. Or **scan the barcode** of the empty
  pack: the first time, Hearth looks the product up on
  [Open Food Facts](https://world.openfoodfacts.org) (or asks you for a name)
  and remembers it, so from then on a scan is all it takes.
- **Calendar.** Birthdays, bin days, the dentist, trips: one shared calendar,
  with repeats (weekly, fortnightly, monthly, yearly) and an emoji picked from
  the title. The meals picked on the plan show on it too. Mark a trip as
  *away* and the meal plan shows who's not home for dinner. Events marked
  *remind* are sent to phones the evening before. On PiDash, the next two
  weeks join the TV's agenda.
- **Home (Home Assistant).** Lights, plugs, blinds, scenes, the thermostat and
  sensor readings as big tiles in Hearth, so nobody needs the Home Assistant
  app. Tap to switch, ± for the heating, long-press to rename. See
  [Home Assistant](#home-assistant).
  Put devices in rooms and arrange them the way you use them.
- **Notes.** Shared or private, pinnable.
- **Recipes.** Search by text (title, ingredients, description) and filter by
  tags. On a recipe, tick the ingredients you need and add them to a list.
  Staples you have at home start unticked, and ingredients already on the list
  are merged ("1 + 2 onions") instead of duplicated. Cooking for more or fewer?
  **Serves − / +** scales every quantity.
- **Cooking mode.** One step at a time in large type, the screen kept on, and
  the times in a step ("simmer for 20 minutes") one tap from a timer that rings.
- **How was it?** After "I cooked this", or the last step of cooking mode, give
  the dish a thumb up or down and leave a note for next time ("less salt").
  Everyone has their own thumb. The recipe shows when it was last made and the
  notes, and cooking mode shows them again before you start. **Favourites**
  (more thumbs up than down) have a filter in the recipe book.
- **Recipe from a link.** Paste the address of a recipe page and Hearth reads
  the recipe most sites carry for search engines, with its picture, into the
  editor. No AI, no cost. The server never fetches addresses on your home
  network.
- **Swap recipes with another household.** Family or friends with their own
  household on the same Hearth: one of you makes a code (Household page), the
  other enters it, and from then on either can send the other a recipe, photo
  included. It waits under *Sent to you* until someone keeps it or says no
  thanks. Nothing else is shared: they can't see your book, lists or plan.
- **Use it up.** "What can I make with spinach and eggs?" lists the recipes in
  your book that use them, and what else each needs.
- **Scan a recipe.** Photograph a cookbook page, card or handwritten note (on
  the phone), or drop a photo onto the web page. Hearth reads the title,
  ingredients, steps and servings, suggests tags, and opens it in the editor
  for you to check. The photo is kept with the recipe.
  - With an **Anthropic or a Gemini API key** on the server, photos are read
    by Claude or Gemini, which handle handwriting and messy layouts and reuse
    the tags your household already has.
  - Without one, the Android app reads the photo **on the phone** (ML Kit
    text recognition and a heuristic parser). Free and offline, but less
    accurate. The web app needs the key to scan.
- **Whole cookbooks.** Drop PDFs or photos of old cookbooks and family
  recipes into a folder on the NAS. Hearth reads them overnight and has the
  recipes ready to check in the morning, each next to its scanned page (see
  [The recipe inbox](#the-recipe-inbox)).

## Meal plan

Plan the week's dinners together. Anyone suggests a meal for a day (a recipe
from the book, or anything: "Leftovers", "Takeaway"), everyone votes for the
ones they fancy, and someone picks one per day; until then, the most-voted
idea leads.

**Shop for the week** works out what the dinners still to come need, and shows
it for checking before anything goes on a list:

- Amounts are for **who's home**: people marked *away* in the calendar aren't
  counted, and you can set any dinner to more or fewer, or leave it out. (A
  recipe that doesn't say how many people it serves stays as written.)
- **Staples you have at home** start unticked. Untick something else and
  *Always have it* remembers it as a staple.
- The same ingredient in several dinners is added up ("200 g + 300 g" is
  500 g), and things sold whole are rounded up.
- What you added to that list before for the same dinner starts unticked, so
  shopping again midweek doesn't buy it twice.

Every recipe gets a friendly health rating, worked out from its ingredients,
tags and method: **Everyday** (lots of vegetables, beans, whole grains, fish),
**Now and then**, or **Treat** (deep-fried, sweet, processed or red meat, lots
of cream or cheese). It's a nudge, not nutrition science, and you can set any
recipe's rating yourself on its page. A strip at the top of the plan shows how
the week adds up, and when it leans heavy (two or more treats, red meat three
times, mostly heavier meals, no fish or beans at all), a note says so, with
tips to make the dish lighter and lighter recipes from your own book to swap
in with one tap. Ideas for the open days start with a few favourites you
haven't had in the last two weeks, then everyday meals you haven't had for a
while; dishes with more thumbs down than up aren't suggested. Picking dinners counts for the game, and two quests are about
planning together.

**Paw points** reward healthy planning, and the cats spend them. Everyone in
the household fills the same pot:

| What | Paw points |
|---|---|
| Pick an everyday dinner (a now-and-then one) | 3 (1) |
| Swap in a lighter recipe from a hint (three times a week) | 5 |
| Cook an everyday recipe | 3 |
| A balanced week: 5 dinners picked, at most 1 treat, at least 3 everyday | 15 |
| Fish and beans in the same week | 5 |

The plan shows how the week is doing on its bonuses. On the Haku & Milo page,
the cats' shop sells outfits (a bow tie, a beret, a flower crown and more) and
toys; each cat wears one outfit and has a favourite toy, which you see on them
wherever they wander. Paw points are separate from the leaderboard's points,
so spending them never costs anyone a level.

## Haku & Milo

Hearth is a little game too, centred on the household's two cats:
**Haku**, orange and white, reserved and chill, who loves being bongoed like a
drum and sometimes eats Milo's food; and **Milo**, a silver tabby, busy,
climbing and running about, and a big cuddler. They chase each other.

- **They live in the app.** Both wander across the screen in bold ink: Milo
  climbs onto cards and headings, Haku loafs and naps, and now and then wanders
  over to Milo's bowl. Click (or tap) Haku to bongo him; click Milo for a
  cuddle. Each person can switch them off (Household, Look).
- **Points for looking after the household**, for everyone: ticking things off
  (2), noticing something ran out (3), restocking it (5), adding a recipe (10),
  scanning one (5), cooking from the book ("I cooked this", 15), notes and
  lists (2), and a point for the first few bongos and cuddles each day. Points
  bring levels (Kitten, Box inspector, Sunbeam finder, … Top cat) and streaks.
- **Three shared quests a week**, different for every household: "Basket
  brigade" (tick off 25 things together), "All paws on deck" (everyone ticks off
  three), "Chef's week", "Sharp eyes" and more. Each finished quest earns a treat
  for Haku or Milo (tuna flakes, a crinkly paper bag, a sunny windowsill…).
- **Treats unlock toys** for each cat (a bongo drum, a sunny cushion, a climbing
  tree, a crinkle tunnel, …) and there are achievements to earn.
- The **Haku & Milo** page (web) and the **Cats** tab (Android) show it all:
  how the cats are doing and who they like best this week, the quests, a
  leaderboard, points per day, toys, achievements and what everyone did lately.
- Points are fair: ticking the same thing on and off, flagging and restocking
  it again, or picking a second dinner for the same day earns nothing more.
- **Last week's recap** (dinners planned and cooked, things bought, points
  and the week's star) is at the top of that page, and on the TV.

Private lists and notes stay private in the game: they show up as "a private
list" or "a private note", never by name.

### On the TV (PiDash)

[PiDash](https://github.com/DarioRomano/PiDash) can show the game on the
TV. In PiDash's settings on the TV, under **Hearth**, choose **Connect with the
Hearth app**: a code appears. In the Android app, go to **Household → Scan the
code on the TV** and point the phone at it; that's all (the phone needs to be
on the same Wi-Fi as the TV). Without the app, make a key under **Household →
Show it on the TV** and type the address and key into PiDash's settings. The TV gets a
"Haku & Milo" page, the cats wander across the dashboard now and then and parade
across when the household finishes a quest, and right answers in PiDash's
photo quiz count towards the quests (some weeks there's a "Couch quiz" quest
just for that). The key can only read the game and report quiz answers.

## Themes

Each person picks a look under **Household → Look**, on the web and on Android:

- **Fridge door**: warm and playful, aubergine and butter yellow, sticky notes.
- **Ledger**: calm and neutral, numbers first, no tilt or decoration.
- **Strawberry milkshake**: soft pastels, flowers and stitched edges.

The Fridge door also has a dark version. It follows the phone or computer; in
the web app, Household → Look can turn it always on or off for that browser.

## Install on a Synology NAS

Hearth comes as a regular Synology package: no Docker, no command line. It
needs DSM 7.0 or later and works on Intel/AMD and ARM models. The project's
website (GitHub Pages, built from `site/`) has the same steps with pictures.

1. Download `hearth.spk` from the website, or build it yourself (see
   [Build the packages](#build-the-packages)).
2. In DSM, open **Package Center → Settings**. Under **Trust Level**, choose
   **Any publisher**. Hearth isn't signed by Synology, so DSM asks for this once.
3. Click **Manual Install**, choose `hearth.spk`, and confirm the warning about
   third-party packages.
4. The installer asks for:
   - an **admin email and password** for Hearth's admin page (see below).
     They're separate from your Synology account;
   - optionally an **Anthropic or a Gemini API key**, for reading recipe photos
     (see [Recipe scanning](#recipe-scanning)). You can add one later.

   Package Center also installs **Web Station** if it isn't there yet: Hearth
   registers itself with it, so it's also reachable on DSM's own address at
   `/hearth` (for example `https://192.168.1.20:5001/hearth`), and with that
   through QuickConnect.
5. Click **Open** in Package Center, or go to `http://<your-nas>:8090`, for
   example `http://192.168.1.20:8090`. Create your account, start a household,
   and share the invite code (Household page) with everyone else.

If DSM's firewall is on, allow **Hearth** (port 8090) under **Control Panel →
Security → Firewall**. Hearth also adds a shortcut to the DSM main menu.

### Signing in with DSM

On a Synology NAS you can sign in to Hearth with the username and password of
your DSM account: **With DSM** on the sign-in page, on the web and in the
Android app, at home and through QuickConnect.

- **The first time**, Hearth asks which Hearth account is yours, and you sign
  in to that one once with its email and password. You keep your household,
  lists and recipes. Or start a new account, which needs no email. If you're
  signed in already, use **Household → Sign in with DSM** instead.
- **2-factor sign-in:** Hearth asks for the 6-digit verification code. Approving
  a sign-in on the phone, passkeys and hardware keys work only in DSM itself, so an
  account that uses those needs a verification code (OTP) set up next to them, in DSM under
  **Personal → Security**.
- **Only encrypted.** The web page takes a DSM password only at an `https`
  address, and offers to open one (`https://<your-nas>:5001/hearth/`). The app
  finds an encrypted way by itself when it knows your QuickConnect ID.
- Hearth passes the password to DSM on the same NAS and keeps neither it nor
  the code. You stay signed in as usual afterwards, also if the DSM
  password changes or the DSM account is turned off: to end that, remove the person on
  Hearth's admin page (Collections → users).
- After 5 wrong tries in 5 minutes Hearth makes everyone wait before trying DSM again, so that
  DSM doesn't block the NAS's own address.

Signing in with email keeps working, for people without a DSM account.

### The admin page

Hearth is built on [PocketBase](https://pocketbase.io), which comes with an
admin page at `http://<your-nas>:8090/_/`. Sign in with the admin email and
password from the installer. There you can:

- **reset someone's password:** Collections → users;
- **change settings:** Collections → settings. `anthropic_api_key` or
  `gemini_api_key` turns on recipe scanning (with both, `scan_with` picks;
  Claude if it's empty); tick `signup_closed` once everyone has an account, so
  nobody else can sign up;
- **choose where backups go:** Collections → settings → `backup_folder`
  (see [Backups](#backups)), and restore one under Settings → Backups;
- **send news through ntfy too:** Collections → settings → `ntfy_url` (see below).

### News on your phone

Hearth can tell the household's phones when someone is at the shop, when
something ran out, what's for dinner tonight once it's picked, when another
household sends a recipe, and at 18:00 which of tomorrow's calendar events are
marked *remind*.

In the Android app, turn on **Household → Notifications**, on each phone. The
app gets them straight from the NAS: no other app, account or service, and each
household on the server only gets its own. You aren't told about what you did
yourself. Choose how:

- **Right away:** the app keeps a connection to the NAS open. It uses a little
  battery, and Android shows a small notification of its own while it's
  connected (you can turn that one off). Tap **Stay connected** once, or Android
  cuts the connection while the phone sleeps.
- **Now and then:** the app looks about every 15 minutes, less often while the
  phone sleeps.

**Choose which ones** opens Android's settings, where each kind can be silenced.
Away from home, notifications arrive when the app can reach the NAS (see
[Using Hearth away from home](#using-hearth-away-from-home)), and otherwise once
it can again.

**Through ntfy, for phones without the app** (an iPhone, say): make up a topic
name nobody would guess, set `ntfy_url` on the admin page to
`https://ntfy.sh/our-hearth-7f3k9q`, and subscribe to that topic in the
[ntfy](https://ntfy.sh) app. Anyone who knows the topic can read it, so only the
first household created on the server is sent there. If you used ntfy before and
everyone now has the app's own notifications, empty `ntfy_url`, or they come twice.

### Home Assistant

Hearth can show and switch things from your [Home Assistant](https://www.home-assistant.io),
for people in the household who don't want its app. The token stays on the
NAS; phones and browsers only ever talk to Hearth.

1. In Home Assistant, open your profile → Security → **Long-lived access
   tokens** → Create token. A separate HA user with only what Hearth should
   see is the tidiest.
2. On Hearth's admin page, Collections → settings: set `ha_url` (for example
   `http://homeassistant.local:8123`, as the NAS reaches it) and `ha_token`.
3. A **Home** page appears in the app. Tap **Add** and pick the lights,
   switches, sensors, scenes and thermostats to show.

Locks and alarms are left out on purpose. Garage doors, gates and motorised
doors show whether they're open, but can't be opened from Hearth (as long as
Home Assistant knows them as a garage door, gate or door). Thermostats move at
most 3 degrees a tap, within the limits HA gives. If there's more than one
household on the server, only the first one created gets Home; list others
by id in `ha_households` (comma-separated).

### Backups

Every night at 03:00 Hearth copies everything (database, photos, accounts and
settings) into one zip file outside its own data. If the NAS is off then, it
does so when it's on again. The last 7 nights are kept, and one a week for about
a month. Each backup is read back in full before it counts.

On a Synology they go in the shared folder **hearth**, under **Backups**. DSM
makes that folder for the package and keeps it if you uninstall Hearth. For
another folder:

1. **Control Panel → Shared Folder**, edit the folder, **Permissions**, choose
   **System internal user** and give **hearth** Read/Write.
2. On the admin page, Collections → settings, set `backup_folder` to its full
   path, like `/volume1/backups/hearth`. `off` turns backups off.

The first household made on the server sees how the backups are doing on its
Household page, and can make one there at any time. If one fails, a warning
shows in the web and Android apps, and goes to phones that get
[Hearth's news](#news-on-your-phone). Hearth then tries again every hour.

A backup holds everyone's data, and the API keys set on the admin page. Give
only people you trust access to the folder. It's on the same NAS as Hearth, so
include it in Hyper Backup or a USB copy as well if you want to survive the NAS
itself breaking.

**To restore one:** on the admin page (after a new install, sign in with the
admin account you just made), Settings → Backups, upload the zip and choose
**Restore**. Everything goes back to that night, the admin account included.
Settings from the installer (`hearth.env`) aren't in the backup.

### Updating

Let Package Center tell you about new versions: Hearth is its own package
source. Once:

1. Package Center → **Settings** → **General**: set **Trust level** to
   *Any publisher* (Hearth isn't signed by Synology).
2. Package Center → **Settings** → **Package Sources** → **Add**: name it
   *Hearth*, location `http://127.0.0.1:8090/api/hearth/packages`.

From then on a new release shows up under **Installed** with an **Update**
button, like any package; your data stays. Hearth reads what the newest
release is from GitHub (`hearth-release.json` on the release page), and the
web and Android apps mention it on the Household page when the NAS is behind.

Or update by hand: download the newest `.spk` from the
[releases](https://github.com/DarioRomano/Hearth/releases) and choose **Manual
Install** in Package Center.

### Uninstalling

Uninstalling deletes all of Hearth's data (lists, recipes, notes, photos), but
not the [backups](#backups) in the shared folder. To save today's changes too,
choose **Back up now** on the Household page first.

### Where things are

The package keeps its data in DSM's folder for package data
(`/var/packages/hearth/var`): the database and photos in `data/`, the log in
`hearth.log`, and the installer's settings in `hearth.env`. Settings changed
on the admin page win over `hearth.env`.

## Using Hearth away from home

**With QuickConnect.** If your NAS has QuickConnect turned on (**Control Panel
→ External Access → QuickConnect**), enter its **QuickConnect ID** as the
server in the Android app, instead of an address. The app asks QuickConnect
where the NAS is: at home it talks to Hearth directly, away from home through
Synology's relay, and it finds the way again when you leave or come home. In a
browser, open `https://quickconnect.to/<your ID>` and add `/hearth` to the
address it ends up at. This works because the package registers Hearth with
Web Station (see the install steps), so DSM itself serves it at `/hearth`.
Sign-in passwords travel encrypted (HTTPS) whenever the phone isn't on the
home network.

The relay is slower than a direct connection, and Synology may limit its
speed; if you use Hearth away from home a lot, one of these is quicker:

**Your own synology.me address (HTTPS, set up in DSM).** Needs one port
forwarded on your router.

1. **Control Panel → External Access → DDNS → Add**: provider *Synology*, a
   name such as `ourhome.synology.me`, and tick *Get a certificate from Let's
   Encrypt*.
2. **Control Panel → Login Portal → Advanced → Reverse Proxy → Create**:
   source HTTPS, `ourhome.synology.me`, port `8443`; destination HTTP,
   `localhost`, port `8090`. Under *Custom Header*, choose *Create → WebSocket*.
3. Forward TCP port `8443` on your router to the NAS (DSM can do it under
   *External Access → Router Configuration* if your router supports UPnP), and
   allow 8443 in DSM's firewall if it's on.
4. Use `https://ourhome.synology.me:8443` in the browser and as the server
   address in the app, at home and away. Then close sign-up on the admin page.

**Tailscale (no router changes).** Install Tailscale from Package Center and on
each phone, signed in to the same account, and use the NAS's Tailscale address
(for example `100.101.102.103:8090`) as the server address. Nothing is exposed
to the internet.

Don't forward port 8090 itself: it's plain HTTP.

## Recipe scanning

Hearth reads recipe photos with **Claude** (Anthropic) or **Gemini** (Google);
one API key is enough:

- **Claude:** get a key at <https://console.anthropic.com>.
- **Gemini:** get a key at <https://aistudio.google.com> (Get API key). Hearth
  uses Google's current Flash model; set `HEARTH_GEMINI_MODEL` to pick another.

Enter it in the installer or on the admin page (Collections → settings →
`anthropic_api_key` or `gemini_api_key`). The key stays on the NAS; phones and
browsers never see it. Scanned photos are sent from the NAS to that service
and billed to the key (a scan typically costs a cent or a few).

The Household page on the web and in the app shows whether scanning is on, and
with which. Without a key, the Android app reads photos on the phone instead.

## The recipe inbox

For more than a page or two: a folder on the NAS that Hearth reads overnight.
It never changes or deletes what's in it. It needs one of the API keys above.

1. Put scans in the folder: PDFs, or photos of the pages (JPEG, PNG, WebP,
   TIFF; not HEIC). For a book in photos, give it a folder of its own: the
   pages are read in the order of their names ("page 2" before "page 10"), so
   recipes that run over a page stay whole, and the folder's name becomes the
   recipes' source. A PDF's name does the same.
2. At 2:00 Hearth reads what's new. Or go to Recipes → Scan a recipe → *Put it
   in the recipe inbox* on the web and choose **Read now**.
3. The recipes page says how many wait to be checked. Each opens next to its
   scan; saving it puts it in the book.

Which folder: on Synology, *Recipe inbox* in the shared folder *hearth*, if the
package made one. For another folder, set its path as `recipe_inbox` on the
admin page (Collections → settings), for example `/volume1/scans/recipes`, and
let Hearth read it: **Control Panel → Shared Folder → Edit → Permissions →
System internal user**, *hearth*, read only is enough. With Docker, mount a
folder at `/inbox` (see `docker-compose.yml`).

- **What it costs:** every page is sent to Claude or Gemini and billed to your
  key, usually a few cents or less. Hearth reads at most 40 pages a night
  (`recipe_inbox_pages` on the admin page changes that) and carries on the next
  night. A page is read once, or twice where one recipe ends and another
  begins; renaming, moving or copying a file doesn't make Hearth read it again.
- **What can go wrong** is on the same page: files that can't be opened, pages
  that were skipped, a key that's rejected.
- With several households on a server, the inbox belongs to the first one.

## The Android app

Download `hearth.apk` from the website on the phone and open it; Android asks
you to allow installing apps from your browser. It needs Android 9 or later.

On the sign-in screen, enter the **Hearth server**: the address you use in the
browser without `http://`, for example `192.168.1.20:8090` (or your synology.me
or Tailscale address), or your NAS's **QuickConnect ID**, which works at home
and away (see [Using Hearth away from home](#using-hearth-away-from-home)).
Then sign in with the account you made on the web, or create one.

Without a connection the app shows a banner and what it last loaded. Shopping
goes on as usual: ticking, adding and removing are sent when it's back. Other
changes need the connection.

**Updates.** The app looks for a new version twice a day and offers it in a
banner: **Update** downloads it from the release, checks it is exactly the
file the release lists, and opens Android's installer. The first time, Android
asks you to let Hearth install updates. Android only installs it over your app
if it is signed with the same key, so nothing else can be slipped in.

On Android 12 and later the app also **updates itself at home**, with nothing to
tap. Every couple of hours, when the phone is on Wi-Fi and Hearth answers at an
address on your home network, it looks for a new version and installs it, as long
as nobody has used the app for three hours. Allow it once: tap **Update** on the
banner, or **Allow updates** under Household → App updates, where you can also
turn it off. The phone fetches the update from GitHub, not from the NAS. If the
app reaches your NAS by a Tailscale or public address, it can't tell that it's at
home, so the banner stays the way to update.

## Other NAS: Docker

On any NAS or always-on computer with Docker (QNAP, Unraid, TrueNAS, Linux, or
Synology's Container Manager):

```sh
cp .env.example .env          # optionally add ANTHROPIC_API_KEY
docker compose up -d --build
docker exec -u hearth hearth hearth superuser upsert you@example.com 'a-long-password' --dir=/data
```

Then open `http://<your-nas>:8090`. Data is in `hearth-data/` next to
`docker-compose.yml`, and the nightly [backups](#backups) in `hearth-backups/`. To update: `git pull`
and `docker compose up -d --build`. The settings in `.env`:

| Variable | Default | What it does |
|---|---|---|
| `ANTHROPIC_API_KEY` | *(empty)* | Turns on recipe scanning with Claude. |
| `GEMINI_API_KEY` | *(empty)* | Or with Gemini (`GOOGLE_API_KEY` works too). |
| `HEARTH_GEMINI_MODEL` | `gemini-flash-latest` | The Gemini model to read photos with. |
| `HEARTH_ALLOW_SIGNUP` | `true` | `false` stops new accounts from being created. |
| `HEARTH_RECIPE_INBOX` | *(empty)* | A folder with scans of cookbooks to read overnight (see [The recipe inbox](#the-recipe-inbox)). |
| `HEARTH_BACKUP_DIR` | *(empty)* | Where nightly backups go, inside the container (`docker-compose.yml` sets `/backups`). Empty: no backups. |
| `HEARTH_DSM_URL` | *(empty)* | Where DSM answers, for [signing in with DSM](#signing-in-with-dsm). The Synology package sets it; `off` turns it off. |
| `TZ` | `UTC` | Your time zone, like `Europe/Rome`: when a day starts, and when the 18:00 reminders and 03:00 backups are. |
| `HEARTH_NTFY_URL` | *(empty)* | An ntfy topic for news to phones without the app (see [News on your phone](#news-on-your-phone)). |
| `HEARTH_HA_URL` | *(empty)* | Home Assistant's address, as the server reaches it (see [Home Assistant](#home-assistant)). |
| `HEARTH_HA_TOKEN` | *(empty)* | A long-lived access token from Home Assistant. |

The admin page's settings collection works here too and wins over `.env`.

## Develop

### Build the packages

```sh
synology/build.sh                 # dist/hearth-<version>.spk (needs Node, Go, Python 3 + Pillow)
./gradlew assembleRelease         # app/build/outputs/apk/release/app-release.apk (JDK 17+, Android SDK 37.2)
```

The Synology package bundles the server for x86-64, ARM64 and ARMv7; the
installer keeps the one that fits. The release APK is shrunk and signed with
Hearth's own key, so each version installs over the last. The release workflow
reads it from two repository secrets (Settings → Secrets and variables →
Actions): `HEARTH_KEYSTORE`, the keystore in base64 (alias `hearth`), and
`HEARTH_KEYSTORE_PASSWORD`. It refuses to publish without them. Locally, set
`HEARTH_KEYSTORE_FILE` and `HEARTH_KEYSTORE_PASSWORD` to sign the same way;
otherwise the debug key is used.
The workflow in `.github/workflows/pages.yml` builds both and publishes them
with the website in `site/` to GitHub Pages (enable it once under Settings →
Pages → Source: GitHub Actions). The version is in `VERSION`.

### Run it locally

```
server/          Go: PocketBase with Hearth's schema, access rules and routes
  hearth/          schema.go (collections and rules), routes.go, scan.go (Claude)
web/             React + TypeScript + Vite web app, embedded into the server
app/             Android app (Kotlin, Jetpack Compose)
Dockerfile       builds the web app, then the server with it inside
```

Run the server and the web app with live reload:

```sh
cd server && go run . serve              # http://127.0.0.1:8090 (API + admin)
cd web && npm install && npm run dev     # http://localhost:5173, proxies /api to the server
```

Tests:

```sh
cd server && go test ./...               # API tests: access rules, households, merging, scanning
cd web && npm test                       # parsing and search
./gradlew testDebugUnitTest              # Android unit tests

# Android against a running server (exercises every repository, incl. live updates).
# With the demo household from the screenshots, this also renders each screen to
# app/build/screenshots:
HEARTH_TEST_URL=http://127.0.0.1:8090 ./gradlew testDebugUnitTest
```

### How access works

Every record belongs to a household, and PocketBase's API rules (in
`server/hearth/schema.go`) only let members of that household see or change
it. Private lists and notes are visible only to their owner, and only the owner
can change whether something is shared. Creating, joining and leaving a
household, adding to lists (which merges quantities) and the ran-out pantry
go through the routes in `server/hearth/routes.go`, so the rules for those
live in one place for both the web and Android.

Two households that swap recipes stay just as separate. A sent recipe is a
copy that belongs to the household it was sent to
(`server/hearth/friends.go`); connecting them gives neither access to the
other's records.

### Data model

```
users        name, email, household
households   name, invite_code
lists        household, name, owner, shared
items        list, name, quantity, checked, added_by, recipe_title
notes        household, owner, title, body, shared, pinned
recipes      household, title, description, servings, ingredients[], steps[], tags[], source, photo, created_by
pantry       household, name, key, out_of_stock, flagged_by, flagged_at   (key: normalised name, unique per household)
settings     anthropic_api_key, gemini_api_key, scan_with, signup_closed   (one record; admin only)
meals        household, day, recipe, title, note, added_by, picked   (picking goes through /api/hearth/plan/pick)
meal_votes   household, meal, user   (one per person and meal)
recipe_ratings  household, recipe, user, verdict   (one thumb per person; through /api/hearth/recipes/{id}/rate)
cookings     household, recipe, user, day, note   (made through /api/hearth/recipes/{id}/cooked)
recipes      + health   (the household's own rating; empty: worked out)
activity     + paws   (paw points earned)
purchases    household, item, user, price   (bought through /api/hearth/shop/buy)
inbox_files  household, path, hash, pages, next_page, status, problem   (scans in the recipe inbox, and how far they're read)
recipe_drafts   household, title, ..., file, page, pictures[], pdf   (recipes read from them, waiting to be checked)
households   + wardrobe   (what each cat wears and plays with; changed through /api/hearth/shop/wear)
activity     household, user, kind, points, label   (written by the server; the game is worked out from it)
users        + theme, hide_pets
events       household, title, icon, start, end, all_day, repeat, until, who[], away, remind, note, created_by
devices      household, entity, name, icon, position   (added through /api/hearth/home/devices)
news         household, by, kind, title, body, open, seq, expires   (read through /api/hearth/news)
news_phones  user, seen   (whose phones get news)
barcodes     household, code, name   (a pack's barcode and the staple it is)
receipts     household, shop, day, time, total, currency, lines[], added_by, photo_hash   (added through /api/hearth/receipt and /receipt/keep)
settings     + ha_url, ha_token, ha_households
households   + friend_code, friend_code_until   (hidden; connects one other household, once)
friendships  a, b   (two households that swap recipes; hidden, read through /api/hearth/friends)
sent_recipes household, from_household, from_name, sender, recipe, and a copy of the recipe's own fields
```

## Not done yet

- Notifications need the Android app (or ntfy); the web app has none. Every
  change to a list isn't announced, only the moments above.
- Only shopping works offline on Android; recipes, notes, the plan, the
  calendar and Home need the server.
- The calendar doesn't sync with Google or Apple calendars (PiDash can show
  those beside it).
- Home shows states every few seconds, not instantly; Home Assistant's own
  automations, history and dashboards stay in Home Assistant.
- Removing another member from a household isn't supported; members can only
  leave themselves.

## Licence

Hearth is open source under the [MIT licence](LICENSE). The fonts, Shantell
Sans and Atkinson Hyperlegible, are under the SIL Open Font License.
