# Shomer Contacts

<img alt="Logo" src="graphics/icon.png" width="120" />

The contacts app of the **Shomer ROM** for the **TCL Flip 2** (4058G, Android 11, 240×320 screen, D-pad, no touch).
Every screen, menu and dialog works with the keys alone: you move with the arrows, open things with OK, hold OK for
more options, and the green Call key calls whoever is selected. Touch input is off inside the app by default.

- Package name: `com.shomer.contacts` (debug builds: `com.shomer.contacts.debug`)
- Based on [DumberKit: Contacts](https://github.com/lbockaj/DumberKit-Contacts), itself based on
  [Fossify Contacts](https://github.com/FossifyOrg/Contacts)
- Requires Android 8.0 (API 26) or newer

## Keys

The same few keys do the same things everywhere: **OK** opens or picks, **holding OK** shows what you can do with
the selected item, **Menu** shows what you can do on the current screen and **Back** goes back.

The **Menu** key below is Android's `KEYCODE_MENU` or the **left soft key** (`SOFT_LEFT`); the **right soft key**
(`SOFT_RIGHT`) is **Back**. Every screen shows a bar at the bottom naming what the two soft keys do there.

### Contact list

The main screen offers labeled Contacts, Favorites and Groups tabs, compact Shomer card rows, a shared 32dp toolbar and soft-key bar, and light/dark/system colors matching Shomer Phone. The first list is projected without loading photos or all auxiliary fields. A complete name, T9, number and auxiliary-field index warms in RAM behind those first usable rows; subsequent searches reuse it while the list remains open. Account, permission, provider and private-store changes invalidate it, and memory pressure releases retained snapshots and closing the list starts the short warm-reopen expiry. Search results keep full-field matching; no contact data is stored in a new disk index. Groups, Android pick/add-number screens and editor name suggestions share the same read-only bulk phonebook projection, not separate full-phonebook/photo scans. Contact actions still resolve and check the exact current raw record; external pickers grant only the selected provider URI. It opens on the visible default tab set in Settings,
or the first visible tab if that default is hidden. Choose Last used to restore the previous visible tab position. The focus
starts on the **Ab** button in the top bar, one press of ↓ takes you to the first contact.

| Key | What it does |
| --- | --- |
| **↑ / ↓** | Move through the contacts. ↑ on the first one goes to the top bar: *Ab*, *Search* and *⋮ Menu* |
| **← / →** | Switch between Contacts, Favorites and Groups; each tab starts on its first item |
| **OK** | Open the contact |
| **Hold OK** | Send SMS, add to or remove from favorites, edit, share, delete |
| **Call** (green key) | Open Phone with the selected number |
| **#** | Send an SMS to the selected contact |
| **\*** | Jump to a letter (same as the *Ab* button) |
| **0–9** | Search: opens the search with that digit; digits match names by T9 (2 = ABC … 9 = WXYZ, 0 = space, Hebrew letters on the Israeli keypad layout) and phone numbers |
| **Menu** | New contact, sort, filter, dialer, settings |
| **Back** | Back to the first contact; pressing it there leaves the app |

### Finding someone

- **Jump to a letter** – *Ab* or **\*** opens a small A–Z grid. Letters nobody's name starts with are greyed out
  and skipped. Pick a letter with the arrows and OK, or press its digit key like when texting: `2` goes to A,
  pressing `2` again to B, then C. The list jumps to the first contact starting with that letter. **Back** closes
  the grid.
- **Search** – the magnifier in the top bar (or the phone's Search key) opens the search field with the keyboard
  ready. With [Traditional T9](https://github.com/sspanak/tt9) it starts in letter (ABC) mode, so you can type a
  name right away. Names that start with what you typed come first. **OK** or **↓** moves to the results, **Back**
  closes the search. A digit key pressed on the contacts or favorites list opens the search in digits mode (see
  the table above).

### Contact details

The phone numbers come first, followed by *Send SMS*, *Add to favorites*, *Edit contact*, *Share* and *Delete* as
rows you can reach with the arrows. Messenger accounts (WhatsApp, Viber, Signal, Telegram…) are listed with their
icons and the contact's storage is shown at the bottom.

| Key | What it does |
| --- | --- |
| **↑ / ↓** | Move through the numbers and the actions |
| **OK** | Open Phone with the selected number, or run the selected action |
| **Call** | Open Phone with the selected number |
| **#** | Send an SMS to the selected number |
| **Menu** | Edit, share, delete, open with another app, choose which fields are shown |

### Editing a contact

The form is walked through in reading order: ↓ goes field by field from top to bottom, and within a row from left
to right (number → default star → number type → next number). At the end, under a divider, are *Add field*,
the storage, and the **Cancel** (red cross) and **Save** (green check) rows.

| Key | What it does |
| --- | --- |
| **↑ / ↓** | Previous / next field |
| **Add field** row | Add a phone number, e-mail, address, birthday and more |
| **Menu** | Add field, favorite, photo, share, delete, shown fields, save |
| **Back** | Asks whether to save the changes – *No* is preselected, so a quick OK doesn't save by mistake |

**Dates** (birthdays, anniversaries) are picked in three columns: **← / →** move through day, month, year,
*Hide year*, *Cancel* and *OK*, **↑ / ↓** change the value, and the digit keys type it directly – `1` `5` for the
15th, `3` for March, `1` `9` `8` `0` for the year.

### Favorites and groups

| Where | Key | What it does |
| --- | --- | --- |
| Favorites | **Hold OK** | The contact actions, with *Remove from favorites* instead of *Delete* |
| Groups tab | **OK** | Open the group |
| Groups tab | **Hold OK** | Rename or delete the group |
| Group | **Menu** | Add contacts, SMS to the group, e-mail to the group, ringtone |
| Group | **Hold OK** | The contact actions, with *Remove from group* instead of *Delete* |
| Group | **Call** / **#** | Call or text the selected member |

An empty tab or group shows a single round **+** button: in Favorites it adds favorites, in Groups it creates a
group and in an empty group it adds members.

**Picking contacts** (for favorites or a group) is a list with a checkbox on each row: **OK** ticks a contact,
**→** jumps to the green check (save) or the red cross (cancel) on the right, **←** goes back to the list.

### Settings and colors

Every option in *Settings* is a row you can reach with the arrows. Screens where changes need confirming, like
the colors, end with **Cancel** / **Save** rows instead of icons in the top bar.

- **Colors** – *System* (follows Android), light, dark and other themes, or your own colors. The color picker
  works in steps: the hue bar on the left, OK, the shade square, OK, then *Cancel* or *Save*. **Back** steps back.
- **App icon** – red by default, any other color can be picked; switching the theme doesn't change it.
- **Allow touch input** – off by default. Turn it on if you'd like to use the touchscreen in the app too. Other apps
  opened from here (the file picker, the dialer) always keep touch.
- **Shown fields** – the phone numbers are shown under the names in the list; that and the other fields can be
  switched off in *Manage shown contact fields*.

### What else it does

- Numbers are formatted for your country and the default number is marked with a small star.
- Import and export vCard (.vcf) files through Android's own file picker, plus automatic backups. After confirmation,
  imports go into the phone's local contacts. One import supports up to 8 MiB and 2,000 complete vCards; split a larger
  backup into smaller files. Files shared by other apps must use Android's shared content links.
  The Settings row and notification show progress. Once the private copy is ready, Back or Home does not cancel
  the job. An interrupted initial copy makes no contact changes. If Android interrupts a write, that card is
  counted as uncertain and is not attempted
  again automatically, since it may already be in Contacts. Check uncertain entries before importing
  the same file again. Background notifications require notification permission on Android 13+.
- No ads, no tracking and no internet access. Your contacts stay in Android's own contact storage – on the phone,
  the SIM or your sync account – and other apps keep seeing them as usual.
- Portrait only, sized for small screens, and translated into over 40 languages.

## ROM requirements

- Install identity: `com.shomer.contacts` on API 26+; local debug builds use `com.shomer.contacts.debug`. No app-specific `privapp-permissions` XML entry, platform signing, or default role is required for normal Contacts use.
- Leave the Android Contacts Provider available (`com.android.contacts` authority). Public contacts and applicable account choices depend on that provider and the app's ordinary runtime Contacts grants. Private app-local storage is separate. Keep the Android document picker available for vCard import/export and backup destination selection; Android 13+ requires notification permission for background backup notices.
- For dialing, keep a working Android dialer available. Contacts hands off to it for preview; the dialer owns call placement. Only the optional private-contact companion feature requires a matching same-signed Shomer Phone and Contacts permission; it stays off unless explicitly enabled. Use the matching production or debug package for both apps as appropriate. No privapp allowlist or signature bypass substitutes for the companion checks.
- Stock Contacts app: the AOSP app (`Contacts`, `com.android.contacts`) answers the same `VIEW`, `INSERT`, `EDIT`,
  `INSERT_OR_EDIT`, `PICK` and `QUICK_CONTACT` intents, so with both installed Android asks which one to use on
  every hand-off from Phone or Messages. Leave it out of the image: drop `Contacts` from `PRODUCT_PACKAGES`, or add
  `overrides: ["Contacts"]` to the module that installs the `com.shomer.contacts` APK (use the stock module's name on
  the target build if it differs). Remove only the app: the Contacts Provider (`ContactsProvider`,
  `com.android.providers.contacts`) must stay.
- Contact photos: no crop app is needed. The photo is cut to a square inside the app (the gallery's crop screen needs
  touch). The ROM needs an app that answers `MediaStore.ACTION_IMAGE_CAPTURE` to take a photo, and one that answers
  `ACTION_GET_CONTENT` for `image/*` (Android's document picker) or `ACTION_PICK` for `image/*` (a gallery) to choose one.
  Without them the app shows a "no app found" message for the photo and the rest of Contacts works.
- Test account visibility/editability, picker/backup behavior and D-pad navigation on the target ROM before a release.

## Build

Needs JDK 17 or newer and the Android SDK (compileSdk 36).

```bash
./gradlew assembleFossRelease   # APK: app/build/outputs/apk/foss/release/
```

The release build is signed with the key from `keystore.properties` (see `keystore.properties_sample`) or the
`SIGNING_*` environment variables; without either it comes out unsigned (`*-release-unsigned.apk`) and has to be
signed before it can be installed. Debug builds are noticeably slower on low-end keypad phones; judge the speed on a
release build.

Builds resolve dependencies from the configured remote repositories by default. To test a development artifact
published locally, explicitly add `-PuseMavenLocal=true`; do not use that flag for a release.

## Test workflow

**Android end-to-end checks** runs the FOSS debug unit suite, installs the debug APK on a fresh Android 11 AOSP emulator, inserts a synthetic contact through the editor, saves it and verifies the row again after restarting the app. Open **Actions → Android end-to-end checks → Run workflow** for a manual run. The workflow has read-only repository permissions and does not sign release APKs, upload artifacts, publish, or touch a physical phone. It does not replace Flip 2 hardware acceptance.

## License

GNU General Public License v3.0, see [LICENSE](LICENSE). See [NOTICE](NOTICE) for the upstream projects, the
changes and the libraries the app uses.

## Credits

- [Fossify Contacts](https://github.com/FossifyOrg/Contacts) and [Fossify Commons](https://github.com/FossifyOrg/Commons)
  (GPL-3.0) by the Fossify team and its translators: contact storage, editing, import/export, themes and
  translations.
- [DumberKit: Contacts](https://github.com/lbockaj/DumberKit-Contacts) by Lukas (lbockaj) (GPL-3.0): the rework for
  keypad phones.
- Modified for the Shomer ROM by Shomer in 2026.

### Backup and Phone privacy

Exports use ordinary plaintext vCards. Choose the exact accounts and a destination folder. Large exports are split into individually restorable numbered vCards. Each part fits the 8 MiB / 2,000-card limits; a set can contain up to 32 parts and 128 MiB. For larger books, export smaller selections of accounts. Automatic backup saves every contact on the phone, contacts without an account and accounts added later too; untick an account in its settings to leave it out. Backups do not replace existing names. If Settings reports that the last automatic backup failed, check the selected accounts and destination. A backup is not published if a selected contact cannot be exported completely. For local folders that do not support atomic file moves, choose another destination rather than relying on a partial backup. Android app-data backup and device-transfer extraction are disabled separately from these user-approved vCards.

Imports are pinned to the exact Android local account. If the destination changes, the import stops instead of redirecting to an account that may sync. The copy phase can be canceled without writing contacts, and times out if the provider stalls. Reimporting a card recorded by the new importer skips its existing receipt; previously imported contacts without receipts are not guessed or merged.

Private contacts stay private by default. The optional access switch only admits a matching, same-signed Shomer Phone with Contacts permission; enable it again after upgrading if wanted. Contacts sends call destinations to the Android dialer for preview; Phone owns calling confirmation and line selection.

### Verifying a backup set

New backups finish with a .contacts-set.json manifest. It lists the ordered vCard filenames, byte sizes, and SHA-256 values, and is published only after the app verifies the written parts. To restore a whole set, open **Settings → Import contacts → Verified backup set**, choose its folder, and select the manifest. Contacts checks every listed file and stages the verified copies before writing contacts; the restore itself can finish partially if an Android provider refuses a write. If an interrupted backup has numbered files but no matching manifest, treat the set as incomplete. Older standalone vCards still import via the single-file option. A vCard does not recreate provider accounts, credentials, raw-contact links, permission grants, or device-specific ringtone storage.
