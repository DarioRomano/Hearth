# Hearth

An Android app for a household's cooking and shopping: shared shopping lists,
notes, a recipe book you can fill by photographing recipes, and a "ran out"
list so nothing gets forgotten on the next shop.

## Features

- **Households.** Sign up, start a household, and invite people with a
  six-character code. Everyone in it sees the same data, live.
- **Shopping lists.** As many as you like. Each is either shared with the
  household or private to you. Type "2 l milk" and the quantity is split out.
  Tick items into the cart, clear them when done, share the list as text.
- **Ran out.** Flag anything that ran out ("eggs"). Flagged items appear at the
  top of *every* shopping list until someone ticks them off. Hearth remembers
  them as staples, so next time it's one tap.
- **Notes.** Shared or private, pinnable, shareable.
- **Recipes.** Search by text (title, ingredients, description) and filter by
  tags. On a recipe, tick the ingredients you need and add them to a list.
  Staples you have at home start unticked, and ingredients already on the list
  are merged ("1 + 2 onions") instead of duplicated.
- **Scan a recipe.** Photograph a cookbook page, card or handwritten note, or
  pick a photo from the gallery. Hearth reads the title, ingredients, steps and
  servings, suggests tags, and opens it in the editor for you to check before
  saving.
  - With a **Claude API key** (Household tab → "Recipe scanning with Claude"), the photo is read by
    Claude (`claude-opus-5-5`), which handles handwriting and messy layouts and
    reuses the tags your household already has.
  - Without a key, it falls back to **on-device** text recognition (ML Kit)
    with a heuristic parser and keyword tagger. Free and offline, but less
    accurate. It's also used if Claude can't be reached.

## Set up

### 1. Firebase (sync and accounts)

Hearth stores data in Cloud Firestore and signs people in with Firebase
Authentication. Both are on Firebase's free Spark plan.

1. Create a project at <https://console.firebase.google.com>.
2. **Authentication → Sign-in method:** enable *Email/Password*.
3. **Firestore Database:** create a database (production mode).
4. **Project settings → Add app → Android:** package name `app.hearth`.
   Download `google-services.json` and put it at `app/google-services.json`.
   It is git-ignored; each developer uses their own.
5. Deploy the security rules (they are what keeps households apart):

   ```sh
   npm install -g firebase-tools
   firebase login
   firebase deploy --only firestore:rules --project <your-project-id>
   ```

Without `google-services.json` the app still builds, but shows a setup
message instead of signing in.

### 2. Build

Open the folder in Android Studio, or from the command line (JDK 17+ and the
Android SDK with platform 37.2):

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # unit tests
```

Requires Android 9 (API 28) or later.

### 3. Claude (optional, for better recipe scanning)

Each person who wants Claude-powered scanning pastes an API key from
<https://console.anthropic.com> into **Household → Recipe scanning with Claude**.
The key is stored only on that phone (app-private storage, excluded from
backups) and is never synced. Photos scanned this way are sent to Anthropic's
API and billed to that key.

For a wider release you'd want to move the Claude call behind a server (for
example a Firebase Cloud Function) so the key never sits on devices.

## How it's built

- Kotlin, Jetpack Compose, Material 3, Navigation Compose.
- Firebase Auth + Cloud Firestore with offline persistence: everything works
  offline and syncs when back online.
- ML Kit text recognition (on-device) and the Anthropic Java SDK (Claude
  vision with structured JSON output).

```
app/src/main/java/app/hearth/
├── HearthApp.kt               app + AppContainer (manual dependency injection)
├── data/                      Firestore repositories, models, settings
├── domain/                    pure logic: ingredient parsing, list merging, search
├── recognition/               recipe photo → recipe (Claude and on-device)
└── ui/                        screens: auth, household, lists, recipes, pantry, notes
firestore.rules                security rules
rules-test/                    rules tests against the Firestore emulator
```

### Data model

```
users/{uid}                          displayName, email, householdId
invites/{code}                       householdId
households/{hid}                     name, inviteCode, memberIds, members{uid: name}
  lists/{listId}                     name, ownerId, shared, updatedAt
    items/{itemId}                   name, quantity, checked, addedBy, recipeTitle
  notes/{noteId}                     title, body, ownerId, shared, pinned
  recipes/{recipeId}                 title, description, servings, ingredients[], steps[], tags[], source
  pantry/{itemId}                    name, outOfStock, flaggedBy, flaggedAt   (id derived from name)
```

### Testing the security rules

```sh
cd rules-test
npm install
npm test     # starts the Firestore emulator and runs rules.test.mjs
```

The tests replay the app's own writes (creating, joining and leaving a
household, private vs shared lists) and check that outsiders are locked out.

## Not done yet

- Recipe photos are used for recognition only, not stored (Firebase Storage
  needs the paid Blaze plan).
- No push notifications when someone else changes a list.
- Removing another member from a household isn't supported; members can only
  leave themselves.
- Scaling recipe quantities by servings.
