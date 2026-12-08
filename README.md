# Hearth

A household's cooking and shopping in one place: shared shopping lists, notes,
a recipe book you can fill by photographing recipes, and a "ran out" list so
nothing gets forgotten on the next shop.

Hearth runs on your own NAS. One small container holds the database and serves
a web app for your PC; the Android app talks to the same server. Your data
stays at home.

![The web app: sign-in, a shopping list, recipes, a recipe, notes and the ran-out list](docs/screenshots/web.png)

![The Android app](docs/screenshots/android.png)

## Features

- **Households.** Sign up, start a household, and invite people with a
  six-character code. Everyone in it sees the same data, live, on the web and
  on their phones.
- **Shopping lists.** As many as you like. Each is either shared with the
  household or private to you. Type "2 l milk" and the quantity is split out.
  Tick items into the cart, clear them when done, share or copy the list as text.
- **Ran out.** Flag anything that ran out ("eggs"). Flagged items appear at the
  top of *every* shopping list until someone buys them. Hearth remembers them
  as staples, so next time it's one tap.
- **Notes.** Shared or private, pinnable.
- **Recipes.** Search by text (title, ingredients, description) and filter by
  tags. On a recipe, tick the ingredients you need and add them to a list.
  Staples you have at home start unticked, and ingredients already on the list
  are merged ("1 + 2 onions") instead of duplicated.
- **Scan a recipe.** Photograph a cookbook page, card or handwritten note (on
  the phone), or drop a photo onto the web page. Hearth reads the title,
  ingredients, steps and servings, suggests tags, and opens it in the editor
  for you to check. The photo is kept with the recipe.
  - With an **Anthropic API key** on the server, photos are read by Claude,
    which handles handwriting and messy layouts and reuses the tags your
    household already has.
  - Without one, the Android app reads the photo **on the phone** (ML Kit
    text recognition and a heuristic parser). Free and offline, but less
    accurate. The web app needs the key to scan.

## Run it on your NAS

You need a NAS (or any always-on computer) that runs Docker: Synology
(Container Manager), QNAP (Container Station), Unraid, TrueNAS, or plain Linux.
Both x86 and ARM work.

1. Copy this repository to the NAS (for example `git clone`, or download the
   ZIP and unpack it into a shared folder).
2. In that folder, create a file called `.env` from `.env.example`:

   ```sh
   cp .env.example .env
   ```

   Fill in `ANTHROPIC_API_KEY` if you want Claude to read recipe photos (see
   [Recipe scanning](#recipe-scanning-with-claude)). Leave it empty otherwise.

3. Build and start it:

   ```sh
   docker compose up -d --build
   ```

   On Synology you can instead create a *Project* in Container Manager and
   point it at the folder; it picks up `docker-compose.yml`.

4. Open `http://<your-nas>:8090` on your PC, for example
   `http://192.168.1.20:8090`. Create your account, start a household, and
   share the invite code (Household page) with everyone else.

5. Once everyone has an account, set `HEARTH_ALLOW_SIGNUP=false` in `.env`
   and run `docker compose up -d` again, so nobody else can sign up.

### The admin page

Hearth is built on [PocketBase](https://pocketbase.io), which comes with an
admin dashboard at `http://<your-nas>:8090/_/`. Use it to reset someone's
password, look at the raw data, or make backups. Create the admin account
once:

```sh
docker exec -u hearth hearth hearth superuser upsert you@example.com 'a-long-password' --dir=/data
```

### Settings

Set these in `.env`, then run `docker compose up -d` to apply them.

| Variable | Default | What it does |
|---|---|---|
| `ANTHROPIC_API_KEY` | *(empty)* | Turns on recipe scanning with Claude. |
| `HEARTH_ALLOW_SIGNUP` | `true` | `false` stops new accounts from being created. |

To use a port other than 8090, change the left side of `"8090:8090"` in
`docker-compose.yml`.

### Backups

Everything Hearth stores (the database and recipe photos) is in the
`hearth-data` folder next to `docker-compose.yml`. Include it in your NAS
backups (Hyper Backup, snapshots, etc.). For a consistent copy, either stop
the container first (`docker compose stop`) or use **Settings → Backups** on
the admin page, which writes a ZIP into `hearth-data/backups`.

### Updating

```sh
git pull
docker compose up -d --build
```

Database changes are applied automatically at start-up.

### Using Hearth away from home

The server speaks plain HTTP, which is fine on your home network. **Don't
forward port 8090 to the internet.** To use Hearth when you're out (say,
in the supermarket), use a VPN into your home network:

- [Tailscale](https://tailscale.com) is the easiest: install it on the NAS
  (Synology and QNAP have packages) and on your phone, then use the NAS's
  Tailscale address, e.g. `100.101.102.103:8090`, as the server address.
- Or your router's or NAS's built-in VPN server (WireGuard, OpenVPN).

If you'd rather expose it publicly, put it behind a reverse proxy with HTTPS
(Synology's *Login Portal → Reverse Proxy*, Caddy, Nginx Proxy Manager) and
turn off sign-up.

## Recipe scanning with Claude

Get an API key at <https://console.anthropic.com> and put it in `.env` as
`ANTHROPIC_API_KEY`. The key stays on the NAS; phones and browsers never see
it. Scanned photos are sent from the NAS to Anthropic's API and billed to that
key (a scan typically costs a few cents).

The Household page on the web and in the app shows whether scanning with Claude
is on.

## The Android app

### Build it

Open the folder in Android Studio, or from the command line (JDK 17+ and the
Android SDK with platform 37.2):

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

Install the APK on each phone (allow installing from unknown sources). It
needs Android 9 or later.

### Sign in

On the sign-in screen, enter the **Hearth server** address, the same one
you use in the browser without `http://`, for example `192.168.1.20:8090`
(or the Tailscale address). Then sign in with the account you made on the
web, or create one.

The app needs to reach the server to save changes. When it can't (you're out
without the VPN), it shows a banner and keeps showing what it last loaded.

## Develop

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

### Data model

```
users        name, email, household
households   name, invite_code
lists        household, name, owner, shared
items        list, name, quantity, checked, added_by, recipe_title
notes        household, owner, title, body, shared, pinned
recipes      household, title, description, servings, ingredients[], steps[], tags[], source, photo, created_by
pantry       household, name, key, out_of_stock, flagged_by, flagged_at   (key: normalised name, unique per household)
```

## Not done yet

- No push notifications when someone else changes a list.
- The Android app doesn't work offline; changes need the server.
- Removing another member from a household isn't supported; members can only
  leave themselves.
- Scaling recipe quantities by servings.
