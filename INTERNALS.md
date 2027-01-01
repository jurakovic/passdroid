# Passdroid++ internals

How Passdroid++ is built and how it works: the structure of the code, the
session and logout handling, the key derivation and encryption, the database
and file formats, the security design, testing, making changes and
releasing.

## Contents

- [Overview](#overview)
- [Building](#building)
- [Source layout](#source-layout)
- [Startup and navigation](#startup-and-navigation)
- [Session and automatic logout](#session-and-automatic-logout)
- [Master key](#master-key)
- [Database](#database)
- [Entry encryption](#entry-encryption)
- [Loading entries](#loading-entries)
- [Screens and data flow](#screens-and-data-flow)
- [Clipboard](#clipboard)
- [Fingerprint unlock](#fingerprint-unlock)
- [Autofill](#autofill)
- [Export and import](#export-and-import)
- [2FA codes](#2fa-codes)
- [Password generator](#password-generator)
- [Settings, theme and fonts](#settings-theme-and-fonts)
- [Android platform details](#android-platform-details)
- [Security](#security)
  - [Threat model](#threat-model)
  - [Design](#design)
  - [Decisions](#decisions)
  - [Open items](#open-items)
  - [Recommendations](#recommendations)
  - [Sources](#sources)
- [Tests](#tests)
- [Making changes](#making-changes)
- [Releasing](#releasing)
- [Known limitations](#known-limitations)

## Overview

- A single-module Android app in **Java**, on the plain platform classes
  (`Activity`, `ListActivity`, `PreferenceActivity`, `SQLiteOpenHelper`). No
  AndroidX except CameraX for the QR scanner and the AndroidX libraries it
  needs, of which the app uses androidx.core (`ContextCompat`) directly, and
  the `@RequiresApi` of androidx.annotation, which androidx.core brings. No
  dependency injection, no Kotlin in the app code.
- `minSdk` 24 (Android 7.0), `compileSdk` and `targetSdk` 37 (Android 17).
- Dependencies: ZXing core (QR decoding and encoding), CameraX (camera preview
  and frames), androidx.core (receivers that are not exported on every Android
  version), BouncyCastle (Argon2, scrypt, OpenPGP, ChaCha20 and Twofish, only
  to read other apps' encrypted exports, see [Encrypted exports of other
  apps](#encrypted-exports-of-other-apps)). Tests: JUnit 4 and org.json, and
  the provider of BouncyCastle.
- Java package and namespace `com.kodholken.passdroid`, the package of the
  original Passdroid. The application id is `com.jurakovic.passdroid`: the
  original id is signed by its author, so an app with it can't be installed
  next to the original or published under it. Debug builds have
  `com.jurakovic.passdroid.debug` and the name "Passdroid++ Debug", so they
  install next to the release app, with their own data.
- The only permissions are `CAMERA` and `USE_BIOMETRIC`, and the app's own
  signature permission
  `<application id>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which
  androidx.core declares and uses so that the app's runtime receivers are
  not exported before Android 13, see
  [Android platform details](#android-platform-details). It grants nothing
  outside the app. There is no `INTERNET` permission, and the manifest
  removes `ACCESS_NETWORK_STATE`, which `androidx.media3`, a dependency of
  CameraX, declares. Everything stays on the device unless the user exports
  it or fills it into another app.
- An autofill service, `PassdroidAutofillService` (Android 8.0 and later),
  fills logins into other apps once the user chooses it, see
  [Autofill](#autofill). For it the manifest declares `<queries>` for the
  browsers it trusts and for the apps with a launcher icon, which Android 11
  and later need to let the app see them. They aren't a permission.

## Building

You need JDK 21 and the Android SDK with platform 37 and build tools 36.0.0.
Point `ANDROID_HOME` or `sdk.dir` in `local.properties` to the SDK.

```
./gradlew assembleDebug
./gradlew testDebugUnitTest lintDebug
```

- Gradle 9.8.2 (wrapper) and the Android Gradle plugin 9.4.1.
  `gradle.properties` gives the build 2 GB of memory: the 512 MB Gradle takes
  on its own aren't enough for BouncyCastle's classes.
- **The version is supplied at build time**, with `-PversionCode=42
  -PversionName=3.1.0`, or with the environment variables
  `ORG_GRADLE_PROJECT_versionCode` and `ORG_GRADLE_PROJECT_versionName`.
  Local builds have version code 1 and version name `0.0.0-dev`.
  `app/build.gradle` checks both:
  - `versionName` must be a [semantic version](https://semver.org) (semver
    2.0.0), e.g. `3.1.0`, `3.1.0-preview.1` or `3.1.0+build.5`. It is only
    shown (About screen) and written to exports as `app-version`. Nothing
    compares it: the database has its own data version and exports their
    own format version, see [Database](#database) and [XML](#xml).
  - `versionCode` must be a whole number from 1 to 2,100,000,000 (the Google
    Play limit). Android doesn't install an update with a lower one.
- **Debug builds are signed with the keystore in `-PdebugKeystore=<path>`**
  (or `ORG_GRADLE_PROJECT_debugKeystore`), if given, else with the key the
  Android Gradle plugin generates. A relative path is relative to `app/`.
  See [Debug signing key](#debug-signing-key).
- **Release builds are shrunk with R8** (`minifyEnabled`,
  `shrinkResources`) but not obfuscated (`-dontobfuscate` in
  `proguard-rules.txt`), so stack traces stay readable. Without shrinking,
  CameraX, the Kotlin runtime it brings and BouncyCastle, of which the app
  uses a small part, would make the APK about 7 MB larger. R8 needs no rules
  for BouncyCastle, since the app calls its classes directly and not through
  its provider, which finds them by name.
- BouncyCastle comes in three jars, `bcprov`, and for OpenPGP `bcpg` with
  `bcutil`. `packaging` in `app/build.gradle` leaves out their message texts
  (`org/bouncycastle/**`), which only unused classes read, and which R8
  doesn't remove, and the OSGi manifests, which are in all three and would
  fail the build. So would their license, `META-INF/LICENSE.md`, which is the
  same in each: one of them stays in the APK (`pickFirsts`).
- `unitTests.returnDefaultValues = true`, since `FileImporter` logs through
  `android.util.Log`, which is a stub in local unit tests. `org.json`, which
  the import of other apps' exports reads JSON with, is one too: the tests
  have the `org.json` library in its place.

The "Build" workflow, `.github/workflows/build.yml`, runs on every push and
pull request that changes the app, the Gradle build, its properties or
wrapper, `publish.sh` or the workflow itself (`paths` in the file), not on
changes to the docs or screenshots alone; "Run workflow" on the Actions tab
runs it on any branch. It installs platform `android-37.0` and build tools
36.0.0, runs `testDebugUnitTest lintDebug assembleDebug assembleRelease`, and
uploads the debug APK, not zipped, as `Passdroid_v<version>_debug.apk`. The
version is `<next release>-build.<run number>`, e.g. 3.1.0-build.42: the next
release is computed from the tags as in [Releasing](#releasing) (`publish.sh
version -p false`), so the checkout fetches them. The version code is the run
number, so each CI build updates the one before. Keep the file name
`build.yml`: renaming it starts the run numbers at 1 again. The release build
is there to check that R8 keeps what the app needs. The debug APK is signed
with the keystore in the secret `DEBUG_KEYSTORE_BASE64`, so the debug APKs of
different runs install over each other, see [Debug signing
key](#debug-signing-key). Without the secret, e.g. in pull requests from
forks, it is signed with a key generated for the run, and a notice in the run
says so. Releases are made with the "Publish" workflow, see
[Releasing](#releasing).

## Source layout

All code is in `app/src/main/java/com/kodholken/passdroid/`.

| Area | Classes |
|---|---|
| Startup | `PassdroidApplication`, `MainActivity`, `InitializeActivity`, `PasswordLengthHint`, `LoginActivity`, `HorizontalSwipe`, `ShortPasswordReminder`, `VaultShortcuts`, `VaultShortcutActivity` |
| Session | `Session`, the four `Timeout*Activity` base classes, `ScreenOffListener` |
| Crypto | `MasterKey` (key derivation), `Crypto` (legacy key, AES helpers), `PasswordEntry` (field encryption), `Base64` |
| Data | `db/PasswordData`, `db/SystemData`, `db/DbMigration`, `db/Vaults`, `PasswordModel`, `PasswordModelListener` |
| Entries | `PasswordListActivity`, `PasswordAdapter`, `FullWidthLayout`, `ShowActivity`, `AddActivity`, `EditActivity`, `PasswordToggle`, `DateField`, `Tags`, `EntryDraft`, `StatisticsActivity`, `Statistics` |
| Clipboard | `Utils.copyPasswordToClipboard()`, `Utils.copyToClipboard()`, `ClipboardClearReceiver` |
| Fingerprint | `BiometricUnlock`, `SettingsActivity` |
| Autofill | `PassdroidAutofillService`, `AutofillStructure`, `FieldClassifier`, `UrlMatch`, `TrustedBrowsers`, `AutofillActivity`, `AutofillPickerActivity`, `SettingsActivity` |
| Export and import | `ImportExportActivity`, `FileExportActivity`, `FileExporter`, `FileImportActivity`, `FileImporter`, `FileImporterException`, `ImportPasswordActivity`, `SettingsBackup`; other password managers' exports: `ThirdPartyImporter`, `ThirdPartyEntry`, `CsvImporter`, `CsvParser`, `BitwardenJsonImporter`, `OnePasswordImporter`, `ProtonPassImporter`, `ZipEntryReader`; authenticator apps' exports: `AegisImporter`, `TwoFasImporter`, `GoogleAuthMigration`, `MigrationImportActivity`; other apps' encrypted exports: `EncryptedExport`, `BitwardenEncryptedExport`, `AegisEncryptedExport`, `ProtonEncryptedExport`, `KdbxDatabase`, `KdbxXmlImporter`, `ForeignCrypto` |
| 2FA | `Totp`, `TotpMerge`, `TotpCodeAdapter`, `QrScan`, `ScanActivity`, `QrDecoder`, `QrEncoder` |
| Generator | `PasswordGenerator`, `GeneratePasswordActivity`, `DisplayPasswordActivity`, `PasswordStrength` |
| Settings | `SettingsActivity`, `res/xml/settings.xml`, `ThemeSetting`, `FontSetting`, `ChangePasswordActivity`, `InitializeActivity` (adding a vault) |
| Misc | `Utils`, `Version`, `Constants`, `AboutActivity`, `RetainedText` |

Resources worth knowing: `res/values-night/` (dark theme colors),
`res/layout-land/` (landscape layouts of the About screen and the
generator), `res/values-land/` and `res/values-sw600dp/` (the action
bar's subtitle on a phone in landscape and on a tablet, see
[Settings, theme and fonts](#settings-theme-and-fonts)),
`res/values/arrays.xml` (setting values, generator character sets,
strength ratings), `res/xml/autofill_service.xml` (the autofill service,
see [Autofill](#autofill)), `assets/fonts/` (Roboto Mono and its license).

Unit tests are in `app/src/test/java/com/kodholken/passdroid/`, see
[Tests](#tests).

## Startup and navigation

1. `PassdroidApplication.onCreate()` registers the `ScreenOffListener`.
   This runs whenever the process starts, also when Android restarts the
   process for the activity that was on top, which doesn't go through
   `MainActivity`.
2. `MainActivity` (the launcher activity) decides where to go in
   `onResume()`:
   - logged in: the password list;
   - otherwise it makes sure that the current vault is one of the vaults
     (`Vaults.checkCurrent()`, see [Vaults](#vaults)) and that its `system`
     table exists, runs `DbMigration.preLoginMigration()`, which stores the
     data version if there is none (see [Database](#database)), and starts
     `LoginActivity` if there is a vault, else `InitializeActivity`.

   It is the root of the app's task. When the app is started with an intent
   other than the one that started the task, e.g. from the launcher after an
   installer's "Open", Android adds a second `MainActivity` on top of the
   task instead of only bringing it to the front. That one finishes in
   `onCreate()`, before `onResume()`, so the task shows as it was instead of
   getting a second login screen or list. The same goes for another app that
   starts `MainActivity` in its own task, without `FLAG_ACTIVITY_NEW_TASK`:
   it gets nothing.

   The shortcut of a vault on the home screen starts `VaultShortcutActivity`,
   which starts `MainActivity`, see [Opening a vault from the home
   screen](#opening-a-vault-from-the-home-screen).
3. `InitializeActivity` creates the master key from the new password (at
   least 15 characters), stores the record in the default vault's database
   and logs in. Its two fields have eye buttons (`PasswordToggle`), as do
   the three of `ChangePasswordActivity`. With `EXTRA_ADD_VAULT`, from the
   login screen, or `EXTRA_ADD_VAULT_IN_SESSION`, from Settings, it adds a
   vault instead, see
   [Choosing and adding a vault](#choosing-and-adding-a-vault). It can also
   restore a backup into the vault it sets up or adds, see
   [Restoring a backup](#restoring-a-backup).
4. `LoginActivity` logs into the current vault. It derives the key in a
   background thread, runs the data migrations and fills the empty pins and
   tags (`DbMigration.postLoginMigration()`, see [Database](#database)),
   upgrades a legacy master key (see [Master key](#master-key)), and starts
   `PasswordListActivity`, which opens with the vault's start view, its
   entries or its 2FA codes (`Vaults.getStartView()`, see
   [Renaming and deleting a vault](#renaming-and-deleting-a-vault)). It
   stays below the list, so a logout returns to it. Started for autofill
   with `EXTRA_FOR_RESULT`, it finishes with
   `RESULT_OK` instead, see [Autofill](#autofill).

Back handling: back on the login screen and on the welcome screen exits the
app. It sets `Session.setExitMain(true)` so that `MainActivity` finishes
itself instead of starting that screen again. A login screen started for
autofill returns to the app that asked instead, and the setup of an added
vault to the login screen or to Settings, whichever started it. Back on the
password list closes the search, else returns to the vault's start view
from the other view, else asks whether to log out. Back on the add and
edit screens asks whether to discard unsaved changes, if there are any. On Android 13 and later
back is handled with an `OnBackInvokedCallback`, since Android 16 doesn't
deliver `onBackPressed()` to apps that target it.

### Choosing and adding a vault

A full-width button at the top of the login screen (`vault_button` in
`login.xml`) shows the current vault's name with a ▾ when there are several
vaults. With one vault it is hidden, so that the screen looks as it did
before there were vaults; a vault is then added in Settings. It is as wide
as the login buttons below it and at least 56dp tall, so that it can be
tapped anywhere along its width, not only on its text. It is flat, with a
faint rounded fill lighter than theirs (`drawable/vault_button.xml`), and
a gap of 24dp below it (`layout_marginBottom`) sets it apart from the
prompt "Enter your master password". `onResume()` updates it, after
`Vaults.checkCurrent()`.

- **Choosing**: the button opens a dialog with the vaults, the current one
  checked, and "Add vault…". Choosing another vault
  makes it current, runs `verifyTable()` and `preLoginMigration()` for it as
  `MainActivity` does, empties the password field, shows the fingerprint
  button if that vault has fingerprint unlock, and then opens its prompt. A
  fingerprint prompt opened for one vault, or a password login whose key
  is still being derived, doesn't log in once another vault has been
  chosen or the user has logged in, e.g. on the login screen that autofill
  opens in another app; its keys are wiped. The screen then finishes if
  the user is logged in, as `onResume()` does, or else shows the vault now
  chosen, which its next login opens, and its fingerprint button. In split
  screen, from Android 10 on, both login screens stay resumed, so
  `onResume()` doesn't run there to do it.
- **Switching**: a swipe on the button to the left makes the next vault
  current, and one to the right the one before, in the order of the dialog
  (`Vaults.neighbor()`), wrapping around at the ends, so with two vaults
  either way leads to the other. It reads the vaults again first
  (`checkCurrent()`), as a tap does, and then does what choosing that vault
  in the dialog does (`selectVault()`), its fingerprint prompt included. It
  does nothing while a password login is under way, or once the user is
  logged in. `HorizontalSwipe` tells a swipe from a tap with
  the platform's thresholds (`GestureDetector`, `ViewConfiguration`): a
  touch that moves further than the touch slop is no tap, so the button
  gets a cancel and doesn't click when the finger lifts on it, and it is a
  swipe if it ends in a fling, faster than the minimum fling velocity, that
  went further sideways than the paging touch slop and at least twice as
  far sideways as up or down. A shorter, slower or mostly vertical drag
  does nothing. A tap, a key and a click by an accessibility service such
  as TalkBack (`performClick()`) still open the dialog.
- **Adding**: "Add vault…" starts `InitializeActivity`: in Settings
  (`add_vault`) with `EXTRA_ADD_VAULT_IN_SESSION`, and in the login screen's
  dialog with `EXTRA_ADD_VAULT`. Either way it asks for a name above the
  password fields: trimmed (`Vaults.cleanName()`), required, at most 50
  characters, and not the name of another vault, ignoring case
  (`Vaults.isNameTaken()`). Continue checks it, derives the key as a setup
  does, and only then `Vaults.create()` creates the database: the `system`
  table, the data version, the name, if a backup is restored into the vault
  its entries, in the `data` table, and its vault settings (see [Restoring a
  backup](#restoring-a-backup)), and last the key record, which makes it a
  vault. Without a backup, the `data` table is created when `PasswordModel` is
  made for the vault, or when an entry is copied into it with `addEntry()`. If
  a write fails, the file is deleted again. `create()` doesn't make the vault
  current, and the vault has no fingerprint unlock until it is turned on while
  logged into it. So Back leaves nothing behind. The two ways differ in the
  session, and in what follows:
  - **From Settings**, while logged in, the user stays logged into the vault
    they are in. Creating a vault needs only its key record and, with a
    backup, its entries encrypted with its key, so the new key is wiped in the
    background thread as soon as it is derived and has encrypted them. The new
    vault doesn't become current, and the session, its key and the loaded
    entries stay as they are. The screen sets `needReload`, so that the list
    shows the vault's name in its subtitle, which it does with more than one
    vault, and returns to Settings with the toast "Vault "<name>" added", or
    after a restore with a dialog of that title, which reports it
    (`showReport()`, see [Restoring a backup](#restoring-a-backup)); Back
    returns there too. It is a screen of the session, though it doesn't extend
    a timeout base class: it registers the timeout receiver, counts its
    resumes and pauses in the session, and finishes when it comes back after
    the login it was started in has ended, also if the user has logged in
    again since, as those do (see [Logging out](#logging-out)). So the logout
    timer starts only when the app goes to the background, and a logout, by
    the timeout or when the screen turns off, finishes it and creates nothing,
    also while the key is being derived: the result is dropped, and the key is
    wiped already. Once the key is derived, it also checks
    `Session.isTimeoutDue()`, as the timeout receivers do: if the logout delay
    has passed in the background meanwhile, it logs out and creates nothing,
    also when the timeout broadcast hasn't come yet, since the alarm is
    inexact and Android 14 and later hold broadcasts back while the app is
    cached (see [The timeout](#the-timeout)).
  - **From the login screen**, while logged out, the new vault becomes current
    and the user is logged into it. After a restore, the list reports it. Back
    returns to the login screen, which stays below the list as after a login.
    If the user has logged in meanwhile, e.g. to fill a login into another
    app, it creates nothing and closes, also when it comes back from the file
    picker of a restore, whose file it then doesn't read.
- **Started for autofill**, the login screen's dialog lists only the
  vaults, without "Add vault…": the setup would open the list instead of
  returning to the app that asked. A swipe switches the vault as on the
  app's own login screen.

### Opening a vault from the home screen

On Android 8.0 and later, "Add to home screen" (`vault_shortcut`) in the
vault's group in Settings adds a shortcut to the home screen that opens the
login screen on the vault the user is logged into, with its fingerprint
prompt, whichever vault is current when it is tapped. `VaultShortcuts` adds
the shortcut, and `VaultShortcutActivity` is the screen it starts.

- **The shortcut**, a pinned shortcut in Android's terms, has the id
  `vault-<id>`, the vault's name as its label, the app's icon, and an intent
  that starts `VaultShortcutActivity` with the vault's id in `EXTRA_VAULT`.
  A shortcut on the home screen keeps this intent across updates of the
  app, so the class and the extra must keep their names.
- **Adding** (`pin()`): `ShortcutManager.requestPinShortcut()` asks the
  launcher, which asks the user in a dialog of its own. That is another
  app's activity, like the file picker, so Settings sets the extended
  timeout first (see [The timeout](#the-timeout)). Nothing tells the app
  what the user chose. The setting is disabled, and says so, while the
  default launcher can't add shortcuts (`isSupported()`, checked in
  `onResume()`), and an alert says "The shortcut could not be added." if
  the request fails.
- **Renaming and deleting** the vault: `Vaults.rename()` renames the
  shortcut (`rename()`). `Vaults.delete()` disables it (`disable()`), since
  an app can't remove a shortcut from the home screen: it stays there until
  the user removes it, and a tap says "This vault no longer exists." The
  default vault has the same id when it is set up again after the last vault
  was deleted. A disabled shortcut can't be added, so `pin()` first enables
  the shortcut and gives it the vault's current name. So the old shortcut,
  if it is still on the home screen, works again too.
- **`VaultShortcutActivity`** isn't exported: the launcher starts a shortcut
  through the system (`LauncherApps.startShortcut()`), which starts its
  intent as the app itself. So no other app can change the vault the login
  screen opens. It has no window (`Theme.NoDisplay`), so it needs no
  `FLAG_SECURE`, and finishes in `onCreate()`. It has a task of its own
  (`taskAffinity=""`), kept out of the recent apps: it would become the root
  of the app's task if there is none, and the `MainActivity` it starts would
  then finish, see [Startup and navigation](#startup-and-navigation).
- It first runs `Session.logoutIfDue()`, so a session whose logout is due
  ends before the check, and its open screens close. Then it does what
  `VaultShortcuts.actionFor()` says:
  - **Logged out** (`SWITCH`): it makes the vault current and starts
    `MainActivity` with `FLAG_ACTIVITY_CLEAR_TASK`, which closes the app's
    open screens. `MainActivity` prepares the vault's database and starts
    the login screen, which opens the fingerprint prompt if the vault has
    fingerprint unlock, also right after a logout from the menu
    (`setLoggedOutByUser(false)`). The same for the vault that is current
    already, so the login screen always opens afresh, with an empty field.
  - **Logged into the vault** (`OPEN`): the app comes to the front as it
    is. Its task isn't cleared, since that would close an open editor.
  - **Logged into another vault** (`LOG_OUT_AND_SWITCH`), i.e. with "Log out
    on close" off, or within the logout delay: it logs out of that vault
    with `Session.logoutAndClose()` and goes on as when logged out. The
    editors keep their changes as a draft, as at any logout.
  - **The vault no longer exists** (`GONE`): it says "This vault no longer
    exists." and brings the app to the front as it is. Launchers don't start
    a disabled shortcut, so this is only for one that couldn't be disabled.
- A login under way, or a fingerprint prompt open, for another vault, e.g. on
  the login screen that autofill opens in another app, doesn't log in, as when
  another vault is chosen, see [Choosing and adding a
  vault](#choosing-and-adding-a-vault). Nor does a master password change or a
  deletion under way in the vault that was logged out of touch the one now
  current, see [Background work](#background-work).

### Renaming and deleting a vault

Settings starts with the group of the vault the user is logged into
(`vault_group`), titled `Vault "<name>"`, see [Settings, theme and
fonts](#settings-theme-and-fonts): "Vault name" (`vault_name`), whose summary
is the vault's name, "Screen after login" (`start_view`), "Add to home screen"
(`vault_shortcut`, from Android 8.0 on, see [Opening a vault from the home
screen](#opening-a-vault-from-the-home-screen)), "Change master password",
fingerprint unlock, "Import / Export" and "Delete this vault" (`delete_vault`).
"Add vault…" (`add_vault`, see [Choosing and adding a
vault](#choosing-and-adding-a-vault)) doesn't act on that vault, and is the
first item of the App group below it. None of `vault_name`, `start_view`,
`vault_shortcut`, `add_vault` and `delete_vault` is persisted.

- **Renaming**: a dialog with the name (`vault_name_dialog.xml`), checked
  as when a vault is added, and stored with `Vaults.rename()`. The
  summary of "Vault name" and the title of the vault's group show the new
  name at once. It sets `needReload`, so the list shows the new name in
  its subtitle, which it shows with more than one vault. The label of the
  vault's shortcut on the home screen follows (`VaultShortcuts.rename()`).
- **Screen after login**: whether the list opens with the vault's entries,
  the default, or its 2FA codes, a list whose summary is the choice.
  `SettingsActivity` sets its value from `Vaults.getStartView()` in
  `onResume()`, so it also shows one an import brought, and stores a
  choice with `Vaults.setStartView()` while logged in. If that fails, it
  says "The setting could not be saved." with the reason, and the setting
  keeps the stored value. The list reads it when it opens, so it applies
  from the next login, and Back returns to it from the other view (see
  [Startup and navigation](#startup-and-navigation)), reading it again, so
  that applies at once. It is stored in the clear, like the name, and
  exported with the vault's entries, see [XML](#xml).
- **Deleting**: a dialog names the vault, says that it can't be undone and
  offers "Export first", which opens the export screen. Delete then asks for
  the vault's master password, in the field of `password_dialog.xml`, with
  `FLAG_SECURE` on its window, and checks it with `MasterKey.unlock()` in
  `Utils.runWithProgress()`, as before an unencrypted export; a wrong one
  asks again, and the fingerprint isn't offered. A logout while it is
  checked deletes nothing, see [Background work](#background-work). The
  right one logs out (`Session.logout()`), deletes the vault with
  `Vaults.delete()`, its database with `Context.deleteDatabase()`, which
  deletes its journal too, and its Keystore key, disables its shortcut on
  the home screen (`VaultShortcuts.disable()`), and closes Settings. The
  list below finishes after the logout, and the login screen opens the first
  of the other vaults, which `delete()` made current, and hides its vault
  button if that is the only one left. After the last vault the login screen
  finishes too, so that `MainActivity` starts the setup of a new first
  vault in `password.db`.

### Copying and moving an entry

The overflow menu of the entry screen has "Copy to vault…" (`MENU_COPY`)
and "Move to vault…" (`MENU_MOVE`) below "Pin to top", when there is more
than one vault and the entry isn't damaged (see
[Entry encryption](#entry-encryption)), since its damaged values can't be
encrypted again. A pin that repairs the only damaged field brings them back
(`invalidateOptionsMenu()`).

- **Choosing**: a dialog, "Copy to vault" or "Move to vault", lists the
  other vaults by name, in the order of `Vaults.list()`, also when there is
  only one other. It has `FLAG_SECURE` on its window, as the list of vaults
  on the login screen.
- **Unlocking**: each vault's entries are encrypted with its own key, and
  only the vault the user is logged into is unlocked, so the chosen vault
  is unlocked for this one write.
  - With fingerprint unlock on for that vault, available on the device,
    and a record that isn't legacy, the prompt opens first, titled
    "Unlock" and the vault's name, with "Use password" (see
    [Fingerprint unlock](#fingerprint-unlock)). Its key is checked against
    that vault's record with `MasterKey.verifyKey()`, as at the login; one
    that doesn't match turns that vault's fingerprint unlock off. "Use
    password" and a cancel ask for the master password, and so does a
    failure, with its message in front of the prompt, e.g. that
    fingerprint unlock was turned off because the fingerprints of the
    device have changed.
  - The master password, typed in the field of `password_dialog.xml` with
    `FLAG_SECURE` on the dialog's window, is checked against the vault's
    record with `MasterKey.unlock()` in `Utils.runWithProgress()`, as
    before deleting a vault; a wrong one asks again.

  A legacy record unlocks with the legacy key, as at the login, and
  that vault's next login upgrades the new entry with the others
  (`DbMigration.changeKey()`). The user isn't logged into the other vault:
  the session, the current vault and the loaded entries stay as they are,
  since the current vault only changes while the user is logged out (see
  [Vaults](#vaults)).
- **Writing**: on the UI thread, like the other writes of the screen. If
  the user has been logged out meanwhile, the screen finishes and nothing
  is written. Otherwise `PasswordEntry.encryptedCopy()` decrypts every
  field and the pin with the session key and encrypts them with the other
  vault's key, into a copy without an id that keeps only the encrypted
  values, and `Vaults.addEntry()` inserts it into that vault's `data` table
  as a new row. The other key is wiped right after, whatever the outcome.
  There is no check for duplicates: copying an entry twice gives two
  entries. A copy that can't be encrypted, a vault whose entries are of an
  older data version (see [Vaults](#vaults)) and a failed write show "The
  entry was not copied: …" (or "moved"), and nothing is written.
- **After a copy** a toast says "Copied to" and the vault's name, and the
  screen stays. **A move** then deletes the row here, as Delete does
  (`deleteEntry()`), sets `needReload`, says "Moved to" and the vault's
  name, and finishes, back to the list or the 2FA codes screen. The two
  databases are separate files, with no transaction across them, so a move
  deletes the entry only once the copy is written: a failure can leave it
  in both vaults, but never in neither. If the delete fails, the screen
  says "The entry was copied to …, but not deleted here: …" and stays
  open.

## Session and automatic logout

`Session` is a process-wide singleton with the key, the login state, a
"reload the list" flag and the timeout state. Nothing of it is persisted:
when the process dies, the user is logged out.

### Logging out

`Session.setLoggedIn(false)` is the single place where a logout happens,
whatever the reason. It calls the logout listeners with the key, then zeroes
the key array, drops the reference, and calls `PasswordModel.clear()` to drop
the decrypted entries. A `Session.LogoutListener`
(`addLogoutListener()`, `removeLogoutListener()`) can still use the key in
`beforeLogout()`, e.g. to encrypt something with it. A listener that throws
a `RuntimeException` is logged and the logout goes on. `logout()` (the menu
item and back on the list) also sets `loggedOutByUser`, so the login screen
doesn't open the fingerprint prompt right away. `logoutAndClose()`, for a
logout that neither the user nor the timeout broadcast makes (when the
screen turns off, when `logoutIfDue()` finds a logout due, and by the
shortcut of another vault), doesn't set it, and sends the timeout broadcast,
so that the open screens finish.

Activities that show data extend one of four base classes:
`TimeoutActivity`, `TimeoutListActivity`, `TimeoutPreferenceActivity` and
`SherlockTimeoutActivity`. They are copies of the same code on different
platform base classes, and `SherlockTimeoutActivity` is identical to
`TimeoutActivity`. Each:

- sets `FLAG_SECURE` on its window,
- registers a receiver for the timeout broadcast that is not exported on any
  Android version (see [Android platform details](#android-platform-details)),
  which logs out and finishes the activity if a timeout is due (see
  [The timeout](#the-timeout)),
- applies the theme and recreates itself when the theme setting changed,
- keeps its content clear of the system bars (`Utils.applySystemBarInsets()`),
- counts resumes and pauses in the session. When the count drops to 0, the
  app has gone to the background (or to another app's activity) and
  `Session.setTimeoutTimer()` runs. `onResume()` runs
  `Session.clearTimeoutTimer()`,
- belongs to the login it was started in: it keeps the number of that login
  (`Session.getLoginId()`), also in its saved state (`session_login`), so
  that it still belongs to it when Android recreates it, also in a later
  process. It finishes in `onResume()` when that login is over
  (`isLoginOver()`), whichever way it ended. The list and the add and edit
  screens check it in `onCreate()` too, before they show a dialog or listen
  for the logout. The add and edit screens first run `Session.logoutIfDue()`
  there, see [Screens and data flow](#screens-and-data-flow).

So a screen also finishes if the user has logged in again before it came
back, e.g. to fill a login into another app: the vault logged into now may
be another one, which the screen must not show or change. The timeout
broadcast alone wouldn't do, since a screen that Android has destroyed has
no receiver, and the receivers ignore a broadcast that comes after the next
login. After a login to the same vault a screen finishes too, since the
logout has emptied the editors, and only a new list offers their draft (see
[Screens and data flow](#screens-and-data-flow)). Below the list, the login
screen then finishes, since the user is logged in, and `MainActivity` starts
a new list. A rotation, a theme change and a new master password leave the
login, and so the screens, as they are. A subclass that loads, shows or
deletes something in `onResume()` first checks `isFinishing()`, after
`super.onResume()`.

`LoginActivity` and `InitializeActivity` don't extend one of them, so they set
`FLAG_SECURE` themselves, first thing in `onCreate()`, as does the autofill
trampoline `AutofillActivity`, which shows nothing and runs
`Session.clearTimeoutTimer()` itself before it checks the login.
`VaultShortcutActivity`, which a vault's shortcut starts, has no window, and
runs `Session.logoutIfDue()` before it checks the login. The autofill picker
is a `TimeoutListActivity` like the list, though it runs in the task of
another app, see [Autofill](#autofill). `InitializeActivity` adding a vault
from Settings is a screen of the session all the same, and does the rest
itself: the timeout receiver, the resume counting, keeping the login it was
started in, and finishing when that login is over, in `onResume()` and, after
the file picker of a restore, in `onActivityResult()`, see [Choosing and
adding a vault](#choosing-and-adding-a-vault).

### The timeout

- `setTimeoutTimer()` records the device sleep time and, if "Log out on
  close" is on, sets an inexact `ELAPSED_REALTIME` alarm for the logout
  delay (5 s by default, `logout_delay` setting). The alarm sends the
  timeout broadcast, as an immutable `PendingIntent` limited to the app's
  package.
- `clearTimeoutTimer()` cancels the alarm and logs out **if the deadline has
  passed** (`logoutIfDue()`), with `logoutAndClose()`, so that all open
  screens close, not only the one that comes back. The alarm is inexact, and
  since Android 14 broadcasts are held back while the app is cached, so the
  check on return is what actually enforces the timeout.
- `VaultShortcutActivity` runs `logoutIfDue()` alone, which leaves a running
  timer as it is. It may bring the app to the front with another app's
  screen on top, such as the file picker. Then no screen of the session
  resumes and pauses again, which would set the timer again. The add and
  edit screens run it in `onCreate()`, before `onResume()` clears the timer.
- While the system file or image picker, the camera permission dialog,
  Android's dialog that sets the autofill service, or the home screen's dialog
  that adds a vault's shortcut, is open for the app,
  `setExtendedTimeout(true)` makes the delay at least 2 minutes. The activity
  that started the picker calls `clearTimeoutTimer()` itself in
  `onActivityResult()`, which runs before `onResume()`, and finishes if the
  session ended. The export and the import screen, and the one that adds a
  vault from Settings, whose picker chooses a backup, finish there also if the
  user has logged in again since (`isLoginOver()`, `Session.isSameLogin()`):
  otherwise the export would write the entries of the vault logged into now to
  a file chosen for another one, and the other two would read a file chosen in
  the earlier login. The other screens at most fill their own fields or lists
  from the result, and `onResume()` then finishes them. The home screen's
  dialog gives no result, so there only the next `onResume()` clears the
  timer.
- **The alarm outlives the process** that set it, which an update or
  swiping the app away from the recent apps ends. So `setTimeoutTimer()`
  and `clearTimeoutTimer()` look its `PendingIntent` up (the same intent,
  request code and flags, with `FLAG_NO_CREATE`) and cancel it, whichever
  process set it, and the receivers log out only if
  `Session.isTimeoutDue()`: the session has already ended, or its own
  deadline has passed. They ignore any other timeout broadcast, so the alarm
  of an earlier process, or a broadcast held back past a later login,
  doesn't end the session. The screens of the earlier login that such a
  broadcast was meant for finish when they resume, see
  [Logging out](#logging-out).
- Each automatic logout logs its reason with `Utils.debug()`, and the
  receivers log each broadcast they get, ignored or not
  (`adb logcat -s Passdroid`).
- A login clears a timer and a pause time left from before it, so the login
  isn't undone right away, also not by the alarm of an earlier process: the
  receivers ignore it, and the next resume cancels it.

### Screen off

- `ScreenOffListener` receives `SCREEN_OFF` and `SCREEN_ON`. It is
  registered once per process on the application context (a manifest
  receiver can't get these broadcasts). It calls `Session.screenOff()`,
  which logs out and sends the timeout broadcast if "Log out when the screen
  turns off" is on, and `ClipboardClearReceiver.clear()` if a password was
  copied.
- Since Android 14 these broadcasts are also held back for cached apps and
  only the last one is delivered, which is then usually `SCREEN_ON`. That is
  why `SCREEN_ON` is handled the same way.
- As a backup for the held-back broadcasts, `logoutIfDue()`, which
  `clearTimeoutTimer()` runs, compares the device sleep time
  (`elapsedRealtime() - uptimeMillis()`, the uptime clock stops while the
  device sleeps) with the value recorded when the app went to the
  background. If the device slept for more than a second, the
  screen was off, and the user is logged out and the open screens close.

### Background work

`Utils.runWithProgress()` runs slow work (key derivation, an import with a
password, reading a QR code from an image) in a plain thread behind a
non-cancelable progress dialog, and the completion on the UI thread, unless
the activity has been destroyed or is finishing. Screens guard against
starting the same work twice with a flag.

A logout can come while the work runs, and then another login, into another
vault, before the screen is destroyed: a vault's shortcut on the home screen
changes the current vault right after its logout, while the logout's
broadcast and the end of the screen come later. So a completion that
writes to the current vault or deletes it, a master password change or the
deletion of a vault, first checks `Session.isSameLogin()` with the
`getLoginId()` of when the work was started, a number that is different for every login. If it isn't
the same login, the screen finishes and nothing is changed. The check of the
master password before an unencrypted export does the same with the login of
its screen (`isLoginOver()`). The login screen checks the vault instead, see
[Choosing and adding a vault](#choosing-and-adding-a-vault). Copying or
moving an entry decrypts the entry with the key of the session first, which
fails with another vault's.

The number is also different for a login in a later process, since a process
starts counting at a random number. The screens of the session need that:
they keep the number of their login in their saved state, which outlives the
process, see [Logging out](#logging-out).

## Master key

### Current format

`MasterKey` derives a 256 bit key with **PBKDF2-HMAC-SHA256**, 600,000
iterations and a random 16 byte salt. The `system` table stores the record

```
pbkdf2-sha256$<iterations>$<base64 salt>$<base64 verifier>
```

with `verifier = SHA-256("passdroid-key-verifier" || key)`. A password is
checked by deriving the key with the stored salt and iteration count and
comparing the verifier in constant time (`MessageDigest.isEqual`).

- `deriveKey()` uses the platform's `PBKDF2WithHmacSHA256`. On Android 7.0
  and 7.1, which don't have it, and for an empty password, which the platform
  rejects, it falls back on a pure Java implementation of RFC 8018
  (`pbkdf2HmacSha256()`), tested against the RFC 7914 test vectors. Both
  encode the password as UTF-8.
- Iteration counts read from files and from the database's record are
  capped at `MAX_ITERATIONS` (10,000,000); a record with more, or with fewer
  than 1, doesn't unlock.
- `MIN_PASSWORD_LENGTH` (15) is counted in code points. It only applies to
  new master passwords; a login with a shorter one that opens the list
  passes `EXTRA_SHORT_PASSWORD` to it, which shows a reminder with Change,
  Later and "Don't remind me", unless that was chosen before. The choice
  is kept by `ShortPasswordReminder` in the `short_password_reminder`
  attribute, for every vault: one byte, on or off, encrypted with the
  vault key in AES-256-GCM with a random nonce and the attribute name as
  associated data, 40 characters in Base64 either way. The list reads it
  and stores it again with a fresh nonce once after every login
  (`renew()`), or the login screen does after a login for autofill, which
  opens no list (see [Autofill](#autofill)). So a vault has it from its
  first login on, short master password or not; it is on while it is
  missing or doesn't decrypt.
  `DbMigration.changeKey()` stores it turned on, with the new key. On the
  setup and change screens `PasswordLengthHint` shows the minimum below
  the field and counts the missing characters while typing. There is no
  strength meter: `PasswordStrength` assumes random characters and would
  rate a typed password like `Password1234!` as excellent.

### Legacy format

The original Passdroid derives the key without a salt or iterations:

- The key is `HMAC-SHA256(key = "notverysecretiv", password)`
  (`Crypto.hmacFromPassword()`).
- The record is the base64 of 32 bytes that, XORed with that HMAC, give 28
  random bytes followed by their CRC32 (`Crypto.verifyPassword()`). So a
  guess costs one HMAC and a CRC. A record of another length fails the
  login.
- `MasterKey.isLegacy()` recognizes it by the missing `pbkdf2-sha256$`
  prefix.

At a successful login with a legacy record, `LoginActivity` also creates a
new PBKDF2 key from the password and calls `DbMigration.changeKey()`, which
re-encrypts all entries and stores the new record in one transaction. If
that fails, the legacy key stays in use and the upgrade is tried again at
the next login. Fingerprint unlock can't be turned on before the upgrade.

### Changing the master password

`ChangePasswordActivity` derives the key from the old password (which
verifies it) and a new key from the new password in a background thread,
then calls `DbMigration.changeKey()`. If the user has been logged out
meanwhile, nothing is changed, also if they are logged in again, and both
keys are wiped, or dropped unwiped if the screen has closed already, see
[Background work](#background-work). On success the old session key is
zeroed and replaced, and fingerprint unlock is turned off, since its stored
key is the old one.

`DbMigration.changeKey()` decrypts every entry with the old key and only
continues if every field decrypted. It then re-encrypts all entries, updates
the `key` record, deletes the stored fingerprint key and stores the
reminder setting turned on, with the new key (see [Current format](#current-format)),
all in one SQLite transaction. It runs on the UI thread.

## Database

One SQLite database per vault, in the app's private storage: `password.db`
(`Constants.DBNAME`), the database of the versions with one vault, and
`vault-<id>.db` for the others, see [Vaults](#vaults). Schema version 5
(`Constants.DBVERSION`).

```sql
CREATE TABLE data (id INTEGER PRIMARY KEY AUTOINCREMENT,
                   system TEXT NOT NULL, username TEXT, password TEXT,
                   note TEXT, url TEXT, email TEXT, totp TEXT, date TEXT,
                   pinned TEXT, tags TEXT);

CREATE TABLE system (id INTEGER PRIMARY KEY AUTOINCREMENT,
                     attribute TEXT NOT NULL, value TEXT);
```

Every value in `data` except `id` is encrypted, see
[Entry encryption](#entry-encryption). `system` holds attributes:

| Attribute | Value |
|---|---|
| `key` | The master key record |
| `data_version` | The data version, `DbMigration.DATA_VERSION` (3) |
| `version` | An app version, e.g. `2.4`, which older databases have instead of `data_version`. Replaced by `data_version` at the next start |
| `biometric_key` | The master key encrypted for fingerprint unlock, see [Fingerprint unlock](#fingerprint-unlock) |
| `short_password_reminder` | Whether the list reminds of a short master password after a login that opens it (`ShortPasswordReminder`): `base64(nonce (12 bytes) \|\| AES-256-GCM(1 byte, 1 on or 0 off) \|\| tag (16 bytes))`, encrypted with the vault key, with the attribute name as associated data. Stored for every vault after each login, see [Master key](#master-key) |
| `entry_draft` | The unsaved changes of the add or edit screen, if any, until the next login (`EntryDraft`): `v2\|<entry id, -1 for a new entry>\|<saved at, ms>\|`, then the nine fields the editors edit (system, username, password, note, URL, email, 2FA secret, date, tags), encrypted like an entry's and separated by `\|`, each empty if it is `null`. The pin isn't one of them, since the editors keep it. A `v1` draft, which a logout before an update of the app may have left, has the first eight, without the tags, and is still read |
| `vault_name` | The name of the vault (`Vaults.NAME_ATTRIBUTE`), in the clear, stored when the vault is added and when it is renamed in Settings. A vault without one, such as the `password.db` of the versions with one vault, shows as "Default" |
| `start_view` | The view the list opens with after a login (`Vaults.START_VIEW_ATTRIBUTE`): `entries` or `codes`, in the clear. Stored when it is chosen in Settings, and with the entries by an import or a restore of a file that has it (`Vaults.storeSettings()`). Without it, or with any other value, the list opens with the entries |

Two `SQLiteOpenHelper` classes, `PasswordData` and `SystemData`, open the same
database: the current vault's with the `(Context)` constructor, or the file
they are given. Either can trigger the upgrade, so both `onUpgrade()`
methods only call `DbMigration.handleDatabaseUpgrade()`. Each table is
created on demand by its helper's `verifyTable()`.

There are two kinds of migration:

- **Schema migrations** by database version, in
  `DbMigration.handleDatabaseUpgrade()`:
  - 1 → 2 adds `note` and `url`,
  - 2 → 3 adds `email`, `totp` and `date` (only if the `data` table exists
    yet),
  - 3 → 4 adds `pinned`, and
  - 4 → 5 adds `tags`, both in the same way.

  Old entries get `NULL` for the new columns; for `pinned` and `tags` only
  until the next login, see below.
- **Data migrations** by data version, in
  `DbMigration.postLoginMigration()`, run after the login because they need
  the key. `data_version` is only updated when they succeed.
  - 1 (Passdroid 0.9, AES-ECB) → 3,
  - 2 (Passdroid 0.95 to 1.x, AES-CBC with a zero IV) → 3: AES-CBC with a
    random IV, used since Passdroid 2.0.

  Before the login, `DbMigration.preLoginMigration()` stores the data
  version: 3 in a new database, or the one that the stored app version
  implies (`getLegacyDataVersion()`: up to 0.9 is 1, below 2.0 is 2, else 3).
  An app version it can't parse counts as 3, since converting current
  entries would destroy them. No database of the Passdroid++ application id
  has an app version before 2.3, so in practice no conversion runs.

  The PBKDF2 upgrade of a legacy key is not one of these; it is decided by
  the record format.

At every login, once the entries are in the current data version (after a
conversion, or with none to do, the usual case), `postLoginMigration()` also
fills the **empty pins and tags** (`fillEmptyValues()`): it writes the
encrypted "not pinned" value (`PasswordEntry.encryptPinned()`) into every
row whose `pinned` is `NULL`, i.e. written before the upgrade to schema 4
and not since, and the encrypted value of no tags (`encryptNoTags()`) into
every row whose `tags` is `NULL`, i.e. written before the upgrade to schema
5 and not since. Each value has its own random IV, and is only written where
the column still is `NULL`. The two columns are filled apart, since a
database that had schema 4 has the pins already. Every row written since
has both (see [Entry encryption](#entry-encryption)), so afterwards a copy
of the database can't tell the rows apart. A database without such rows
costs two queries. A failure (no key, a value that can't be encrypted, an
`SQLException` such as a full storage) is logged and leaves the rest for the
next login: it never stops the login, and `NULL` reads as not pinned and as
no tags. The fill runs before the upgrade of a legacy key, whose
`changeKey()` writes every entry's pin and tags again, with the new key.

### Vaults

A vault is a database of its own, with its master key record, its entries
and its attributes, so the login, the master password change, the upgrade
of a legacy key, the migrations, the export and the import each work on one
vault and don't know of the others. `db/Vaults`:

- **Which files are vaults**: `password.db` (id `default`) and
  `vault-<id>.db`, whose id is 64 random bits in hex, that have a `key`
  record. `list()` finds them with `Context.databaseList()` and reads their
  `key` record and name with the database opened directly, so that it is
  neither created nor upgraded, and sorts them by name, ignoring case
  without a locale. Other files, such as journals, and databases without a
  record, such as the empty `password.db` that the first start creates
  before the setup, aren't vaults.
- **The current vault** is the one that the `(Context)` constructors of the
  helpers open, and with them everything that reads or writes the
  database, except adding a vault, from the login screen or from Settings
  (`create()`), and the copy of an entry into another vault
  (`addEntry()`), which write into a vault that isn't the current one (see
  below). Its id is the `current_vault` setting (see
  [Settings, theme and fonts](#settings-theme-and-fonts)), kept there
  rather than in `Session`, so that it is the same after Android restarts
  the process for the activity on top, which doesn't go through
  `MainActivity`. The user chooses it on the login screen, or with a vault's
  shortcut on the home screen. It changes only while the user is logged out,
  since the session and the loaded entries are those of one vault.
- If the current vault's file is gone, `getCurrentId()` makes another one
  current first (`checkCurrent()`): the first vault, or with none the
  default vault, whose database a setup creates. An id that isn't one, e.g.
  a setting changed by hand, counts as the default vault.
- **Adding a vault**: `create()` creates `vault-<id>.db`, with a new random
  id, and stores its name, if a backup is restored into it the backup's
  entries, encrypted with its key beforehand, and vault settings, and its
  master key record, see [Choosing and adding a
  vault](#choosing-and-adding-a-vault). It doesn't make the vault current:
  adding one on the login screen does that afterwards, while logged out, and
  adding one in Settings leaves the current vault as it is. The setup on the
  welcome screen, without a vault, sets up the default vault.
- **Renaming and deleting**: `rename()` stores the name and renames the
  vault's shortcut on the home screen, and `delete()` deletes the database
  and the vault's Keystore key and disables the shortcut, see
  [Renaming and deleting a vault](#renaming-and-deleting-a-vault).
- **A vault's settings**: the start view, the view the list opens with
  (`getStartView()`, `setStartView()`). `getSettings()` gives the settings
  an export of the vault carries, and `storeSettings()` writes those of a
  file into a database the caller has open, inside its transaction: only
  the known ones with allowed values (`validSettings()`), never another
  attribute, such as the key record. `describeChanges()` describes what a
  file's settings would change, the ones `changes()` gives, without writing
  anything: for an import in the settings `getSettings()` read, and for a
  restore in those of a new vault (`newSettings()`), which has the entries
  as its start view.
- **Writing into another vault**: `addEntry()` inserts an entry encrypted
  with the key of a vault that isn't the current one, for a copy or a move
  (see [Copying and moving an entry](#copying-and-moving-an-entry)). It
  prepares that vault's database as choosing it on the login screen does
  (`verifyTable()`, `preLoginMigration()`), creates its `data` table if it
  has none yet (`PasswordData.verifyTable()`), and writes with
  `PasswordData.insert()`. It refuses, writing nothing, a vault whose data
  version isn't `DbMigration.DATA_VERSION`: the conversion its next login
  runs on its older entries would destroy one in the current format. In
  practice no vault has an older one, see [Database](#database).

## Entry encryption

Each field is encrypted separately (`PasswordEntry.encrypt()`):

```
base64( IV (16 random bytes) || AES-256-CBC-PKCS7(key, IV, UTF-8 value) )
```

- `"AES/CBC/PKCS5Padding"` from the default provider. For AES this is the
  same PKCS #7 padding as the BouncyCastle `"PKCS7Padding"` that wrote older
  entries; the tests decrypt data written by BouncyCastle and vice versa.
- `NULL` (a field the entry never had) and an empty string are different:
  `null` stays `null`, `""` is encrypted. Only the pin and the tags are
  always written.
- The pin (`pinned`) is the value `1` or `0`, encrypted like the others.
  `encryptAll()` always writes one, whatever the entry, so a copy of the
  database can't tell pinned from unpinned entries by `NULL` or by length.
  An entry is pinned (`isPinned()`) if the decrypted value is `1`; `NULL`,
  which the rows written before the upgrade to schema 4 have until a login
  fills them (see [Database](#database)), and a value that doesn't decrypt,
  read as not pinned. After `encryptAll()`, `isEncrypted()` requires the
  pin like any field with a value. `encryptPinned()` gives the value to
  write to the column alone, for a pin or an unpin and for the fill.
- The tags (`tags`) are always written too, `""` for an entry without any,
  also if they were `null`, and `isEncrypted()` requires them. So a copy of
  the database can't tell by `NULL` the rows written before the upgrade to
  schema 5, which a login fills with that value (`encryptNoTags()`), from
  those written since.
- Not authenticated: someone who can write the database could swap or
  corrupt values. See [Decisions](#decisions).
- Legacy formats, only read for the migrations above: AES-ECB, and CBC with
  a zero IV; both with 2 random bytes in front of the value.

The encrypted values of an entry may have **at most 2,000,000 characters**
together (`PasswordEntry.MAX_ENCRYPTED_LENGTH`), about 1.5 MB of UTF-8 text.
Android reads a row through a `CursorWindow` of 2 MB (2,097,152 bytes, the
default of every version), which the row has to itself if it needs it. A
larger row throws when it is loaded: from Android 9 on a
`SQLiteBlobTooBigException`, before that an `IllegalStateException`, which
isn't an `SQLException`. The vault could then no longer be opened, since the
entries are loaded after every login. The other 5% of the window are for the
pin, the window's own data and later columns: up to 2,096,939 characters in
all columns together fit.

`isTooLarge()` tells whether an entry is over the limit from its decrypted
values, before anything is encrypted, since the length of an encrypted value
follows from that of its text (`encryptedLength()`). Whatever stores new text
checks it: the import of a file (see [Importing](#importing)), `PasswordModel`
(see [Loading entries](#loading-entries)), `toEncrypted()` (see below), and
the add and edit screens with their draft (see [Screens and data
flow](#screens-and-data-flow)). What encrypts loaded entries again, a copy to
another vault or a master password change, doesn't: they get no longer than
the 5% allow.

Two methods give an entry encrypted for a vault that isn't the current one,
as a new entry without an id that holds only the encrypted values:

- `encryptedCopy()` makes it of an entry encrypted with the session key, for
  a copy or a move (see [Copying and moving an
  entry](#copying-and-moving-an-entry)), or none of a damaged one (see
  below).
- `toEncrypted()` makes it of a decrypted entry of a backup, for a vault
  that is added with it (see [Restoring a backup](#restoring-a-backup)), or
  none of one that is too large.

Neither gives one if a value can't be encrypted, and both leave the entry as
it is. So when a rotation drops the result of a key derivation that still
runs and the user starts another, the two never write their values into the
same object.

`decrypt()` returns `null` when a value can't be decrypted: with the wrong
key, or when the stored value is damaged, since one changed byte usually
fails the padding check. An entry with such a field, a damaged pin too, is
**damaged**.

- `isDecrypted()` tells whether every stored field of a decrypted copy has
  a value. `DbMigration.changeKey()` uses it to refuse re-encrypting a
  database with the wrong key, or with a damaged entry,
  `encryptedCopy()`, the copy of an entry encrypted with another vault's
  key, to refuse a damaged entry, `PasswordModel.findNew()` not to take a
  damaged entry for an equal one, and `TotpMerge` not to change one.
- `canDecrypt()` checks every stored field of an entry without creating a
  string of any value: it decrypts into byte arrays and wipes them. The
  entry screen uses it to find a damaged entry, so that finding one
  creates no string of the password or the 2FA secret.
- `hasTotp()`, `hasNote()`, `hasUrl()` and `hasDate()` tell the same way
  whether a field has a value that isn't empty or only spaces; null and a
  field that can't be decrypted have none. The check is on the UTF-8
  bytes: the characters that `String.trim()` removes, up to U+0020, are
  exactly the bytes up to 0x20. `passwordMac()` gives a MAC of the
  password, computed from its wiped bytes, or null without a value; the
  caller wipes the MAC. The statistics screen uses them.

## Loading entries

`PasswordModel` is a process-wide singleton over the `data` table of the
current vault (see [Vaults](#vaults)). `getInstance()` makes a new one when
the current vault has changed since the last one was made.

- `getPasswords()` loads all rows on first use and decrypts **only the list
  fields**: system, username, email, tags and the pin
  (`decryptListFields()`). Every row is loaded, also a damaged one, and the
  entries are sorted with `PasswordEntry.LIST_ORDER`: the pinned entries
  first, then the others; in each group those whose system didn't decrypt
  first, then by system and by username, ignoring case. Case is ignored
  without a locale (`String.CASE_INSENSITIVE_ORDER`), so the order is the
  same in every language, e.g. Turkish, and consistent; the search
  lower-cases with `Locale.ROOT` for the same reason.
- An entry whose system didn't decrypt is shown as "(can't decrypt)"
  (`Utils.systemName()`) in the list and on the 2FA codes screen. On the
  entry screen a damaged entry shows what did decrypt below a notice, and
  has no Edit, since saving would replace the damaged values with empty
  ones; it can be deleted.
- The password, 2FA secret, note, URL and date stay encrypted in the
  `PasswordEntry` objects. Screens decrypt them when needed with
  `decryptPassword()` etc. and don't keep the result, except the screen that
  shows them.
- `getById()` finds an entry by its database id. `getDecryptedPasswords()`
  returns fully decrypted copies, for an export and for `addPasswords()`,
  `planTotpMerge()` and `mergeTotp()`, which the caller drops afterwards.
- `setPasswords()` replaces **all** rows in one transaction, for an import of
  an export of Passdroid++ or Passdroid, and for a restore on the welcome
  screen. A restore into an added vault never uses it, since it writes into
  the current vault: `Vaults.create()` stores those entries. In the same
  transaction it stores the vault's settings of the file it is given
  (`Vaults.storeSettings()`), none for a file without them or when the user
  chose to keep the vault's, so an import never stores them without the
  entries. It encrypts the entries with the session key, and fails if the user
  has been logged out.
- `addPasswords()` **adds** entries in one transaction, for an import of
  another password manager's export, except those the vault already has, and
  returns how many it added. `findNew()` tells them: the vault has an entry
  if one of its own has the same system, email, username, password, URL,
  2FA secret and note, `null` being the same as empty. The pin, the tags and
  the date aren't compared, since the user may change them after an import,
  and a damaged entry never counts as equal. So importing a file again adds
  nothing, and an entry that differs in any value is added rather than
  dropped. Only the entries from before the import count: two equal ones in
  one file are both added.
- `mergeTotp()` brings the 2FA secrets of an authenticator app's export into
  the vault, and `planTotpMerge()` tells beforehand what it would change
  (`TotpMerge`). Most belong to accounts the vault has already, with their
  password, so unlike `addPasswords()` it also changes entries. It tells for
  each secret, given as an entry with its system, account and note:
  - it is **left out** if any entry of the vault has it, whatever the entry
    is called: the same key, algorithm, digits and period
    (`Totp.equals()`), as the key or as a URI. So a second import changes
    nothing, and a secret that is twice in an export comes in once;
  - it goes **to the entry** with the same system and account if there is
    exactly one and its 2FA secret is empty. The account is the username or
    the email, and case (`Locale.ROOT`) and the spaces around the values
    don't count. A secret without an account only goes to an entry with
    neither. The entry gets the note too, below its own unless that contains
    it, since notes hold recovery codes. Its other fields stay as they are;
  - otherwise, with no such entry, several, or one with another secret, it
    becomes a **new entry**. A secret is never replaced.

  A damaged entry never gets a secret, but one it has that did decrypt is in
  the vault. The changed entries are encrypted again and written by their id
  in one transaction with the new ones; an update that doesn't change
  exactly one row rolls back everything.
- `setPasswords()`, `addPasswords()` and `mergeTotp()` store nothing if one
  of the entries is too large to be loaded again (`isTooLarge()`, see [Entry
  encryption](#entry-encryption)). The import has refused a file with such
  an entry before, but `mergeTotp()` can still make one, since it joins the
  notes of two.
- `clear()` drops everything, the model itself too, since it reads one
  vault's database and the next login may be into another; `Session` calls
  it at every logout.
- Listeners (`PasswordModelListener`, i.e. the list screen) are notified
  when the entries change. The list removes itself in `onDestroy()`, since
  the model outlives it, from the model it registered with: after a logout
  `getInstance()` would make a new one.

Screens that change entries write to the database directly and, once the
write succeeded, set `Session.setNeedReload(true)`, which makes the list
reload in `onResume()`.

## Screens and data flow

Screens pass **only the entry id** in intents (`ShowActivity.EXTRA_ID`,
`EditActivity.EXTRA_ID`) and look the entry up in `PasswordModel`, so no
decrypted values go through the system in intents. Two intents carry a
secret that isn't stored yet: the generated password to
`DisplayPasswordActivity`, and the text of a scanned QR code from
`ScanActivity`, which holds several secrets if it is an export QR code of
Google Authenticator. The password for an encrypted import is handed back to
`FileImportActivity` inside the process instead, like the generated password
to the add and edit screens: `ImportPasswordActivity.takePassword()` returns
it once and forgets it. The result of the autofill picker carries a secret
by design: the login and password of the entry the user picked, in a
`Dataset`, to the system, which fills them into the other app, see
[Autofill](#autofill).

- **`PasswordListActivity`**: two views of the vault in `password.xml`,
  the entries and their 2FA codes (see
  [2FA codes screen](#2fa-codes-screen)), of which it shows one
  (`codesShown`, kept across a rotation). It opens with the vault's start
  view (`Vaults.getStartView()`), so a login and a restore show the
  entries or the codes as the vault has it, and Back returns to that view
  from the other one. The action bar is the same in
  both, except for its subtitle (see below): the app's name, the search, the
  menu, and an item that switches to the other view (`OPTION_MENU_VIEW`),
  with the clock icon (`ic_menu_totp.xml`) in the entries and the list icon
  (`ic_menu_entries.xml`) in the codes. `updateViewMenuItem()` sets them on
  the item, since `invalidateOptionsMenu()` would make the search's action
  view again and close it. `PasswordAdapter` filters by
  `PasswordEntry.matchesSearch()`, a lowercase substring of the system,
  username, email or tags, and keeps the order of the model, so a pinned match
  comes before the others. The search filters both views, and its text
  stays across a switch. A pinned entry has a pin
  icon at the end of its row (`password_row.xml`). The search field is an action
  view in the action bar (`collapsable_search.xml`). The action bar measures
  action views as `wrap_content`, so its root, `FullWidthLayout`, takes the
  whole width it is offered. A long press asks whether to copy the password,
  which is decrypted only on "Yes". The entry is taken from the adapter, not
  the model, so the right one is used while the list is filtered. With more
  than one vault, the action bar has the vault's name as its subtitle, in
  the codes followed by "(2FA codes)". With one vault the entries have none,
  and the codes have "2FA codes". `Utils.showVaultName()` sets it, also in
  the autofill picker, which has the one of the entries. It is updated on a
  switch between the views and whenever the list reloads: in `onResume()`
  with `needReload`, and when the model has loaded the entries again, e.g.
  for an export.
  After a login it shows, one after the other: the result of a restore into
  the vault, which the setup screen made before it opened the list (see
  [Restoring a backup](#restoring-a-backup)); if
  there is a draft of unsaved changes (see below), "You have an unsaved
  entry from <time> (<system>). Continue editing it?"; and the reminder
  about a short master password, unless it was turned off (see
  [Master key](#master-key)). A rotation closes them without dismissing
  them, so the list keeps in its saved state which are still to come or
  unanswered, and shows them again; only the note that a draft could not
  be restored isn't, since that draft is deleted when the note is shown. It
  offers a draft whenever one exists: a list only finds one until the offer
  is answered, since an editor deletes the draft it stored once it is back
  in front. The offer can't be dismissed without an answer. Continue opens the
  edit screen of the draft's entry with `EXTRA_DRAFT`, or the add screen if the
  draft is of a new entry or its entry is gone; Discard deletes it. A draft
  that doesn't decrypt, e.g. one stored with a legacy key that the login has
  replaced, is deleted, and the list says it could not be restored.
- **`StatisticsActivity`**, opened from the list menu: in `onResume()`, so
  the numbers are current after a change, it counts the entries of
  `getPasswords()` with `Statistics.count()` and the session key; only the
  numbers are kept. The email, username, tags and pin are the decrypted list
  fields. The password, 2FA secret, note, URL and date are checked without
  creating a string of any of them (see [Entry encryption](#entry-encryption)),
  and passwords are compared by their HMAC-SHA256 with a random key made
  for each count. It shows the numbers as label and value rows
  (`statistics_row.xml`) in a panel: all entries; the entries with each
  field, where a value that is empty or only spaces doesn't count, nor does
  a field that didn't decrypt; the different emails, ignoring case and the
  spaces around them, usernames, ignoring only the spaces, and tags, each
  tag of an entry on its own (`Tags.split()`), ignoring case; the passwords
  used by more than one entry, compared exactly, with the number of entries
  using them; and the pinned entries. Without entries it shows only the
  Entries row, 0.
- **`ShowActivity`**: decrypts the note, URL and date for display, and the
  2FA secret once into a `Totp` generator for the live code, refreshed every
  second. The password and the 2FA secret are shown with `PasswordToggle` in
  its "source" mode: hidden as `********` (so the length doesn't show), and
  decrypted from the session key only while visible or when copied. Taps on
  the system, email and username copy them as plain text; the note is copied
  like a secret, since notes often hold recovery codes or PINs, but without
  asking; the password and the secret ask first. With `tap_to_copy` off, a long press does all of
  this instead of a tap (`setupClipboardActions()`, read when the entry is
  opened). The 2FA codes screen and the generator copy with a tap either
  way. The overflow menu has "Pin to top", or "Unpin" for a pinned entry
  (`togglePinned()`), which both lists reach: a tap in the entry list, a long
  press on the 2FA codes screen. It writes the pin column and nothing else
  (`PasswordData.setPinned()` with `PasswordEntry.encryptPinned()`), also
  for a damaged entry, where it repairs a damaged pin and touches nothing
  else. Once exactly one row was written, it sets `needReload`, loads the
  entry again, which updates the entry list through its listener, and shows
  a toast; the 2FA codes screen loads the entries in `onResume()`. Below
  it, with more than one vault and for an entry that isn't damaged, "Copy
  to vault…" and "Move to vault…" copy or move the entry to another vault,
  see [Copying and moving an entry](#copying-and-moving-an-entry).
- **`EditActivity`**: works on a fully decrypted copy (`decryptedCopy()`),
  encrypts all fields again on save and updates the row. The system name is
  required, as on `AddActivity`. The editors don't edit the pin, so
  `updatePassword()` takes it from the stored entry
  (`PasswordModel.getById()`) before it encrypts the entry it built from the
  fields.
- **`AddActivity`**: inserts a new row. The date defaults to the current
  time.
- **Tags** are typed in one text field of the add and edit screens, between
  the date and the note, separated by commas, so a tag can't contain one.
  On save, `Tags.normalize()` trims each tag, drops empty ones and those
  that repeat an earlier one, ignoring case without a locale
  (`Locale.ROOT`), and joins the others with a comma and a space:
  `" Work, bank,,work "` is stored as `"Work, bank"`. Until then the field
  keeps the text as typed, so the unsaved changes and a draft have that.
  The entry screen shows the tags in a row between the date and the note,
  which wraps, copies nothing and is hidden without tags. The lists don't
  show them, but the search matches them: `bank` finds the entries tagged
  `bank`, and also those tagged `banking`.
- **Unsaved changes** on the add and edit screens: the values that differ
  from those the screen opened with (`initialValues`, kept across a
  rotation; `EntryDraft.differ()`). Back with changes asks "Discard your
  changes?", with Discard and Keep editing. They are kept as a **draft**
  (`EntryDraft`), encrypted with the session key like an entry, in the
  `entry_draft` attribute:
  - at a logout, from a logout listener of the screen, whatever the reason
    for the logout, unless the screen is finishing after a save or Discard.
    The screen then empties its fields, and is finished as any screen after
    a logout;
  - when the screen stops without finishing or rotating, e.g. for the
    generator or another app, since Android may kill the process in the
    background without a logout. `onResume()` deletes it again if it is
    still the same login, since the screen still has the changes.

  In a later login the screen finishes instead, and neither deletes nor
  replaces a draft, its own or that of the vault logged into now. Recreated
  by Android, it finishes in `onCreate()` already, before it registers its
  logout listener. It first runs `Session.logoutIfDue()` there, so that it
  also finishes if the logout of its own login is due when the user comes
  back. Left to `onResume()`, a due logout would have the listener store the
  fields that Android restored, those without the password, 2FA secret and
  note, over the full draft from when the screen stopped, or in the vault
  logged into since. After a rotation, which keeps every field
  (`getLastNonConfigurationInstance()`), a due logout is left to
  `onResume()`, and the listener stores them: a screen that was only paused,
  e.g. in split screen before Android 10, has no draft yet.

  A save and Discard delete it, as does Discard in the list's offer after
  the next login. With `EXTRA_DRAFT`, the screen fills its
  fields from the draft once it is set up, so they count as changes; the
  edit screen only from a draft of its entry.

  Values too large to be loaded again (`isTooLarge()`) aren't stored as a
  draft, so a logout loses them. A draft is one value in a row of the
  `system` table, which has to fit into the same window as an entry (see
  [Entry encryption](#entry-encryption)), and the list loads it after every
  login: from Android 9 on it would drop one it can't load, but before that
  it would crash each time.
- A save on the add and edit screens counts only with the session key, an
  entry that isn't too large to be loaded again
  (`PasswordEntry.isTooLarge()`), every field encrypted (`isEncrypted()`) and
  exactly one row written; a delete on the entry screen only if exactly one
  row was deleted, a pin or unpin only if exactly one row was written, and a copy
  to another vault only with every field decrypted and encrypted again
  with that vault's key (`isDecrypted()`, `isEncrypted()`) and the row
  inserted there. Otherwise the add and edit screens stay open with what
  was typed and say why the entry wasn't saved, e.g. "the storage is full"
  (`Utils.describeWriteError()`), and the entry screen says why it wasn't
  deleted, pinned, copied or moved. The list reloads only after a success. An import and a master
  password change check `isEncrypted()` too, inside their transaction, so a
  failure rolls back. An import also checks `isTooLarge()` there.
- `DateField` stores dates as local time without a time zone,
  `yyyy-MM-ddTHH:mm`, so they show the same time after the time zone changes,
  and formats them in the device's format, or as `yyyy-MM-dd HH:mm` with the
  date format setting (`format()`, which all dates are shown through). A
  date without a time is stored as `yyyy-MM-dd` and shown as the date alone;
  not as 00:00, which is a time that can be picked. Picking a date opens the
  time picker, whose "No time" stores the date alone, and whose Cancel keeps
  the time the date had, or none. An older version shows a date without a
  time as the stored text.

## Clipboard

- **Secrets** (passwords, 2FA codes and secrets, notes) go through
  `Utils.copyPasswordToClipboard()`:
  - the clip gets the label `"password"` (`ClipboardClearReceiver.LABEL`)
    and the `android.content.extra.IS_SENSITIVE` extra, which hides it in
    the clipboard preview of Android 13 and later;
  - `Session.setPasswordInClipboard(true)` is set;
  - `ClipboardClearReceiver.schedule()` sets an inexact 45 second
    `ELAPSED_REALTIME` alarm with an immutable `PendingIntent` to the
    manifest receiver (not exported), so it fires even if the process was
    frozen or killed.
- **Other values** (system, username, email) go through
  `Utils.copyToClipboard()` with the label `"text"`, and cancel a pending
  clear: the user has copied something else.
- `ClipboardClearReceiver.clear()` runs from the alarm and from the screen
  off listener:
  1. cancels the alarm and resets the flag;
  2. stops if "Auto clear clipboard" is off;
  3. reads the clip description. If it can be read and its label isn't
     `"password"`, the clipboard now holds something else (the standard copy
     of other apps has no label), and it is left alone. Since Android 10 the
     description can't be read in the background; it is then `null` and the
     clipboard is cleared anyway;
  4. clears with `clearPrimaryClip()` (Android 9 and later) or an empty
     clip.

## Fingerprint unlock

`BiometricUnlock`, Android 9 and later. It is turned on for each vault on
its own, and works on the current vault (see [Vaults](#vaults)), or on the
vault it is given: `isEnabled()`, `unlock()` and `disable()` have an
overload with the vault's id, which the entry screen uses to unlock
another vault for a copy or a move (see
[Copying and moving an entry](#copying-and-moving-an-entry)).

- **Keystore key**: AES-256-GCM, one per vault, in the `AndroidKeyStore`,
  with `setUserAuthenticationRequired(true)` and
  `setInvalidatedByBiometricEnrollment(true)`; on Android 11 and later
  `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)`, i.e. every use
  needs a strong biometric. Its alias (`Vaults.keystoreAlias()`) is
  `passdroid_biometric_unlock` for the vault in `password.db`, the alias of
  the versions with one vault, so that fingerprint unlock goes on working
  after an update, and `passdroid_biometric_unlock_<id>` for the others. So
  turning it on or off in one vault, or a master password change there,
  leaves the other vaults' as they are.
- **Turning it on** (`SettingsActivity` → `enable()`): a new Keystore key, a
  cipher in encrypt mode, and a `BiometricPrompt` with that cipher as
  `CryptoObject`. After authentication the master key is encrypted and
  stored as the `biometric_key` attribute:
  `base64(GCM IV) + "$" + base64(ciphertext with tag)`, in the vault that
  was current when the prompt opened. The prompt works on a copy of the
  session key, so a logout while the prompt is open can't store a zeroed
  key. The copy is wiped when the prompt ends.
- **Unlocking** (`LoginActivity` → `unlock()`): the cipher is initialized
  with the stored IV, the prompt authenticates it, and the decrypted key is
  checked against the master key record (`MasterKey.verifyKey()`) before the
  login. A legacy record is never used with fingerprint unlock. The login
  screen ignores the key, and wipes it, if another vault has been chosen
  since the prompt opened. The entry screen unlocks another vault the same
  way, with that vault's name in the prompt's title, checks the key
  against that vault's record, and wipes it after the write.
- **Invalidation**: when a fingerprint is added, the Keystore keys of all
  vaults become unusable (`KeyPermanentlyInvalidatedException`); a missing
  key (e.g. the data was copied to another device) is treated the same.
  Fingerprint unlock is then turned off for the vault being unlocked, and
  the user is told to log in with the password.
- **Availability**: Android 11 and later check
  `canAuthenticate(BIOMETRIC_STRONG)`, Android 10 `canAuthenticate()`, and
  Android 9 only whether the device has a fingerprint sensor (key generation
  then fails if no fingerprint is enrolled).
- The setting is a `CheckBoxPreference` that isn't persisted: the state is
  whether `biometric_key` exists.

## Autofill

`PassdroidAutofillService` (Android 8.0 and later) fills logins into the
login fields of other apps and browsers, once the user has chosen
Passdroid++ as the autofill service, see [Turning it on](#turning-it-on). It
never holds the key and never answers with data: each request with login
fields gets one suggestion, the app icon and "Passdroid++", which needs
authentication and has no values. Tapping it opens Passdroid++'s own screens
in the other app's task, and only the entry the user then taps is decrypted
and returned to the system, which fills it. Nothing about the entries leaves
the app before the tap: no names in the dropdown, no other entries'
passwords in the system process.

### The request

- `onFillRequest()` reads the view structure of the last `FillContext`. It
  answers with no response (`null`) for Passdroid++'s own package, and when
  no login field is found. Any `RuntimeException` gives no response too, and
  nothing about the request is logged, since `Utils.debug()` logs in release
  builds too.
- `AutofillStructure.read()` walks the structure of every window into a list
  of `FieldClassifier.Field`s: the `AutofillId` (kept as an `Object`), the
  autofill hints, the input type, the HTML tag and its `type`,
  `autocomplete`, `id` and `name` attributes (`getHtmlInfo()`), the id
  entry, the hint text, and the web domain of the node or its nearest
  ancestor. It keeps only visible text fields (`AUTOFILL_TYPE_TEXT`); the
  children of a hidden view are hidden too.
- `FieldClassifier.classify()`, plain Java so the unit tests cover it, finds
  the login fields, `LoginFields`, or none:
  - **Password**: the first field with the hint `password`, an input type
    with a password variation (text: password, visible password, web
    password; number: password), or HTML `type=password`. Not a field for a
    new password, with the hint `newPassword` or
    `autocomplete=new-password`, so sign-up and change-password forms keep
    the current password out of the new one.
  - **Login**: a field that says it takes the login, by the hint `username`
    or `emailAddress`, the `autocomplete` token `username` or `email`, an
    email input type or HTML `type=email`, or one that looks like it:
    - With a password field, the nearest field before it that says so, so
      that e.g. the email field of a newsletter above the login form doesn't
      get the login. Else the last plain text field before the password: on
      a web page an input of type text, email or tel, or without a type,
      elsewhere a text field or one without an input type. Else the first
      field after the password that says so.
    - Without a password field, the first field that says so.
    - Else a field whose id entry (or else its HTML `id` or `name`) or hint
      contains `user`, `login` or `mail`.
    - Never a search box: HTML `type=search`, or `search` at the start of a
      word of the id entry or the hint, i.e. at its start, after a character
      that isn't a letter, or as a capital after a small letter
      (`searchQuery`, `site_search`, `siteSearch`, not `researcher_id`). The
      hint `username` or `emailAddress`, or the `autocomplete` token
      `username` or `email`, outweighs the word, since those are there for
      autofill; an email input type doesn't, since a search for an email can
      have one too.
  - Either field alone counts, since a login split over two pages, e.g.
    Google's, asks for the login first. A lone search box matches nothing.
  - An email field, one whose hint, `autocomplete` or type says so, or with
    `mail` in its id entry or hint, gets the entry's email, else its
    username; any other login field the username, else the email
    (`loginValue()`).
  - The web domain is the password field's, else the login field's. Fields
    on two different sites, e.g. a password in a frame of another site, fill
    only the password.
- **The response** is one `Dataset`, with the presentation
  `res/layout/autofill_item.xml` (the small app icon and "Passdroid++"),
  `setValue(id, null)` for each login field, and
  `setAuthentication()` with the `IntentSender` of
  `PendingIntent.getActivity(…, FLAG_CANCEL_CURRENT | FLAG_IMMUTABLE)` for
  `AutofillActivity`, with the request id as request code. Everything the
  screens need is in that intent's extras: the fields' `AutofillId`s,
  whether the login field takes an email, the package of the app that asks,
  the web domain and whether it is trusted. So the system has nothing to
  fill in, and the `PendingIntent` is immutable like the app's others; the
  result comes back through the result of the activity that asked, which
  needs no fill-in.
- **The presentation** is a `RemoteViews`, which the system inflates in its
  dropdown with its own theme and width, so it uses only what `RemoteViews`
  allows and sets what it needs itself. The system measures the row up to
  the dropdown's maximum width, but the app that asks places the window,
  and on a Samsung phone a browser showed the same row at full width on one
  page and narrower on another. Some dropdowns, e.g. Samsung's, also cut
  off a second line and stay light in the dark theme. So it is one
  `TextView` with the icon as a compound drawable and only the app's name
  (`app_name`), which fits a narrow dropdown whole, on one line at 16sp,
  ellipsized, with its own background and text color, the panel colors.
  The system takes them from Passdroid++'s resources with its own
  configuration: the `values-night` ones with the system dark theme,
  whatever the Theme setting says.
- No response has a `SaveInfo`, so the service never saves a login, and
  `onSaveRequest()`, which isn't called, fails. No request from another app
  makes Passdroid++ write. Only the user's own login for a fill writes, as
  every login does: it stores the reminder setting about a short master
  password again, see [The screens](#the-screens).

### Who asks

- **The app** is the package of `AssistStructure.getActivityComponent()`.
  The system checks it against the app that asks
  (`AutofillManagerServiceImpl.assertCallerLocked()` in AOSP), so an app
  can't pose as another, in the header or in the confirmation.
- **Trusted browsers**, `TrustedBrowsers`: Chrome, Firefox, Firefox Focus,
  Brave, Edge, Samsung Internet, Vivaldi and DuckDuckGo, each by its package
  name and the SHA-256 fingerprint of its release signing certificate,
  copied from Google's list of privileged browsers for passkeys (the URL is
  in the class), without its `userdebug` entries. `isTrusted()` needs the
  package in the table and its certificate: `hasSigningCertificate(…,
  CERT_INPUT_SHA256)` on Android 9 and later, which also knows a rotated
  key, and on 8.x the SHA-256 of the single signature `GET_SIGNATURES`
  gives. Only the web domain these report is trusted: the entries whose URL
  matches it are listed first and fill without a confirmation.
- **Any other app**: its web domain isn't trusted. A WebView's host app
  reads what is filled into it ("AutoSpill", Black Hat Europe 2023), and an
  app can claim any domain. No entry matches there: the user picks one from
  the list or the search and confirms each fill.
- No Digital Asset Links: checking them means fetching `assetlinks.json`
  from the site, and the app has no internet access.
- **Package visibility**: on Android 11 and later the app only sees the apps
  the `<queries>` of the manifest declare: a `<package>` for each trusted
  browser, so that its certificate can be checked, and an `<intent>` for
  `MAIN`/`LAUNCHER`, so that every app with a launcher icon is visible and
  the picker names it by its label. That is narrower than
  `QUERY_ALL_PACKAGES`, and it isn't a permission. An app without a launcher
  icon is named by its package. A browser that Android hides all the same
  counts as an app.

### The screens

- **`AutofillActivity`**, a translucent trampoline with `FLAG_SECURE` and no
  layout, which the system starts in the task of the app that asks. It first
  runs `Session.clearTimeoutTimer()`, so a session whose logout is due ends
  before the check, and its open screens, in the app's own task, close.
  Logged in, it starts the picker for a result, which fills from the vault
  the user is logged into. Logged out, it does what `MainActivity` does
  before the login screen (`Vaults.checkCurrent()`, `verifyTable()`,
  `DbMigration.preLoginMigration()`), says to set up Passdroid++ first if
  there is no vault, and otherwise starts `LoginActivity` with
  `EXTRA_FOR_RESULT` for a result, then the picker. It passes the picker's
  result on with `setResult()` and finishes; a cancel at either step
  finishes it with `RESULT_CANCELED`, which fills nothing. It starts nothing
  again after a recreation (`savedInstanceState != null`): the result of the
  screen it started still comes to it.
- **`LoginActivity` with `EXTRA_FOR_RESULT`** is the login screen as usual,
  with the password or the fingerprint, the migrations and the upgrade of a
  legacy key, so the key is in `Session`'s memory as after any login. It
  logs into the current vault, and the user can choose another one, but
  not add one (see [Choosing and adding a vault](#choosing-and-adding-a-vault)).
  `loginDone()` then finishes with `RESULT_OK` instead of starting the list.
  Back finishes with `RESULT_CANCELED`, without `setExitMain()`, and a login
  screen that finds the user logged in (`onCreate()`, `onResume()`, or when
  a login of its own ends) finishes with `RESULT_OK`. The offer of a draft
  waits until the list is opened, and the reminder about a short master
  password until a login opens it; the login screen stores the reminder
  setting again itself (`ShortPasswordReminder.renew()`), as the list does
  after the other logins.
- **`AutofillPickerActivity`** (`autofill_picker.xml`, titled "Fill with
  Passdroid++") is a screen of the session like the others, a
  `TimeoutListActivity`: `FLAG_SECURE`, the timeout receiver and the resume
  counting. Leaving it starts the usual logout timer, so with the default
  settings the key is gone 5 seconds after a fill; with "Log out on close"
  off, the next fill skips the login, as the app does. With more than one
  vault, its action bar has the vault's name as its subtitle, as the list
  of entries has (`Utils.showVaultName()`), set in `onResume()`, so that it
  follows a rename in the app's own task.
  - **The header** names the target: the web domain in a trusted browser,
    otherwise the app's label and package, or the package alone if the label
    can't be read. For fields with a web domain in an app that isn't a
    trusted browser, it also says that they are on a web page whose site
    can't be checked. The root of the layout has
    `importantForAutofill="noExcludeDescendants"`, and the search field
    `flagNoPersonalizedLearning`.
  - **The list** has the entries of `PasswordModel.getPasswords()`, shown by
    `PasswordAdapter` (with "Display username", and the pin icon). In a
    trusted browser the entries whose `decryptUrl()` matches the web domain
    (`UrlMatch`) come first, each group in the model's order, so pinned
    entries first; the URLs aren't kept. With matches the list shows only
    them, with a "Show all entries" button below it; without, all entries.
    The search filters all entries. The screen takes the entries again in
    `onResume()` if the model has loaded them again.
  - **A tap on a match fills.** Any other entry asks first, in a dialog with
    its own `FLAG_SECURE`: "Fill "GitHub" into Example (com.example.app)?
    Only fill into apps you trust." in an app, "Fill "GitHub" into
    evil.example? Its URL doesn't match this site." in a trusted browser,
    with Fill and Cancel.
  - **The result** is a `Dataset` with the `autofill_item` presentation and
    `AutofillValue.forText()` of the login (`FieldClassifier.loginValue()`)
    and of `decryptPassword()`, for the fields the form has, in
    `AutofillManager.EXTRA_AUTHENTICATION_RESULT`. The screen finishes and
    the system fills the fields. A password that doesn't decrypt (a damaged
    entry) gives a message, as does an entry with neither a username nor an
    email for a form with only a login field, and the screen stays.

### Several vaults

Autofill fills only from the vault the user is logged into: never from
another vault, such as the first one or the default one, and never from
all of them.

- **Logged out**, `AutofillActivity` starts the login screen on the
  current vault, the one chosen or added last on the login screen, or
  opened last by a vault's shortcut on the home screen, and after the
  current vault was deleted the first of the others by name, see
  [Vaults](#vaults). The user can choose another vault there, which then
  stays the current one, also for the app's own login screen, but can't
  add one, see [Choosing and adding a vault](#choosing-and-adding-a-vault).
- **Logged in**, it starts the picker straight away, with the entries of
  the vault the user is logged into. The current vault only changes while
  the user is logged out, so to fill from another vault the user logs out
  in the app first.
- **A login stored in several vaults** is offered only from the vault the
  user is logged into. There is no search across vaults: each vault has
  its own master password and key, and only one is unlocked at a time, so
  the entries of the others can't be decrypted, see [Known
  limitations](#known-limitations).

### Matching sites

`UrlMatch`, plain Java:

- `host(url)` trims the URL, prefixes `https://` when it has no scheme
  (entries often hold `github.com`; `example.com:8443` is a host and a port,
  not a scheme), and takes the host with `java.net.URI`, lowercased with
  `Locale.ROOT`, without a trailing dot or a leading `www.`; `null` if there
  is none.
- `matches(entryUrl, webDomain)` is true if the two hosts are equal, or if
  the entry's host has a dot and the domain's host ends with `.` and the
  entry's host. So `example.com` matches `login.example.com`, but not
  `evilexample.com` or `example.com.evil.net`, and a host of one label, e.g.
  `localhost`, only itself. There is no public suffix list, see [Known
  limitations](#known-limitations).

### Turning it on

The user turns it on in Settings → "Autofill service" (`autofill_service`, a
`Preference` in the App group after `add_vault` that isn't persisted), or
chooses Passdroid++ as the autofill service in Android's settings.
`SettingsActivity`:

- removes the preference from the App group (`app_group`) below Android
  8.0, which leaves "Add vault…" alone there;
- in `onResume()`, sets its summary from
  `AutofillManager.hasEnabledAutofillServices()`, i.e. whether Passdroid++
  is the autofill service now, also after a change in Android's settings, or
  says that autofill isn't available where `isAutofillSupported()` says so;
- turned off, a tap starts `Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE`
  with `package:<application id>`, Android's dialog that asks to use
  Passdroid++, for a result, after `setExtendedTimeout(true)`, with the
  timeout check in `onActivityResult()` as the pickers have it;
- turned on, a tap asks "Stop filling logins into other apps?" and calls
  `disableAutofillServices()`.

Chrome asks an autofill service only once the user has selected "Autofill
using another service" in its Settings → "Autofill and passwords" →
"Autofill settings", which needs Passdroid++ chosen as the autofill service
first and restarts Chrome. A browser that has its own password manager and
no setting to use another autofill service, e.g. Opera, asks none.
`res/xml/autofill_service.xml` is an empty `<autofill-service>`, without a
`settingsActivity`. The service is declared with `tools:targetApi="26"`, and
Android 7.x ignores it.

## Export and import

### XML

Both cleartext exports and the content of encrypted exports are this XML,
UTF-8 encoded:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<passdroid version="5" app-version="0.0.0-dev">
  <system name="GitHub">
    <email><![CDATA[alice@example.com]]></email>
    <username><![CDATA[alice]]></username>
    <password><![CDATA[s3cret]]></password>
    <totp><![CDATA[JBSWY3DPEHPK3PXP]]></totp>
    <note><![CDATA[Recovery codes in the safe]]></note>
    <url><![CDATA[https://github.com]]></url>
    <date><![CDATA[2026-10-25T14:30]]></date>
    <tags><![CDATA[Work, code]]></tags>
    <pinned><![CDATA[true]]></pinned>
  </system>
  <vault-settings>
    <setting name="start_view">codes</setting>
  </vault-settings>
  <settings>
    <setting name="clear_clipboard">true</setting>
    <setting name="close_logout">true</setting>
    <setting name="date_format">device</setting>
    <setting name="display_username">true</setting>
    <setting name="font">default</setting>
    <setting name="font_size">normal</setting>
    <setting name="logout_delay">5</setting>
    <setting name="screen_off_logout">true</setting>
    <setting name="tap_to_copy">true</setting>
    <setting name="theme">system</setting>
  </settings>
</passdroid>
```

- The system name is an attribute, XML escaped. Other values are in CDATA
  sections. A `]]>` inside a value is split across two sections
  (`]]]]><![CDATA[>`), and the importer joins them with `getTextContent()`.
- Characters XML 1.0 doesn't allow, even in CDATA (most control characters,
  lone surrogates, U+FFFE/U+FFFF), are removed
  (`FileExporter.removeInvalidChars()`).
- Fields that are `null` are left out. A file without some of the fields
  imports them as empty values. `<tags>` has the stored text, the tags
  separated by commas, and an import stores them as the editors do
  (`Tags.normalize()`). `<pinned>` is only written, as `true`, for a pinned
  entry; any other value, or none, imports as not pinned.
- `<vault-settings>` holds the settings of the vault the export was made
  of (`Vaults.getSettings()`), in the form of `<settings>`, and every
  export has it. A restore stores its known settings with allowed values
  together with the entries, and so does an import if the user ticks them
  (see [Importing](#importing)); a file without it, made before it existed
  or by the original Passdroid, keeps the vault's. It came
  without a new format version, so a file of format 4 may have it or not: a
  version that doesn't know it reads only `<system>` and `<settings>`,
  skips other elements, and imports such a file without it. None of the
  vault's other attributes (see [Database](#database)) is exported: the key
  record and the data version belong to the database, and an encrypted
  export carries its key's salt and iterations in its own header; the
  fingerprint key belongs to this phone's Keystore, as fingerprint unlock
  stays out of the app's exported settings; the reminder about a short
  master password is about the vault's master password on this phone,
  which an import doesn't change; the draft of an entry waits only for the
  next login; and the name tells the vault apart from the others on this
  phone, so an import into a vault keeps its name.
- `<settings>` holds the app's exported settings, the same in every vault,
  sorted by name, see
  [Settings, theme and fonts](#settings-theme-and-fonts). Exports of the
  original Passdroid have none, and an import of them keeps the current
  settings. An import applies them only if the user ticks them, see
  [Importing](#importing).
- The `version` attribute is the file format version,
  `FileExporter.FORMAT_VERSION` (5). `app-version` is the version name of
  the app that wrote it, for information only. Older files have an app
  version in `version` instead, which `FileImporter.getFormatVersion()` maps
  to a format:

  | Format | `version` | |
  |---|---|---|
  | 1 | `1.6` and earlier | Unescaped system names |
  | 2 | `1.7` to `2.3` | |
  | 3 | `2.4`, or `3` | CDATA values, `email`, `totp`, `date`, `<settings>` |
  | 4 | `4` | `pinned` |
  | 5 | `5` | `tags` |

  A newer format, or an app version after 2.4, is refused: an older app
  would leave out what it doesn't know. Files in format 1 go through a
  line-based pass that escapes the system names first
  (`createInputStream()`). The version is read with a regular expression
  before parsing, since those files aren't well-formed.

### Encrypted export ("sq2")

```
offset  size  content
0       3     "sq2"
3       4     PBKDF2 iteration count, big endian
7       1     salt length n
8       n     PBKDF2 salt
8+n     12    AES-GCM nonce (random)
20+n    ...   AES-256-GCM(XML), followed by the 16 byte tag
```

- The key is the database key, so the salt and iteration count of the
  master key record are written into the header. The header, the bytes
  before the nonce, is the GCM additional data, so it can't be changed
  without the import failing.
- An export is therefore tied to the master password that was current when
  it was made. After a password change, older exports still need the old
  password.

### Legacy encrypted export ("sqt")

`"sqt"` followed by AES-256-CBC with a zero IV over 2 random bytes and the
XML, with the legacy key. The original Passdroid writes these. Passdroid++
only writes one for a database whose legacy key couldn't be upgraded, and
always reads them.

### Exporting

`FileExportActivity` asks for a file with `ACTION_CREATE_DOCUMENT` (the
Storage Access Framework, no storage permission). It builds the whole file
in memory first, the XML of `PasswordModel.getDecryptedPasswords()` with
the vault's settings (`Vaults.getSettings()`) and the app's
(`SettingsBackup.get()`), encrypted or not, and only then opens the file
with mode `"wt"`, which
truncates an existing one, and writes it. So an export that fails while
decrypting or encrypting leaves the file, e.g. an earlier backup, as it
was, and says so. The Storage Access Framework can't replace a document in
one step, so a failure while writing can still leave it empty or partial;
that message says to export again. The stream is closed before success is
reported, since some document providers only store the data then.

An unencrypted export first asks for the master password
(`askMasterPassword()`), in a dialog with its own `FLAG_SECURE` and the
field of `password_dialog.xml`. `checkMasterPassword()` checks it with
`MasterKey.unlock()` against the stored record in `Utils.runWithProgress()`,
as the password change checks the old password, and wipes the derived key
at once. The right password goes on with the export, a wrong one shows a
message and asks again. The fingerprint isn't offered. An encrypted export
doesn't ask: it is encrypted with the database key, so reading it needs the
master password anyway.

Before the file picker opens, the screen checks the entries with
`PasswordEntry.canDecrypt()`. If any are damaged (see [Entry
encryption](#entry-encryption)), a dialog names up to five and asks whether
to export anyway. A field that can't be decrypted is `null` in the
decrypted copy and is left out of the file, as a field the entry doesn't
have; an entry whose system can't be decrypted is exported as "(can't
decrypt)", so its other fields come back with an import too. The success
message then counts the entries that were exported incomplete.

### Importing

`FileImportActivity`:

1. picks a file with `ACTION_OPEN_DOCUMENT` and reads it into memory, at most
   10 MB (`FileImporter.read()`). Of a ZIP file, which only other password
   managers export, it reads just the file with the entries, see [Importing
   from other password managers](#importing-from-other-password-managers). A
   KeePass database counts whole, with its attachments;
2. detects an encrypted file (`FileImporter.isEncrypted()`) by the first
   bytes (`sq2`, `sqt`), or as another app's, whose format
   `getEncryptedFormat()` then names, see [Encrypted exports of other
   apps](#encrypted-exports-of-other-apps);
3. **encrypted**: decrypts it with the current session key as soon as it is
   read (`prepareImport()`). If that key is wrong, the screen says that the
   file is encrypted with another master password, and its button, "Enter
   password", opens `ImportPasswordActivity`, which asks for the password.
   `FileImportActivity` takes it with `takePassword()` on every result of that
   screen, also when the session has ended meanwhile, and
   `parseEncryptedWithPassword()` derives the key: PBKDF2 with the salt and
   iterations from the header for `sq2`, the legacy HMAC for `sqt`.
   `FileImporterException.isWrongKey()` tells whether another password could
   help. An `sq2` file that decrypts is authenticated, so a later error, such
   as a newer format, is an error of the file and is shown as such. `sqt` is
   not authenticated, so all errors while it is parsed count as a wrong key.
   An entry that is too large (see below) never does. Another app's
   file has a password of its own, so the session key isn't tried: the screen
   names the format and says that the file is encrypted with a password, and
   `ImportPasswordActivity`, which gets the format in `EXTRA_FORMAT`, asks for
   that of the file instead of an earlier master password. A wrong password
   for a KeePass database also shows the note that one with a key file or a
   hardware key can't be imported (`FileImporter.mayNeedKeyFile()`). Once
   decrypted, it goes on as the same file in the clear, but the app doesn't
   offer to delete it;
4. **cleartext**: parsed directly (`FileImporter.parse()`). A file that
   starts with `<`, after a byte order mark and whitespace, is the XML of
   Passdroid++ or Passdroid; any other may be the export of another password
   manager or of an authenticator app, whose format `getFormat()` then names,
   see [Importing from other password
   managers](#importing-from-other-password-managers) and [Importing from
   authenticator apps](#importing-from-authenticator-apps).
   `isAuthenticatorExport()` tells the two apart;
5. shows what the file holds (`showContent()`): its name and the number of
   its entries. A file without entries can't be imported, so an import never
   empties a vault. For another password manager's export it shows the format
   too, that the entries are added to the vault's, except those it already
   has, and the number of items that can't be imported (`getSkipped()`). For
   an authenticator app's export it shows the format and what Import does
   with the 2FA secrets, from `PasswordModel.planTotpMerge()`: how many are
   added to entries of the vault, become new entries, are in the vault
   already and can't be imported, a line each, without those that are 0
   (`describeCounts()`). Neither has settings. When the vault's settings of
   the file would change any of the vault's (`Vaults.describeChanges()`), a
   check box, "Also set this vault's settings", ticked at first, lists those
   changes. Below it, when the app's settings of the file would change any of
   the current ones (`SettingsBackup.findChanges()`), another check box,
   "Also apply the app's settings", ticked at first, lists those. Each shows
   only when some of its settings would change, and lists them as the message
   after the import does. They are worked out again each time the screen
   shows the file, so a rotation shows them without saved state;
6. Import adds the entries of another password manager's export with
   `PasswordModel.addPasswords()` (`addEntries()`), and the message says how
   many were added and how many the vault had already. The 2FA secrets of an
   authenticator app's export go into the vault with
   `PasswordModel.mergeTotp()` (`mergeSecrets()`), and the message has the
   same lines as the screen had. The entries of any other file are stored
   with `PasswordModel.setPasswords()`, which **replaces all entries**
   (`replaceEntries()`), and, only if their box is ticked, the vault's
   settings of the file in one transaction; unticked, it passes none, so the
   vault keeps its own. Then it applies the app's settings of the file with
   `SettingsBackup.apply()` only if their box is ticked (`storeImport()`). A
   hidden box counts as unticked, since none of its settings would change.
   The message lists the settings that changed, or nothing if none did: the
   vault's first, from `describeChanges()`, called before the entries are
   stored with the settings it stores, so none when their box is unticked,
   then the app's (`SettingsBackup.describe()`). Each shows its title in bold
   and under it the new value and, in grey, the old one ("Log out on close",
   and under it "off" and "was on", see [Settings, theme and
   fonts](#settings-theme-and-fonts)). For a file in the clear the app then
   offers to delete it (`Utils.deleteDocument()`, which calls
   `DocumentsContract.deleteDocument()`). Once stored, the screen drops the
   file with its decrypted entries and turns Import off, since Back closes
   the message and leaves the screen open.

A rotation, and the recreation after a theme change, keep the file read
until it is imported (`onRetainNonConfigurationInstance()`), so the
password of a file decrypted with one isn't asked for again, and the saved
state keeps the ticks of the boxes. Nothing is stored before Import. A
rotation after the import reads the file again.

For XML, `FileImporter.parse()` decodes the bytes as UTF-8 itself (dropping a
byte order mark) and hands the parser a `StringReader`, so the parser can't
pick another encoding. It then rejects a document type declaration before the
root element (`hasDoctype()`): Android's parser doesn't support turning off
entity expansion, and a DTD could define entities that expand to gigabytes.
Values inside the elements may contain the same text.

A file of any format with an entry that is too large to be loaded again
(`PasswordEntry.isTooLarge()`, see [Entry encryption](#entry-encryption)) is
refused as a whole once it is parsed (`FileImporter.checkEntrySizes()`), so
before Import is offered. An import may replace all entries of the vault, so
one that was left out would be gone. The error doesn't name the entry, since
errors are logged: it says that one has more than 1.5 MB of text.

### Importing from other password managers

`ThirdPartyImporter` reads the exports of other password managers and turns
their items into decrypted entries. This is about those in the clear, and the
decrypted content of the others, see [Encrypted exports of other
apps](#encrypted-exports-of-other-apps). It tells the format by the content,
never by the file name. The file is decoded as strict UTF-8: one in another
encoding, or that isn't text, is refused, since it would import damaged
passwords. A file that starts with `-----BEGIN PGP` and isn't an encrypted
export is refused, one that starts with `{` is JSON, and the rest is CSV, read
by `CsvParser`. The JSON files of authenticator apps go the same way, see
[Importing from authenticator apps](#importing-from-authenticator-apps).

`CsvImporter` knows a format by its header: the first one in the table whose
columns in "Recognized by" the header has, in any order, without regard to
case and the spaces around them. The formats at the end have columns the
others have too. An unknown header is refused, with an error that names the
supported apps.

| Format | Recognized by | Also read | Ignored |
|---|---|---|---|
| Bitwarden CSV | `type`, `name`, `login_uri` (several URLs, separated by commas), `login_username`, `login_password`, `login_totp` | `folder`, or `collections`, separated by commas, in an organization's export; `favorite` (`1`), `notes`, `fields` (lines of `name: value`), `archivedDate` | `reprompt` |
| 1Password CSV | `Title`, `Url`, `Username`, `Password`, `Favorite`, `Archived`, `Tags` | `OTPAuth`, `Notes` | |
| Proton Pass CSV | `type`, `name`, `url` (several, separated by commas), `username`, `password`, `note`, `totp`, `createTime` (Unix seconds) | `email`, which older files lack, `vault`, `autofillUrls` (a JSON list of objects with a `url`) | `modifyTime` |
| LastPass CSV | `url` (`http://sn` for a secure note), `username`, `password`, `extra` (the note), `name`, `grouping` (the folder, its levels separated by backslashes; `(none)` for no folder), `fav` (`1`) | `totp`, which older files lack | |
| KeePassXC CSV | `Group` (its path starts with the root group), `Title`, `Username`, `Password`, `URL`, `Notes` | `TOTP`, `Created` (ISO 8601, UTC) | `Icon`, `Last Modified` |
| KeePass CSV | `Account`, `Login Name`, `Password`, `Web Site`, `Comments`; quotes and backslashes in values are written `\"` and `\\` | | |
| Firefox CSV | `url`, `username`, `password`, `httpRealm`, `formActionOrigin`, `guid`, `timeCreated` (Unix milliseconds) | | `formActionOrigin`, `guid`, `timeLastUsed`, `timePasswordChanged`; the row with the URL `chrome://FirefoxAccounts`, which holds the sync keys of Firefox itself |
| Apple Passwords CSV | `Title` (ends with ` (<username>)`), `URL`, `Username`, `Password` | `Notes`, `OTPAuth` | |
| Chrome CSV, also of other browsers based on Chromium and of Google Password Manager | `name`, `url`, `username`, `password` | `note` | |

The managers change their formats without notice. A column a format doesn't
know goes into the note, so an added one loses nothing, while a renamed one
of those it is recognized by makes the format unknown. To support another
CSV format, add its columns to `CsvImporter.PRESETS`.

A JSON file is told apart by the keys of its object. One whose `encrypted` is
`true` is Bitwarden's encrypted export unless it has `vaults`, as the content
of Proton Pass's may, and refused as encrypted only here, inside another
encrypted file. Other keys than those here and those of the authenticator apps
are refused as unknown.

| Format | In a ZIP file | Recognized by | Read |
|---|---|---|---|
| Bitwarden JSON (`BitwardenJsonImporter`) | `data.json`, in the export with attachments | `items` | `folders[]`, or `collections[]` in an organization's export (`id`, `name`); of each item its `type`, `name`, `notes`, `favorite`, `folderId`, `collectionIds`, `fields[]` (`name`, `value`), `creationDate` (ISO 8601, UTC), `archivedDate`, `deletedDate` and `login` (`uris[].uri`, `username`, `password`, `totp`, `fido2Credentials`, the passkeys) |
| 1Password 1PUX (`OnePasswordImporter`), [documented](https://support.1password.com/1pux-format/) by 1Password | `export.data` | `accounts` | `accounts[].vaults[]` (`attrs.name`, `items[]`); of each item its `categoryUuid`, `state`, `favIndex` (above 0 for a favorite), `createdAt` (Unix seconds), `overview` (`title`, `url`, `urls[].url`, `tags[]`) and `details` (`loginFields[]`, `password`, `notesPlain`, `sections[].fields[]`) |
| Proton Pass JSON (`ProtonPassImporter`) | `Proton Pass/data.json`, or encrypted `Proton Pass/data.pgp` | `vaults` | the vaults by their ids (`name`, `folders[]` with `folderId`, `parentFolderId` and `name`, `items[]`); of each item its `state`, `pinned`, `folderId`, `createTime` (Unix seconds) and `data`: `type`, `metadata` (`name`, `note`), `extraFields[]` and `content` (`itemEmail`, `itemUsername`, or `username` in older files, `password`, `totpUri`, `urls[]`, `autofillUrls[].url`, `passkeys[]`; `ssid` and `security` of a Wi-Fi; `sections[].sectionFields[]`) |

In 1PUX the username and the password are the login fields with that
`designation`, the password of a password item is `details.password`, and
those of the other categories are fields of their sections, by their ids:
`username` or `pop_username`, and `wireless_password`, `password`,
`credential` or `pop_password`, the first one there is. A server's `url`
field is its URL. The other fields go into the note, and the values of their
types become text: a date (`date`, `monthYear`) as `yyyy-MM-dd` or `yyyy-MM`,
an address on one line, a file as its name. Check boxes of login forms are
left out.

`ZipEntryReader` reads the one file with the entries out of a ZIP file, so its
attachments are neither unpacked nor count for the 10 MB, which apply to the
unpacked file. It finds the file through the central directory at the end of
the ZIP file, and checks its checksum. `FileImporter.read()` opens the
document for it with `ContentResolver.openFileDescriptor()`, since it reads at
any position, so a provider that only offers a stream, e.g. of a file that is
not on the phone, fails with a read error. `ZipInputStream` wouldn't do: it
refuses stored files with their size after the data, as Proton Pass writes
them, and would unpack every attachment before the file. `ZipFile` needs a
path, so a copy of all passwords in the clear on the storage. ZIP64 files are
refused.

`ThirdPartyEntry` collects the values of an item and makes the entry of them,
by the same rules for every format:

- **System**: the name, on one line; without one, the host of the URL, else
  the package of the Android app, else "Imported". The username Apple adds
  to its titles is dropped. A URL can have a login in front of its host, and
  a `/`, `?` or `#` in it that isn't escaped makes a part of the login read
  as the host, e.g. `admin` in `http://admin:1#2@example.com`. The lists show
  the system, so a URL with an `@` after the first of these characters names
  the entry only if its host has a dot and no port or login of its own, as in
  `https://example.com/@alice`.
- **Email and username**: the email only from a format with an email field,
  Proton Pass. Other usernames stay usernames, also with an `@`, which
  autofill and the lists treat alike. In Proton's files from before that
  field, a username with an `@` is the email. The accounts of authenticator
  apps have a rule of their own, see below.
- **2FA secret**: the first one `Totp` can use, stored as for a scanned code
  (`Totp.getSecretToStore()`). The others, e.g. `steam://…`, go into the
  note as `2FA: …`.
- **URL**: the first one with a host (`UrlMatch.host()`), which autofill can
  match with a site; if none has one, the first on one line that starts with
  `http://` or `https://` and has a host all the same, e.g. one with a `|` in
  its query, which browsers leave as it is but `java.net.URI` refuses. The
  others go into the note as `URL: …`. The links of Android apps,
  `android://…@<package>/` and `androidapp://<package>`, go into the note as
  `App: <package>`. `http://` alone is no URL.
- **Date**: when the item was created, where the format has it, in local
  time; otherwise none, not the time of the import.
- **Tags**: the tags, and the folder, group or collection as one tag with its
  path, the levels separated by `/`, so a search finds it by any of them. The
  name of a vault is a tag only if the entries of the file come from more
  than one, and an archived item is tagged `Archived`. A comma in a name
  becomes a space, since it would split the tag.
- **Pin**: a favorite or pinned item is pinned.
- **Note**: the item's note, and below it a line `<label>: <value>` for every
  value without a field of its own. An item with a passkey gets the line
  `Passkey: not imported`, where the format has passkeys, so that the user
  knows before deleting the item in the other app.

Items that are mainly a login or a text are imported: in CSV files with a
`type` column and in Proton's JSON `login`, `note`, `wifi` and `custom`, in
Bitwarden's JSON the types 1 (login) and 2 (secure note), and in 1PUX the
categories 001 login, 003 secure note, 005 password, 100 software license,
102 database, 109 wireless router, 110 server, 111 email account, 112 API
credential and 113 medical record. The others, such as cards, identities,
email aliases and SSH keys, are counted (`FileImporter.getSkipped()`), and the
import screen and the notice of a restore say how many there are. LastPass has
its cards and addresses as notes, and they are imported as such. Items in the
trash (`deletedDate` in Bitwarden's JSON, `state` 2 in Proton's) are left out
without counting. A file with nothing to import is refused.

A damaged file is refused as a whole, with the line in the error, since a
guess could import a wrong password: a record with more values than the
header has columns, which LastPass writes for some values, a quoted value
that never ends, or one that goes on after its closing quote. Empty values
too many at the end, and missing ones, are fine. JSON that isn't valid is
refused without the line.

The files hold every password in the clear, and the screens show the errors
and log them. So no error holds text of the file, nor an exception of the
JSON parser as its cause, whose message has the whole text on Android. The
same goes for the errors about an encrypted file.

### Importing from authenticator apps

Authenticator apps export their accounts to a file, which goes through the
screens of any other import, or as QR codes, which have a screen of their own.
`ThirdPartyImporter` also reads the JSON files in the clear, and Aegis's
encrypted ones, see [Encrypted exports of other
apps](#encrypted-exports-of-other-apps):

| Format | Recognized by | Encrypted if | Read |
|---|---|---|---|
| Aegis (`AegisImporter`), [documented](https://github.com/beemdevelopment/Aegis/blob/master/docs/vault.md) by Aegis | `header` and `db` | `db` is a text, not an object | of `db` its `entries[]`: `type`, `name`, `issuer`, `note`, `favorite`, `info` (`secret` in base32, `algo`, `digits`, `period`) and `groups`, the ids of those in `db.groups[]` (`uuid`, `name`), or in older files `group`, a name |
| 2FAS (`TwoFasImporter`) | `services` and `schemaVersion` | `servicesEncrypted` isn't empty; `services` is an empty list then. Such a file is refused | `services[]`: `name`, `secret` in base32, `groupId` and `otp` (`account`, `issuer`, `algorithm`, `digits`, `period`, `tokenType`, which older files lack); `groups[]` (`id`, `name`) |

`GoogleAuthMigration` reads the QR codes of Google Authenticator's "Export
accounts", `otpauth-migration://offline?data=<base64>`. Other apps, such as
Aegis, can show such codes too. A `+` in the data is one of base64, not a
space, and its padding may be missing. The data is a protobuf message, which
Google doesn't document; its fields, known from the importers of other apps,
are in the comment of the class: the accounts, each with its key as bytes, its
name, issuer, algorithm, digits and type, and the size, the index and the id
of the batch, since an export of many accounts has several codes, of up to ten
accounts each. The small reader in the class skips the fields it doesn't
know, and refuses the whole code as damaged for a length past the end, a wire
type that isn't used or an index outside the batch. The period is always 30
seconds.

`ThirdPartyEntry.forTotp()` makes the item of an account, by the rules of a
scanned setup QR code (see [Storing a scanned
secret](#storing-a-scanned-secret)), since the values are those of such a
code:

- **System**: the issuer, in 2FAS the name, which is what that app shows, and
  the issuer only without one. If there is neither, the account.
- **Email and username**: the account is the email if it contains an `@`,
  otherwise the username. In Google Authenticator the name may be
  `Issuer:account`, as in the label of a setup QR code: the part before the
  colon is dropped if it is the issuer, and is the issuer if there is none.
- **2FA secret**: `Totp.toUri()` puts the key and its settings into an
  `otpauth://totp/` URI, of which `Totp.getSecretToStore()` keeps the key
  alone if the settings are the defaults. A setting the file doesn't have is
  the default, as in a URI. One that isn't a number makes the secret
  invalid instead, since the default would give wrong codes.
- **Tags and pin**: each group is a tag, and a favorite of Aegis is pinned.
- **Note**: the note of Aegis. **Date**: none, since no format has when the
  account was added.

An account Passdroid++ has no codes for is left out and counted
(`FileImporter.getSkipped()`), since an entry without a code could make the
user delete the only app that shows it: the types other than `totp` in Aegis
(`hotp`, `steam`, `motp`, `yandex`) and `TOTP` in 2FAS (`HOTP`, `STEAM`),
HOTP in Google Authenticator, and a secret `Totp` refuses, e.g. for MD5,
SHA-224 or 10 digits. A file without any other is refused.

The secrets mostly belong to accounts the vault has already, with their
password, so the import screens don't just add the entries:
`PasswordModel.mergeTotp()` gives a secret to the entry of its account if it
finds exactly one without a secret, see [Loading
entries](#loading-entries). A new vault has none, so in a restore every
secret of a file becomes an entry.

`MigrationImportActivity`, "Import from Google Authenticator", imports the QR
codes. A restore has nothing for them, since they can be scanned right after
the setup.

1. Its button reads a code with `QrScan`, with the camera or from an image,
   see [Scanning](#scanning). The screen collects the codes of an export
   first, in any order, by their text, so one read twice counts once.
2. After each code it shows how many it has read, what an import would do
   with the 2FA secrets, as the import of a file does
   (`FileImportActivity.describeCounts()`), and how many codes of the export
   are missing (`GoogleAuthMigration.countMissing()`). The codes of another
   export are added to them.
3. Import works from the first account on, so a code that can't be read
   doesn't keep the others out: when the export is scanned again,
   `mergeTotp()` leaves out what the vault has. It drops the codes and shows
   the same numbers in the message, which says to delete the photos and
   screenshots of the codes.

A rotation, and the recreation after a theme change, keep the codes inside the
process (`onRetainNonConfigurationInstance()`); they are never in the saved
state.

### Encrypted exports of other apps

An encrypted export of another app is a locked version of a file the import
reads in the clear. `ThirdPartyImporter.findEncrypted()` recognizes it by its
content and returns an `EncryptedExport`, which `FileImporter` keeps. Its
constructor reads what the file has in the clear, and `decrypt()` opens it
with the password of the file and hands the content to the importer of the
format. From then on the file is like one in the clear: the same screens, the
same errors, the same entries. Each format has a class of its own:

| Format | Recognized by | Key from the password | Content |
|---|---|---|---|
| Bitwarden JSON (`BitwardenEncryptedExport`), the export type "Password protected" | JSON with `encrypted` and `passwordProtected` | `kdfType` 0: PBKDF2-HMAC-SHA256 with `kdfIterations`; 1: Argon2id, version 1.3, with `kdfIterations`, `kdfMemory` in MiB and `kdfParallelism` | `data`, the JSON export in the clear |
| Aegis (`AegisEncryptedExport`) | JSON with `header`, and a text as `db` | scrypt with `n`, `r`, `p` and `salt` of a slot | `db`, what is an object in the clear |
| Proton Pass JSON (`ProtonEncryptedExport`) | a text that starts with `-----BEGIN PGP MESSAGE-----`, `Proton Pass/data.pgp` in a ZIP file or alone | the S2K of the first packet for a password | the JSON of `data.json` |
| KeePass KDBX (`KdbxDatabase`), version 4, also of KeePassXC and other apps | the bytes `03 D9 A2 9A 67 FB 4B B5` | Argon2d, Argon2id or AES-KDF | XML (`KdbxXmlImporter`) |

- **A wrong password** (`EncryptedExport.wrongPassword()`) is told apart from
  a damaged file by what each format has to check the password with, before
  its content is touched. Any other exception while the file is opened means
  that it is damaged, and becomes a `FileImporterException` without a cause
  (`decrypt()`), and so does an `OutOfMemoryError`: a `RuntimeException` would
  end as a wrong password in `Utils.runWithProgress()`, and its message may
  hold text of the file.
- **Limits.** The file has the settings of its key derivation in the clear, so
  a crafted one could take all memory or run for hours. The constructor
  refuses such a file (`ForeignCrypto`), so its user is told before entering a
  password, and to lower the setting in the other app:
  - Argon2 may take half of the heap Android gives the app
    (`Runtime.maxMemory()`), 128 MiB on a common phone, and needs at least
    8 KiB for each of its 1 to 64 lanes. Bitwarden has 32 or 64 MiB unless the
    user changes it. Its iterations times its memory may be 16 GiB.
  - scrypt has the same limit for its memory, `128 * n * r` bytes, 32 MiB in
    Aegis, and may have a `p` of up to 16.
  - PBKDF2 may have `MasterKey.MAX_ITERATIONS`, as in Passdroid++'s own files.
  - AES-KDF may have 1,000,000,000 rounds, about 30 seconds on a computer.
  - What a file unpacks to may have 10 MB, as a file in the clear, counted
    while it is unpacked (`EncryptedExport.read()`).
- **The cryptography** is `ForeignCrypto`. Argon2, scrypt, ChaCha20, which
  Android has only from version 9 on, and Twofish are BouncyCastle's, through
  its lightweight API: its provider isn't registered, so nothing else in the
  app uses it, see [Decisions](#decisions). AES, HMAC, SHA-2 and PBKDF2
  (`MasterKey.deriveKey()`) are the platform's, AES-GCM through `Crypto`.
  Base64 and hex of these files are decoded with BouncyCastle, since
  `Base64.decode()` searches its table for every character, which is slow for
  megabytes.

**Bitwarden** describes the [types of its encrypted
exports](https://bitwarden.com/help/encrypted-export/), but not the format,
which is from its source:

- The salt of the key derivation is the text of `salt` in UTF-8, not what
  that base64 stands for; for Argon2id it is its SHA-256.
- HKDF-Expand with SHA-256 makes two keys of 32 bytes from the derived key,
  with the info `enc` and `mac`.
- An encrypted value is `2.<iv>|<ciphertext>|<mac>`, each part in base64:
  AES-256-CBC with the first key, and HMAC-SHA256 over the IV and the
  ciphertext with the second.
- `encKeyValidation_DO_NOT_EDIT` is a random text encrypted this way: if its
  MAC doesn't match, the password is wrong. `data` is the content.
- The export type "Account restricted" has `encrypted` without
  `passwordProtected` and is encrypted with the key of the account, so it is
  refused, with the advice to choose the other type.

**Aegis** documents its format in
[vault.md](https://github.com/beemdevelopment/Aegis/blob/master/docs/vault.md):

- A random master key encrypts `db`, with AES-256-GCM and the nonce and tag
  in `header.params`. `db` is in base64, all other binary values in hex.
- Each of `header.slots[]` has the master key as `key`, encrypted with
  AES-256-GCM (`key_params`) and the key of the slot. For `type` 1 that key
  comes from a password with scrypt. The other types, such as the fingerprint
  of a phone, are skipped.
- Every password slot is tried, up to 16, since one may be of a separate
  password for backups. If none opens, the password is wrong.

**Proton Pass** encrypts its JSON file as an
[OpenPGP](https://www.rfc-editor.org/rfc/rfc9580) message, which BouncyCastle
reads, here too with its lightweight classes (`org.bouncycastle.openpgp.bc`):

- Today it has one packet with the session key, encrypted with a key that
  iterated and salted S2K derives from the password, and data encrypted with
  AES-256 whose integrity is protected (SEIPD version 1). Argon2, AEAD and
  compressed data are read too, for when Proton changes that.
- The constructor reads the packets in front of the data, to check the
  settings of Argon2. The other kinds of S2K hash at most 62 MiB.
- With a wrong password the session key is random, which shows when the data
  is opened: its algorithm doesn't exist or takes no such key, or the check in
  front of the data fails. An exception there means a wrong password.
- Changes of the data show only at its end, so the content is read completely
  and `verify()` called before any of it is parsed. Data without integrity
  protection is refused.

**KDBX** is [described](https://keepass.info/help/kb/kdbx.html) by KeePass.
All its numbers are little endian:

- The signature and the version are followed by the header: fields with an id
  (1 byte), a length (4 bytes) and a value, among them the cipher, the seed,
  the IV and the settings of the key derivation. Its SHA-256 comes next, whose
  mismatch means a damaged file, then its HMAC-SHA256, whose mismatch means a
  wrong password. A key file or a hardware key would be a part of the key,
  and the file doesn't tell that it needs one, so any password is wrong then.
- The key derivation starts from the SHA-256 of the SHA-256 of the password.
  The key of the content is SHA-256(seed ‖ key), and each HMAC has one of its
  own: SHA-512(index of the block ‖ SHA-512(seed ‖ key ‖ 1)), the header with
  the index 2⁶⁴−1.
- AES-KDF encrypts the key with AES millions of times. `aesKdf()` does that as
  AES-CBC over zeros, which chains in the same way and lets one call of the
  platform's cipher do thousands of rounds. KeePass and KeePassXC write the id
  it had in KDBX 3 in KDBX 4 files too, so both ids are read.
- The content comes in blocks, each checked with its HMAC before it is used,
  encrypted with AES-256-CBC, ChaCha20 or Twofish, and mostly compressed with
  gzip. In front of the XML is another header, with the key of the ChaCha20
  stream that encrypts the protected values once more, and the attachments,
  which are skipped while unpacking, up to 512 MB, so they don't count for the
  10 MB of the XML.
- One key stream runs through the protected values, those with
  `Protected="True"`, in the order of the document, so all of them are
  decrypted, also in the parts that aren't imported.
- KDBX 2 and 3 and the files of KeePass 1 are refused, with the advice to save
  the database as KDBX 4 or to export it as CSV.

`KdbxXmlImporter` makes the entries of the XML, by the rules above. It is
parsed like the one of Passdroid++'s exports, without a document type
declaration:

- An entry's `Title`, `UserName`, `Password`, `URL` and `Notes` go to their
  fields, `Tags` are separated by commas or semicolons, and `KP2A_URL…` are
  more URLs. The path of its group, without the outermost one, is its folder.
  The date is `Times/CreationTime`, in seconds since 0001-01-01.
- The 2FA secret is `otp`, the URI of KeePassXC, or `key=<base32>&step=…&size=…`
  of the KeeOtp plugin, which must not pass for a base32 key; or KeePass's
  `TimeOtp-Secret`, `-Secret-Hex`, `-Secret-Base32` or `-Secret-Base64` with
  `TimeOtp-Length`, `-Period` and `-Algorithm`; or `TOTP Seed` and
  `TOTP Settings` of earlier versions of KeePassXC. One that `Totp` refuses
  goes into the note.
- Texts whose name starts with `KPEX_PASSKEY` or `KPXC_PASSKEY` are the
  passkey. One of them is its private key, so they are dropped, and the note
  gets `Passkey: not imported`. All other texts go into the note.
- The history of an entry and the recycle bin (`Meta/RecycleBinUUID`) are left
  out. References to other entries, `{REF:…}`, stay as they are.

To add a format, extend `EncryptedExport`, let `findEncrypted()` return it,
and check its settings in the constructor.

### Restoring a backup

`InitializeActivity` restores a backup into a new vault: on the welcome
screen, in the setup of the first vault, before any master password exists, or
into a vault that is added, on the login screen or in Settings, see [Choosing
and adding a vault](#choosing-and-adding-a-vault). It can't use
`FileImportActivity`, which imports into the current vault and, like
`ImportPasswordActivity`, extends a timeout base class and finishes when
nobody is logged in; it shares the file reading (`FileImporter.read()`) and
the parsing.

1. "Restore from a backup" picks a file with `ACTION_OPEN_DOCUMENT`, in
   Settings with the extended timeout (see [The timeout](#the-timeout)), and
   otherwise without it, since nobody is logged in. A vault that is added
   needs no name yet: it is checked when the vault is created, by keeping the
   backup's password (see 3) or by Continue (see 4). The file may also be the
   export of another password manager or the file of an authenticator app (see
   [Importing from other password
   managers](#importing-from-other-password-managers) and [Importing from
   authenticator apps](#importing-from-authenticator-apps)), which goes on as
   a backup without settings. A file that can't be read or parsed, or that has
   an entry too large to be loaded again, which the import refuses too (see
   [Importing](#importing)), shows the `import_description_failure` text, and
   the screen stays as it was.
2. **Encrypted**: a dialog asks for the password the file was exported with,
   in the field of `password_dialog.xml`, with `FLAG_SECURE` on its window.
   For another app's file it names the format and asks for the password of the
   file, after a wrong one also with the note about key files, as the import.
   `parseEncryptedWithPassword()` decrypts it in `Utils.runWithProgress()`. A
   wrong password (`isWrongKey()`) asks again, another error, also an entry
   that is too large, shows the read error.
3. **The app's settings**: once the file is parsed or decrypted, if its app
   settings would change any of the current ones
   (`SettingsBackup.findChanges()`), a dialog that can't be cancelled lists
   those changes and asks whether to apply them, with "Apply" and "Keep
   current" (`askRestoreSettings()`). There is no question when nothing would
   change. Then, for an encrypted export of Passdroid++ or Passdroid, the
   screen asks whether to keep its password as the master password ("Use the
   backup's password?"), and recommends a new one if it is shorter than
   `MasterKey.MIN_PASSWORD_LENGTH`. Keeping it creates a fresh key record with
   `MasterKey.create()`, as a setup does: a new salt and the current iteration
   count, also for a legacy `sqt` export, at the cost of a second key
   derivation. It also creates a vault that is added at once. So if the screen
   has no name for it, or that of another vault (`findNameProblem()`), the
   question says so and has a field for the name too (`askKeepPassword()`),
   that of `vault_name_dialog.xml`, with `FLAG_SECURE` on its window. "Use it"
   checks the name with the messages Continue has (`checkVaultName()`), and
   the question stays open until the name can be used. Each change in the
   field goes into the screen's own (`linkNameField()`), so the name stays
   there when the question closes without creating the vault. If the name is
   taken while the question is open without the field, "Use it" asks again
   with it. The password of another app's file isn't offered: it is that of
   the other app or was made for the file, and one that is used elsewhere is a
   bad master password.
4. **Cleartext**, another app's file, or "Choose a new one": the backup is
   **pending**. The notice above the fields names the file, the number of
   entries and, for another password manager's or an authenticator app's
   export, that of the items that can't be imported, the button reads "Cancel
   restore", and Continue sets up the master password from the fields as in a
   setup, with the same checks. For a vault that is added, it checks the name
   first.
5. **Storing**, either way the entries with the vault's settings of the
   file, without the import's box, since the vault is new, and whatever the
   answer about the app's settings:
   - **On the welcome screen**, the `key` record is stored and the user
     logged in as in a setup, then `PasswordModel.setPasswords()` stores them
     in that vault, the current one (`storeRestore()`). If they can't be
     stored, the `key` attribute is removed again and the user logged out, so
     there is never a vault without them; the screen says the backup could
     not be restored. The rolled back transaction leaves no start view of the
     file behind either.
   - **For a vault that is added**, the background thread that derived the key
     also encrypts the entries with it (`PasswordEntry.toEncrypted()`), and
     `Vaults.create()` stores them in the new vault's file, in one transaction
     and before the key record. So the vault appears with its entries or not
     at all, and no other vault is touched, in Settings not even the one the
     user is logged into, whose entries `setPasswords()` would replace. Added
     on the login screen, it then becomes the current vault, and the user is
     logged into it. If an entry can't be encrypted or a write fails, the key
     is wiped and the screen says the vault could not be created; the backup
     stays pending.
6. **The app's settings** of the file are applied with
   `SettingsBackup.apply()` only if the user chose to (`applySettings()`).
7. **Reporting**, on the welcome screen and for a vault added on the login
   screen (`openRestored()`): the list opens, with `EXTRA_SHORT_PASSWORD` for
   a short kept password. It opens with the restored start view, which it
   reads itself. The list reports the restore, so that its timeouts already
   apply while the message is open: `EXTRA_RESTORED` (the number of entries),
   `EXTRA_RESTORED_SETTINGS` (the settings that changed, as the import's
   message lists them: the vault's first, from `Vaults.describeChanges()` with
   the settings of a new vault (`Vaults.newSettings()`), so only a start view
   other than the entries, then the app's, from `SettingsBackup.describe()`;
   but in the colors of the list's theme, from
   `ThemeSetting.forNextActivity()`, since the backup's settings may have
   changed it; styled text, which the intent keeps as a `CharSequence`) and,
   for a file in the clear, `EXTRA_RESTORED_FILE`, for which it asks whether
   to delete the file (`Utils.deleteDocument()`). The access the file picker
   grants ends with the activity that picked the file, so the setup screen
   keeps it for the list with a persistable grant
   (`Utils.keepDocumentAccess()`), which the list gives up once the question
   is answered (`releaseDocumentAccess()`). A question that is never answered,
   e.g. because of a logout, leaves the grant behind; the list gives up every
   such grant when it opens after the next login
   (`releaseDocumentAccessExcept()`). No other code keeps grants. The reminder
   about a short master password follows once that dialog is closed.
8. **Reporting, for a vault added in Settings** (`reportAdded()`): no list
   opens, since the user stays logged into another vault, so the screen shows
   the same message itself (`PasswordListActivity.describeRestore()`), in a
   dialog titled "Vault "<name>" added" that can't be cancelled
   (`showReport()`). Any answer closes the screen, back to Settings. It
   deletes the file with the access the file picker granted to this screen, so
   it needs no persistable grant, and if that fails, the dialog says so before
   the screen closes. By then the pending backup is dropped and the password
   fields are empty. The title, the text and the file, no secrets, are in the
   saved state, and `onResume()` shows the dialog again after a rotation, once
   it has checked the login. If the backup changed the theme, the screen
   recreates itself first, so that the dialog has the theme its text is styled
   for. The reminder about a short master password comes after the first login
   into the vault.

The pending entries, the file's settings, the vault's and, only if they
are to be applied, the app's, its `Uri` and whether it is cleartext are
kept across a rotation with `RetainedText`. In `onStop()`,
unless the configuration changes, they are dropped, the notice is hidden
and the questions whether to apply the backup's app settings and whether
to keep its password are closed. They are dropped also when a decryption
or a key derivation ends after the screen has left the foreground: nobody
can pick up the phone later and finish a restore with a password of their
own. The backup is pending only once the question about its app settings
is answered, so a rotation while that question is open drops the file, as
one while its password dialog is open does, and it is picked again.
Closing the question whether to keep the backup's password without an
answer, as Back and a rotation do, leaves the backup waiting for a new
master password.

## 2FA codes

### Secrets

`Totp.parse()` accepts:

- a base32 key as services show it for manual setup. Spaces, dashes, `=`
  padding and case are ignored. SHA-1, 6 digits, 30 seconds;
- an `otpauth://totp/<label>?secret=...` URI with the optional `algorithm`
  (SHA1, SHA256, SHA512), `digits` (6 to 8), `period` and `issuer`
  parameters.

`otpauth://hotp/` (counter-based) URIs are rejected.

`getCode(time)` implements RFC 6238 on top of the RFC 4226 dynamic
truncation, and is tested against the RFC 6238 test vectors.

### Storing a scanned secret

`Totp.getSecretToStore()`: for a URI with the default parameters only the
base32 key is stored, the same text the user would type; otherwise the whole
URI, so the parameters are kept. `QrScan` fills empty system, email (if the
account contains `@`) or username fields from the issuer and account of the
URI. QR codes without a 2FA secret are rejected, with a specific message for
the export codes of authenticator apps (`otpauth-migration://`), which points
to their own import, see [Importing from authenticator
apps](#importing-from-authenticator-apps).

### Scanning

`QrScan` is the scan button of the add and edit screens, which takes setup QR
codes, and of the import from Google Authenticator, which takes only export
codes and gets their text (`MigrationListener`). `isUsable()` tells which
codes are taken, and `getInvalidMessage()` why another one isn't.

- **Camera** (`ScanActivity`): CameraX preview plus `ImageAnalysis` at about
  1280×720 with `STRATEGY_KEEP_ONLY_LATEST`. The Y (brightness) plane of each
  frame is copied row by row (rows may be padded) and decoded with ZXing. The
  first QR code with a 2FA secret, or with `EXTRA_MIGRATION` the first export
  code, ends the scan. Any other only shows a hint, and scanning goes on.
  CameraX needs a `LifecycleOwner`; the activity implements it itself so that
  it keeps the session handling of `TimeoutActivity`. The camera permission
  is requested when the scanner opens.
- **Image** (`QrScan`): the photo picker (`ACTION_PICK_IMAGES`) on Android 13
  and later, otherwise `ACTION_OPEN_DOCUMENT` for images. The image is
  decoded in a background thread, scaled down if it is larger than 2500
  pixels.
- `QrDecoder` uses ZXing's `QRCodeReader` with `TRY_HARDER` and a
  `HybridBinarizer`, and tries the inverted image when nothing is found, for
  light on dark codes.

### Showing a secret as a QR code

`ShowActivity` builds an `otpauth://totp/` URI with `Totp.toUri()` (issuer =
system, account = username or else email; percent encoded, with `%20` for
spaces; a stored URI is used as it is), encodes it with `QrEncoder` (ZXing
`QRCodeWriter`, error correction M, quiet zone of 4 modules, UTF-8 only when
needed) and shows it in a dialog. The dialog sets `FLAG_SECURE` itself,
since a dialog has its own window, and is dismissed in `onPause()`.

### 2FA codes screen

The 2FA codes are the second view of `PasswordListActivity` (see
[Screens and data flow](#screens-and-data-flow)), with the action bar of
the entries: the app's name, the search, which filters the codes as it
filters the entries (`TotpCodeAdapter.setFilterString()`), the list icon,
which returns to the entries, and the menu. Only the subtitle differs: it is
"2FA codes", or with more than one vault the vault's name followed by "(2FA
codes)". After a login the list opens with them if they are the vault's
start view. Back closes the search, else returns to the start view: to the
entries, unless the codes are the start view, where it asks whether to log
out. The view (`codes_view` in `password.xml`) has the time bar above the
list of codes, or a text when no entry has a 2FA secret.

`loadCodes()` decrypts the secrets of all entries each time the codes are
shown, on a switch to them and in every `onResume()` while they are shown,
and keeps only the `Totp` generators, which hold the decoded keys, and the
code each row shows, in a new `TotpCodeAdapter`, so that the font settings
apply after a change in Settings. A reload in `onResume()` keeps the list's
place, which the new adapter would reset (`setSelectionFromTop()`), so the
codes don't jump to the top on return from an entry or from Settings; a
switch to them starts at the top. A switch to the entries drops the adapter
and with it the generators. Entries with another period than the 30
seconds of the bar show their own seconds left. A handler runs every 50 ms
while the codes are shown, from `onResume()` or the switch until
`onPause()` or the switch back, to move the bar, and once a second rebinds
the list if a row shows something new: a code whose period has ended, or
the seconds left of a code with another period. A row computes its code
again only when the code's period has ended (`Totp.getCounter()`), however
often it is bound. A tap copies the code, a long press opens the entry. The
title is the system, followed by the username (or the email) in
parentheses if `display_username` is on. The rows are in the order of the
entry list, so the pinned entries come first, each with a pin icon after
its title (`totp_row.xml`).

## Password generator

- `PasswordGenerator` picks every character uniformly with `SecureRandom`
  from one of four character sets: letters and digits (62), letters (52),
  digits (10), or letters, digits and `!#@%&/()?+-_:;*=$` (79), into a
  `char[]` that is wiped afterwards. The length is 1 to 99, 17 by default.
  `GeneratePasswordActivity` stores the length and the set in the
  preferences `passwordLength` and `passwordCharset` when it generates a
  password.
- **Quick generation**: "Generate password" on the add and edit screens
  generates with the stored length and set (`generateWithStoredSettings()`)
  without opening the generator, which the button next to it opens. It asks
  before replacing a password it didn't put in itself, such as the stored
  one or a typed one, and shows the field afterwards, as it does for the
  generator's result.
- **Strength**: `PasswordStrength.getBits()` = ⌊length × log₂(set size)⌋,
  rated very weak below 40 bits, weak from 40, fair from 65, good from 75,
  excellent from 100. The bar is full at 100 bits. The formula is only
  right for random passwords, so the meter is only shown in the generator.
- Opened from the add or edit screen, the result is handed back through the
  static `takeGeneratedPassword()`, which returns the password once and
  forgets it. Opened from the list, it is shown on `DisplayPasswordActivity`,
  where a tap asks whether to copy it.

## Settings, theme and fonts

Settings are default `SharedPreferences`, defined in `res/xml/settings.xml`:

| Key | Default | Used by | Exported |
|---|---|---|---|
| `close_logout` | `true` | `Session.setTimeoutTimer()` | yes |
| `logout_delay` | `5` (seconds: 5, 30, 60, 300) | `Session.getTimeout()` | yes |
| `screen_off_logout` | `true` | `Session.screenOff()`, `logoutIfDue()` | yes |
| `tap_to_copy` | `true` | `ShowActivity` | yes |
| `clear_clipboard` | `true` | `ClipboardClearReceiver` | yes |
| `display_username` | `true` | the password list and the 2FA codes screen | yes |
| `theme` | `system` (`light`, `dark`) | `ThemeSetting` | yes |
| `font` | `default` (`monospace`) | `FontSetting` | yes |
| `font_size` | `normal` (`small`, `large`) | `FontSetting` | yes |
| `date_format` | `device` (`iso`) | `DateField.format()` | yes |
| `biometric_unlock` | not persisted | `SettingsActivity` | no |
| `autofill_service` | not persisted: whether Passdroid++ is Android's autofill service | `SettingsActivity`, see [Autofill](#autofill) | no |
| `passwordLength`, `passwordCharset` | 17, 0 | `PasswordGenerator`: the generator and the generate button of the add and edit screens | no |
| `current_vault` | `default` (the vault in `password.db`) | `Vaults`: the vault that is open, chosen on the login screen or by a vault's shortcut, see [Vaults](#vaults) | no |
| `vault_name`, `delete_vault` | not persisted: the name is stored in the vault | `SettingsActivity`, see [Renaming and deleting a vault](#renaming-and-deleting-a-vault) | no |
| `start_view` | `entries` (`codes`); not persisted: stored in the vault | `PasswordListActivity`, see [Renaming and deleting a vault](#renaming-and-deleting-a-vault) | with the vault, in `<vault-settings>` |
| `vault_shortcut` | not persisted: it adds the vault's shortcut to the home screen | `SettingsActivity`, from Android 8.0 on, see [Opening a vault from the home screen](#opening-a-vault-from-the-home-screen) | no |
| `add_vault` | not persisted: it starts `InitializeActivity` | `SettingsActivity`, see [Choosing and adding a vault](#choosing-and-adding-a-vault) | no |

The settings screen, `SettingsActivity`, has four groups
(`PreferenceCategory`). The first, `vault_group`, holds what is stored in
the vault the user is logged into or acts on it, and is titled
`Vault "<name>"` with that vault's name, which `SettingsActivity` sets in
`onResume()` and after a rename: `vault_name`, `start_view`,
`vault_shortcut`, `change_password`, `biometric_unlock`, `import_export`
(the sub-screen of `ImportExportActivity`) and `delete_vault`. The others hold the app's
settings, the same in every vault: "App" (`app_group`: `add_vault`,
`autofill_service`), "Logout and clipboard" (`logout_group`:
`close_logout`, `logout_delay`, `screen_off_logout`, `tap_to_copy`,
`clear_clipboard`) and "Appearance" (`appearance_group`:
`display_username`, `theme`, `font`, `font_size`, `date_format`).
`SettingsBackup.ORDER` follows this order. `findPreference()` looks into
the groups, while `removePreference()` only removes a direct child of the
group it is called on.

`SettingsBackup.get()` collects the exported settings (after applying the
defaults, so unchanged settings are included too). `SettingsBackup.apply()`
only takes known keys with valid values: `true` or `false` for the check
boxes, a value of the setting's array resource for the lists. Other values
are ignored and keep the current setting. It writes only the values that
differ from the current ones, and returns those changes in the order of the
settings screen (`SettingsBackup.ORDER`), with the old and the new value.
`SettingsBackup.findChanges()` gives the same changes without writing
them, which the import screen and the restore's question show before the
user chooses whether to apply them.
`SettingsBackup.describe()` describes changes as styled text (a
`SpannableStringBuilder`), two lines each (`appendChange()`): the
setting's title in bold, and under it, indented, the new value in bold in
the theme's accent color (`colorAccent`), then "was" and the old value,
smaller, in the theme's secondary text color (`textColorSecondary`). So a long
title or value doesn't break a line in the middle of a change. The views
that show it, check boxes and dialog messages, have the primary text
color by default, so that the old values stand out; a plain `TextView`
would need it set, since its default is the grey of the old values. The
colors come from the theme of the context it is given, so they suit the
light and the dark theme; text for another screen takes that screen's theme,
see [Restoring a backup](#restoring-a-backup).
The screens join it with other text with `TextUtils.concat()`, which keeps
the styles, unlike joining strings.
The vault's settings are checked the same way, by `Vaults.validSettings()`,
and `Vaults.describeChanges()` describes those a file would change, in the
same form. The import screen lists them in a check box of their own,
above the app's, and the messages after an import and after a restore
list them before the app's settings.
The check boxes and lists of `SettingsActivity` read their values only when
they are created, and it stays below the import screen and the one that adds
a vault, whose restore can change them too. So a setting that changes while
it isn't in front marks it as stale, and it recreates itself when it comes
back.

- **Theme**: `ThemeSetting.apply()` runs in `attachBaseContext()` of every
  activity that shows something. For "light" or "dark" it overrides the
  night mode of the activity's configuration with
  `applyOverrideConfiguration()`, so the `values-night` resources are
  selected as with the system dark theme. The override leaves `fontScale`
  undefined (0), because before Android 8 the `Configuration` constructor
  sets it to 1, which would replace the user's font size. Activities
  remember the theme they were created with and recreate themselves when it
  changed. `ThemeSetting.forNextActivity()` gives a context with the theme
  an activity started now gets, for text styled for the next screen while
  the current one keeps its theme: a restore can apply the backup's theme
  before the list opens, or before the screen that adds a vault in Settings
  recreates itself to report it. The themes are based on `Theme.Material`,
  because device makers restyle `DeviceDefault`. Both set the action bar's
  style to `PassdroidActionBar`, Material's with a subtitle of 14sp instead of
  16dp, in its color and font (`PassdroidActionBarSubtitle`), for the
  list of entries, the 2FA codes and the autofill picker. On a phone in
  landscape, where Material's is 12dp since the action bar is shorter
  (48dp instead of 56dp), the subtitle keeps Material's size
  (`values-land/themes.xml`). A tablet
  (smallest width 600dp or more), where Material's is 16dp in both
  orientations, has 14sp in both (`values-sw600dp/themes.xml`, which takes
  precedence over `values-land`). The autofill suggestion, which the system
  inflates, follows the system dark theme alone, see [The
  request](#the-request).
- **Fonts**: `FontSetting` applies Roboto Mono (from `assets/fonts`) and a
  scale of 0.85, 1 or 1.2 to the values on the entry screens and in the
  lists. Labels keep their size. Sizes are in `sp`, so the system font size
  applies on top. The master password fields get the font alone
  (`applyToPasswordField()`): on the login, setup, change password and
  import password screens, and in the password dialog of an unencrypted
  export, of a restore and of deleting a vault. It is set either way,
  Roboto Mono or the default font, since Android gives a `textPassword`
  field a monospace font of its own.

## Android platform details

Behavior that depends on the Android version, and where it is handled:

| Android | What | Where |
|---|---|---|
| 7.0–7.1 | No platform PBKDF2-HMAC-SHA256 | `MasterKey.deriveKey()` fallback |
| 8.0 | The autofill framework | `PassdroidAutofillService`, `AutofillStructure`, `AutofillActivity`, `AutofillPickerActivity` (`@RequiresApi(26)`, `tools:targetApi="26"` in the manifest); `SettingsActivity`, which shows the "Autofill service" setting only from 8.0 on |
| 8.0 | Shortcuts an app can pin to the home screen (`ShortcutManager.requestPinShortcut()`) | `VaultShortcuts`; `SettingsActivity`, which shows "Add to home screen" only from 8.0 on |
| 9 | `clearPrimaryClip()`, `hasSigningCertificate()` | `ClipboardClearReceiver`, `TrustedBrowsers` |
| 9–10 | Biometric availability checks | `BiometricUnlock.isAvailable()` |
| 10 | No clipboard reads in the background | `ClipboardClearReceiver` |
| 11 | `BIOMETRIC_STRONG`, `setUserAuthenticationParameters()`, package visibility | `BiometricUnlock`, `<queries>` in the manifest |
| 12 | Immutable `PendingIntent`s, exported launcher activity | `Session`, `ClipboardClearReceiver`, `PassdroidAutofillService`, manifest |
| 13 | `RECEIVER_NOT_EXPORTED`, photo picker, sensitive clips, back callbacks | `Utils.registerNotExportedReceiver()`, `QrScan`, `Utils`, activities |
| 14 | Held-back broadcasts for cached apps, `accessibilityDataSensitive` | `Session.logoutIfDue()`, layouts |
| 15 | Edge-to-edge windows | `Utils.applySystemBarInsets()` |
| 16 | No `onBackPressed()` for apps that target it | `OnBackInvokedCallback` |

Other settings:

- `android:allowBackup="false"`: no cloud backup. For apps that target
  Android 12 or later it doesn't stop a device-to-device transfer, so on
  some devices moving to a new phone can still copy the encrypted database.
- The text fields of the add and edit screen (`add.xml`), login, setup,
  password change and import password screens, the master password dialog
  of an export, of a restore and of deleting a vault (`password_dialog.xml`),
  the name field of the dialog that renames a vault and of a restore's
  question whether to keep the backup's password (`vault_name_dialog.xml`),
  and the search fields of the list and of the autofill picker
  (`autofill_picker.xml`) have `imeOptions="flagNoPersonalizedLearning"`,
  and these layouts have `importantForAutofill="noExcludeDescendants"`.
- The password, 2FA secret, 2FA code and generated password views, and the
  master password fields of the setup and password change screens, have
  `accessibilityDataSensitive="yes"` (ignored before Android 14).
- The fields that hold secrets have `saveEnabled="false"`: the master
  password fields of the login, setup, password change and import password
  screens and of the master password dialog of an export, a restore or
  deleting a vault, and the password, 2FA secret and note of the add and
  edit screen. A field otherwise saves its
  text in the saved instance state of its activity, which Android hands to
  the system process when the activity stops. The screens keep the text
  across a rotation with `RetainedText` in
  `onRetainNonConfigurationInstance()` instead, which stays in the process.
  After the process has been killed, the screens of a session finish
  themselves, also if the user has logged in again since, so their text
  would be of no use, and the login and setup screens start with empty
  fields.
- The manifest sets no `windowSoftInputMode`. Up to Android 14 the system then
  makes a window smaller for the keyboard only if a view in it scrolls. Any
  other window it moves up just far enough to show the text field, which
  leaves what is below the field, such as the buttons, behind the keyboard.
  So a screen with buttons below a text field has them in a `ScrollView`: the
  add and edit, setup, password change and import password screens. The login
  screen has none: its button is right below the field, so the keyboard can
  cover it only where there is little space, e.g. on a small phone or with a
  large display size. From Android 15 on, `Utils.applySystemBarInsets()` keeps
  the content of every screen above the keyboard. A dialog needs neither,
  since the system places its window above the keyboard.
- Only `MainActivity` and the autofill service are exported, the service
  only with `android:permission="android.permission.BIND_AUTOFILL_SERVICE"`,
  which only the system holds, so no app can bind it. The autofill screens
  are not exported: the system starts `AutofillActivity` through the
  service's own immutable `PendingIntent`. Nor is `VaultShortcutActivity`:
  the launcher starts a vault's shortcut through the system, which starts
  its intent as the app itself. The timeout and screen off receivers are
  registered at runtime as not exported, with
  `ContextCompat.registerReceiver()`
  (`Utils.registerNotExportedReceiver()`): since Android 13 with
  `RECEIVER_NOT_EXPORTED`, before with the signature permission
  `<application id>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which
  AndroidX declares in the manifest. So only the app and the system can send
  to them, and before Android 13 also apps signed with the same key. The
  clipboard receiver is declared with `exported="false"`.

## Security

How Passdroid++ protects its data, the trade-offs that were made on purpose,
and what is still open. The sections above describe how each part works.

### Threat model

Passdroid++ protects passwords and 2FA secrets **at rest**:

- a lost or stolen phone,
- a copy of the app's database,
- a backup or an export file that ends up somewhere else.

It has **no network access** (no `INTERNET` permission), so nothing it holds
can be sent anywhere by the app itself.

With autofill turned on (see [Autofill](#autofill)), any app can ask for a
login. It gets only the entry the user picks, on a `FLAG_SECURE` screen that
names the app or the site, and what is filled is then that app's:
Passdroid++ can't control what the app does with it.

Out of scope, as for any app on Android:

- someone who has the phone while Passdroid++ is unlocked,
- malware with root or a kernel exploit, which can read the app's memory or
  record the master password as it is typed.

Two actions are hardened beyond that all the same: an unencrypted export,
since it takes everything out at once, and deleting a vault, since it can't
be undone, ask for the master password.

**Vault names are stored in the clear** and shown on the login screen, so
anyone holding the phone, or a copy of the app's data, sees which vaults
there are and what they are called. A vault added to the home screen shows
its name there too, and the launcher keeps it in its own data. A vault keeps
its entries behind a master password of its own; it isn't hidden.

Everything rests on the **master password**: anyone with a copy of the data
can try passwords offline, as fast as their hardware allows.

### Design

#### Master key

- Derived from the master password with **PBKDF2-HMAC-SHA256, 600,000
  iterations** (the OWASP recommendation for PBKDF2) and a random 16 byte
  salt.
- The database stores the record
  `pbkdf2-sha256$<iterations>$<salt>$<verifier>`, where the verifier is a
  SHA-256 hash of the derived key. It is compared in constant time.
- The platform PBKDF2 is used where available, with a pure Java fallback for
  Android 7.0–7.1 and empty passwords.
- Iteration counts read from files and from the key record are capped at
  10,000,000, so a crafted file or a damaged record can't make the
  derivation run (almost) forever.
- **New master passwords need at least 15 characters**, as NIST SP 800-63B-4
  asks for a password that is the only factor (see [Sources](#sources)). An
  existing shorter password still works, but a login with it that opens the
  list shows a reminder with a "Change" button, until the user chooses
  "Don't remind me", which a new master password resets. The setup and
  change screens show the minimum below the field and count the missing
  characters.
- There is no strength meter for the master password, since the
  generator's estimate assumes random characters and would rate a typed
  password like `Password1234!` as excellent.

Rough strength: one high-end GPU tries in the order of 10,000–20,000 master
passwords per second against this derivation. 8 random lowercase letters
last months, a common word or a leaked password minutes, and a random 5 word
passphrase is out of reach.

#### Database

- Each field of each entry is encrypted separately with **AES-256-CBC** and a
  random IV, with the default crypto provider. Android has deprecated asking
  for its BouncyCastle provider by name, see [Sources](#sources).
- The fields are encrypted but **not authenticated**, see
  [Decisions](#decisions).
- The ciphertext length shows the rough length of each value to someone with
  a copy of the database.
- The pin is encrypted like the other values, and is of the same length
  pinned or not, so a copy of the database doesn't show which entries are
  pinned.
- Every entry has a pin and tags, encrypted also for an entry without tags:
  the rows written before the upgrade to the schema with the column (4 for
  the pin, 5 for the tags) get the encrypted "not pinned" value and an
  encrypted empty text, each with its own IV, at the first login after it,
  before that login can write an entry, so a copy of the database can't tell
  them from the rows written since either. If that fails, e.g. on a full
  storage, it is tried again at every login. Until it is done, a copy shows
  which entries were written since, e.g. one copied from another vault
  before that login, though not whether they are pinned or have tags, nor
  what they hold. A master password change writes both for every entry.
- The setting of the reminder about a short master password is stored for
  every vault, encrypted with the vault key in AES-256-GCM, again with a
  fresh nonce after every login, and of the same length on and off. So a
  copy of the database shows neither whether the master password is short
  nor whether the reminder was turned off. Two copies show whether there
  was a login between them, since every login stores the setting again,
  but not whether it changed.
- The conversions of old entries are chosen by a data version stored in the
  database, never by the app version, so a version number can't make the
  app convert current entries again and destroy them.

#### Vaults

- Each vault is a database of its own, with its own master key record and
  salt, its entries and its fingerprint key in the Keystore. Opening one
  vault decrypts nothing of another.
- Only one vault is open at a time, so the session, the logouts and
  wiping the key work as with one vault. The current vault only changes
  while the user is logged out.
- Adding a vault in Settings doesn't log into it: the session keeps the key of
  the vault the user is in, and the new vault's key, which is only needed for
  the key record and to encrypt the entries of a backup restored into it, is
  wiped as soon as it has done that. A logout while the screen is open
  finishes it, as any screen of the session, and creates nothing, also one
  that is due once the key is derived but whose timeout broadcast hasn't come
  yet.
- Copying or moving an entry to another vault unlocks that vault for one
  write, with its own master password or fingerprint unlock, without
  logging into it: it reads none of its entries, and its key is wiped
  right after the write, so both keys are in memory only meanwhile. If the
  screen closes while that key is derived from the password, e.g. at a
  logout, the key is dropped unwiped, as at the login. A move deletes the
  entry only once the copy is written, so a failure leaves it in both
  vaults, never in neither.
- A vault's shortcut on the home screen only opens the login screen on the
  vault and unlocks nothing. It holds the vault's id and name. The screen it
  starts isn't exported, so no other app can change the vault the login
  screen opens. A tap while the user is logged into another vault logs out
  of that one, which wipes its key.
- The names of the vaults are in the clear, see
  [Threat model](#threat-model), and so is the screen each opens with
  after a login (`start_view`). A copy of the database shows little more
  through it: whether the vault holds 2FA secrets shows already in the
  lengths of the encrypted `totp` values.
- Deleting a vault asks for its master password and deletes its database
  and its Keystore key. It suggests an export first, since it can't be
  undone.

#### Exports and imports

- Encrypted exports ("sq2"): **AES-256-GCM** with a random 12 byte nonce, the
  master key salt and iteration count in a header that is authenticated as
  additional data. They are encrypted with the database key, so they need
  the master password that was current at export time, and a modified file
  is not imported.
- Unencrypted exports are possible, with a warning. They ask for the master
  password, so a borrowed unlocked phone can't hand over the whole vault in
  the clear. After importing one, or an unencrypted export of another password
  manager or an authenticator app, the app offers to delete it. After the
  import of Google Authenticator's export QR codes, it says to delete their
  photos and screenshots.
- The errors about another password manager's or an authenticator app's
  export never hold text of the file or the QR code, since they are shown and
  logged.
- The import of an authenticator app's export also changes entries of the
  vault, which get a 2FA secret. It never replaces one, shows beforehand how
  many entries get one, and stores everything or nothing.
- A backup can be restored on the welcome screen, before the first login, or
  into a vault that is added. An added vault is created with the backup's
  entries, already encrypted with its key, and no other vault is touched. The
  decrypted entries wait on that screen only while it is in the foreground
  (and across a rotation), in a window with `FLAG_SECURE`, and are dropped
  when it leaves. In Settings they are in memory while another vault is open,
  and the end of its login drops them too, since it closes the screen. Keeping
  the backup's password creates a new key record, never the one of the file.
  Its app settings are applied only if the user agrees, after they are listed.
- Exports have a file format version. A newer format is refused, so an older
  app doesn't import a file and leave out what it doesn't know of the
  entries. Settings it doesn't know, the app's or the vault's, it skips,
  which loses no data.
- The settings are included in exports, except fingerprint unlock and the
  autofill service, which is Android's setting, and so is the vault's
  screen after login. Imported settings are checked against the known
  settings and their allowed values. An import writes the vault's settings
  only under their own names, with allowed values, never over another
  attribute of the vault, such as its key record. Before it imports
  anything, an import shows the settings that would change, the vault's
  and the app's, and writes each only if the user ticks them. It lists
  every setting it changed, the start view too, so turning off "Log out
  on close", the screen off logout or the clipboard clearing doesn't go
  unnoticed.
- A file without entries isn't imported, so an import never empties a
  vault.
- Exports replace an existing file only once the export is complete, and
  leave out characters XML doesn't allow, so a backup within the limits
  below can always be imported again. Fields that can't be decrypted are
  never left out without the user being told.
- Imports read at most 10 MB, of a ZIP file unpacked, whatever size its
  headers give, and reject XML with a document type declaration, which could
  declare entities that expand to a lot of text. Only the part before the
  root element is checked, so values can contain the same text, and the file
  is always read as UTF-8, so the declaration can't be hidden in another
  encoding.
- A file with an entry of more than 1.5 MB of text is refused before anything
  is stored, since Android couldn't load that entry again, and with it none
  of the vault (see [Entry encryption](#entry-encryption)). So a crafted file
  can't lock the user out of the vault.
- Another app's encrypted export is refused, before its password is asked for,
  if its key derivation would take more memory than half of the app's heap or
  very long, whatever its header asks for. Its content is parsed only after it
  is authenticated, so an altered file isn't imported.
- A very deeply nested file can still crash the app. It can only be a file
  the user picks, and nothing is lost.

#### Legacy formats

- The original Passdroid derives the key with a **single HMAC-SHA256 with a
  fixed key**, no salt and no iterations, so a copy of its database or of an
  export can be attacked very fast. A database with such a key is
  re-encrypted with a PBKDF2 key at the first login, in one transaction that
  is only committed if every entry decrypts.
- Its "sqt" exports (AES-CBC, zero IV, no authentication) and the even older
  ECB and zero IV entry formats can still be read, so old data can be
  imported. An "sqt" export is only written for a database that still has a
  legacy key because its upgrade failed; the old entry formats are never
  written.

#### Fingerprint unlock

Android 9 and later, off by default.

- The master key is encrypted with an **AES-256-GCM key in the Android
  Keystore** that needs strong biometric authentication for every use
  (`BIOMETRIC_STRONG`, `CryptoObject`) and is invalidated when biometrics are
  added. Each vault has a Keystore key of its own.
- A key unlocked this way is checked against the master key record before it
  is used.
- Changing the master password turns fingerprint unlock off.
- Turning it on keeps its own copy of the key while the prompt is shown, so
  a logout during the prompt can't store a wiped key. The copy is wiped when
  the prompt ends, also when it is cancelled.

#### Autofill

Android 8.0 and later, off until the user chooses Passdroid++ as the
autofill service.

- While it is chosen, every app's login form reaches code in the app's
  process. Reading the form catches every `RuntimeException`, logs nothing
  and uses no key.
- The service never holds the key, and answers only with one suggestion,
  "Passdroid++", without values. Unlocking is the app's own login screen,
  under the usual logout rules.
- Only the entry the user taps is decrypted and returned to the system. The
  names of the entries and the other passwords never leave the app.
- Entries are matched by URL only with the web domain a trusted browser
  reports, checked by its signing certificate. In any other app, and for an
  entry that doesn't match, a fill needs a confirmation that names the app
  by its label and package, which the system checks, or the site.
- The picker is a screen of the session, with `FLAG_SECURE`, and logs out
  like the others: with the default settings the key is gone 5 seconds after
  a fill.
- It never saves a login, and no request from another app makes
  Passdroid++ write. Only the user's own login for a fill writes, as every
  login does, e.g. the reminder setting about a short master password.
- The service is only exported to the system (`BIND_AUTOFILL_SERVICE`), and
  its screens not at all.

#### Session and logout

- Defaults: log out **5 seconds** after the app goes to the background (5,
  30, 60 or 300 s, or never), and **when the screen turns off**.
- Since Android 14 the screen broadcasts are held back while the app is in
  the background, so the app also logs out when it comes back to the
  foreground after the device has slept.
- **Every logout wipes the master key** and drops the decrypted entries,
  whatever its reason.
- **A screen never outlives its login.** Once the login it was opened in
  has ended, whichever way, it closes, at the latest when it comes back, also
  if the user has logged in again since, maybe into another vault, and also
  after Android killed the process. So no screen shows or changes a vault it
  wasn't opened in.
- A master password change wipes the old key, which would still decrypt the
  exports made before the change.
- A login clears a logout timer and a pause time left from before it, so it
  isn't undone right away, also not by the logout alarm of an earlier
  process, e.g. one that an update or swiping the app away ended.
- The screen off listener is registered whenever the process starts, also
  after Android restored the app.

#### Data in memory

- Only the **system, username, email, tags and the pin** are decrypted when
  the entries are loaded, for the list, its search and its order.
- The **password and the 2FA secret are decrypted when they are shown with
  the eye button or copied**, and dropped again. Hidden values are shown as
  `********`, so their length is not shown either. Otherwise they are
  decrypted only where they are needed:
  - the edit screen decrypts all fields of its entry into its fields;
  - the entry screen and the 2FA codes screen decrypt the 2FA secrets for
    the live codes, and keep only the code generators and, on the 2FA codes
    screen, the code each row shows. The list drops those of the 2FA codes
    screen when it switches to its entries;
  - an export, a master password change, the upgrade of a legacy key and
    the import of another password manager's or an authenticator app's
    export, which compares its entries with the vault's, for the latter also
    when the screen shows the file or a scanned QR code, decrypt all fields of
    every entry, into copies that are dropped afterwards;
  - an import decrypts every entry of the file, and holds it while its
    screen shows what the file holds, until it is stored, which drops it,
    or the screen closes, e.g. at a logout; a rotation before that keeps it
    inside the process. The same goes for the export QR codes of Google
    Authenticator, which the import collects first;
  - a copy or a move to another vault decrypts all fields of the entry,
    to encrypt them with that vault's key, into a copy that drops them
    right away;
  - the statistics screen checks them in byte arrays that it wipes (see
    below);
  - the autofill picker decrypts the password of the entry the user picks,
    to fill it into another app.
- The note, URL and date are decrypted when an entry is opened. For the live
  2FA code only the code generator is kept.
- The statistics screen checks the password, 2FA secret, note, URL and
  date of every entry each time it is shown without creating a string of
  any of them: it decrypts them into byte arrays and wipes them, as
  `canDecrypt()` does. For the reused passwords it holds a MAC of each
  password, with a random key made for that count, and wipes the MACs once
  counted; only the numbers stay.
- Screens pass entries by their id, so no decrypted values go through the
  system process in intents, except the login and password of the entry the
  user picks for autofill, which leave the app: to the system, and from
  there to the app that asked. Of the secrets that aren't stored yet, a
  generated password and the text of a QR code scanned with the camera do,
  with an export QR code the 2FA secrets of up to ten accounts.
- The autofill picker decrypts the URLs of all entries in a trusted browser
  only to match them with the site, and doesn't keep them.
- Typed secrets aren't in the saved instance state either, which the system
  process keeps for a stopped activity: the fields that hold them don't
  save their text, and a rotation keeps it inside the process (see
  [Android platform details](#android-platform-details)).
- The login screen empties its field as soon as it has read the password,
  and when it is left, so the master password doesn't stay in the field
  below the password list for the whole session. The password for an
  encrypted import, which may be that of another app, is handed over inside
  the process too, and isn't kept once the file is decrypted.
- The last generated password is forgotten once it has been used.
- Unsaved changes of the add and edit screens are stored at a logout as a
  draft encrypted with the vault key, like an entry, until the next login,
  unless they are too large to be loaded again (see [Screens and data
  flow](#screens-and-data-flow)); the screen then empties its fields either
  way. Nothing decrypted is stored.
- Closed password list screens are released, so their decrypted list fields
  don't stay in memory after a logout.
- Limits: the key is in memory while the user is logged in, and decrypted
  Java strings can't be wiped. On-demand decryption limits how much is
  decrypted at a time, not what could be decrypted.

#### Clipboard

- Copied passwords, 2FA codes and notes are marked as sensitive, so Android
  13 and later hide them in clipboard previews.
- They are **cleared after 45 seconds** (an inexact alarm, so within about a
  minute) and when the screen turns off, if "Auto clear clipboard" is on,
  which is the default. The alarm goes to a receiver declared in the
  manifest, so it also works while the app is frozen or killed.
- Where the app can read the clipboard (in the foreground, or before Android
  10) it only clears its own copy, recognized by its label, never something
  copied in another app. The standard copy of selected text has no label,
  and is kept as well.

#### Screens and input

- The screens that show secrets, those where the master password is typed
  (login, setup, password change, import password), the list of vaults on
  the login screen and the one to copy or move an entry to set
  `FLAG_SECURE`: no screenshots, screen recordings or casts, and no
  content in the recent apps. A password field shows each
  typed character for a moment, so a recording of the login screen would
  give the master password away, and the eye buttons of the setup and
  password change screens show it whole. The setup screen also holds the
  decrypted entries of a backup
  being restored. The 2FA QR code dialog, the master password dialogs of an
  unencrypted export, of a restore, of deleting a vault and of copying or
  moving an entry to another vault, a restore's question whether to keep the
  backup's password if it also asks for a vault's name, and the confirmation
  of the autofill picker set it too, since a dialog has its own window.
- On the entry, login, setup, password change, import password, search and
  autofill picker screens, in the master password dialogs of an
  unencrypted export, of a restore, of deleting a vault and of copying or
  moving an entry to another vault, and in the name field of the dialog
  that renames a vault and of a restore's question whether to keep the
  backup's password, the keyboard is asked not to learn from the
  text fields (`flagNoPersonalizedLearning`), and these screens are
  excluded from autofill.
- On Android 14 and later the password, 2FA secret, 2FA code and generated
  password views, and the master password fields of the setup and password
  change screens, are only visible to accessibility services that are
  accessibility tools, such as screen readers. Those fields stay
  `textPassword` while the eye button shows them, so the keyboard still
  treats them as password fields and doesn't suggest or learn from them.
  Accessibility services go by the displayed text, so while a field is
  shown they see the password, as with the other views here.

#### 2FA

- TOTP per RFC 6238 (SHA-1/256/512), secrets as base32 or `otpauth://totp/`
  URIs, stored encrypted like the other fields.
- A secret can be **shown as a QR code** to move it to a separate
  authenticator app.
- 2FA secrets in the same vault as the passwords are a trade-off, see
  [Decisions](#decisions).

#### Password generator

- `SecureRandom`, every character chosen uniformly.
- Default **17 characters** of letters and digits, about 101 bits, rated
  excellent. The length and the characters chosen last are remembered.
- Strength meter: bits = length × log₂(characters), rated very weak below
  40, weak from 40, fair from 65, good from 75, excellent from 100 bits. The
  bar is full at 100. About 80 bits can't be found by trying, even if a
  service stores the password poorly; 128 bits can't be found at all. The
  formula is only right for random passwords, which is why the meter is
  only in the generator.

#### Android integration

- Permissions: `USE_BIOMETRIC` and `CAMERA`, which is asked for when the QR
  scanner is first opened. **No `INTERNET`.** The manifest removes
  `ACCESS_NETWORK_STATE`, which a library declares. androidx.core adds the
  app's own signature permission
  `<application id>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which before
  Android 13 keeps the receivers to the app and apps signed with its key,
  and grants nothing else.
- Only the launcher activity and the autofill service are exported, the
  service only to the system (`BIND_AUTOFILL_SERVICE`). The receivers are
  not exported, nor is the screen that a vault's shortcut on the home screen
  starts, and the timeout alarm and the autofill suggestion are immutable
  intents for the app itself.
- The `<queries>` of the manifest let the app see the trusted browsers and
  the apps with a launcher icon on Android 11 and later, to name the app
  that asks for a login. They aren't a permission.
- **Android backup is off** (`allowBackup="false"`). Encrypted exports are
  the backup. On some devices a direct transfer to a new device can still
  copy the (encrypted) data.

#### Release signing

- The release APK is signed with a key that the maintainer creates locally
  and keeps backed up. It is never created in CI or in shared storage. The
  Publish workflow signs with it from GitHub secrets and fails without them,
  since Android can't install an unsigned APK.
- The job that has the signing secrets can only read the repository.
  Tagging and creating the release run in a separate job, the only one with
  write access, on the commit that was built.
- Each release publishes the SHA-256 checksum of the APK. It only shows that
  the download is complete; the signature is what Android checks on updates.
- The actions of the workflows are pinned by commit hash. The release is
  created with the `gh` CLI of the runner instead of a third-party action.

### Decisions

Trade-offs that were made on purpose:

- **Shorter existing master passwords still work**, with a reminder after
  each login that opens the list, so nobody is locked out. Only new master
  passwords need 15 characters.
- **The reminder can be turned off** with "Don't remind me": one that comes
  back after every such login gets tapped away unread. The choice is kept in
  the database, encrypted, not as a setting, so that an import or a restore
  of settings can't turn it off for another vault's password, and changing
  the master password turns the reminder on again. It is stored for every
  vault, short password or not, and with a fresh nonce after every login: a
  value only vaults with a short password had, even encrypted, would show in
  a copy of the database which ones do, and one that only changed when
  "Don't remind me" is tapped would show the tap in two copies. The cost is
  that every login writes to the database, so two copies show whether there
  was a login between them.
- **2FA secrets next to the passwords.** They still protect against the most
  common attacks: a service's password database leaking, reused passwords,
  password guessing. They don't protect when the vault itself is opened,
  since then both factors are in it. So the advice is to split by
  importance:
  - Critical accounts get their 2FA in a separate authenticator app with its
    own lock and encrypted backups, or better a passkey or a hardware key:
    the main email (it can reset everything else), the Google or Apple
    account of the phone, the bank, GitHub.
  - Everything else may stay in Passdroid++.
  - After moving a secret, delete it from the Passdroid++ entry.
- **No separate 2FA store inside Passdroid++.** It would need a second
  strong password, its own key, lock and timeout, and changes to the export
  format and a migration. A vault of their own, with another master
  password, already keeps 2FA secrets apart from the passwords, so that
  opening the passwords' vault doesn't open them. Only one vault is open
  at a time, though, so a login with both factors means switching vaults:
  a separate authenticator app gives about the same protection with a lock
  of its own and without the switching.
- **The key stays in the app's memory while the user is logged in**, instead
  of in the Android Keystore: every decryption would go through the
  Keystore, a much larger change. On-demand decryption limits what is
  decrypted at a time instead.
- **Database fields are not authenticated.** Someone who can write the
  database could swap or alter values, but that needs root-level access to
  the app's storage, and backup is off. Part of the "vault format v2" in
  [Open items](#open-items).
- **PBKDF2 instead of Argon2id.** Argon2id is memory-hard and today's first
  choice, but every login would need an amount of memory that fits old phones,
  and changing the key derivation rewrites the whole vault. With the 15
  character minimum, PBKDF2 is adequate. Also part of the "vault format v2".
- **BouncyCastle only for reading other apps' files**, which need Argon2,
  scrypt, OpenPGP, ChaCha20 and Twofish. Without it, moving to Passdroid++
  would mean writing all passwords to a file in the clear first. What
  Passdroid++ stores and exports uses the platform's algorithms alone, so a
  flaw in the library can't weaken it. A native Argon2 library would be faster
  and not bound by the Java heap, but brings binaries for each processor and
  can't run in the unit tests.
- **The autofill service never holds the key**, and answers each request
  with one suggestion without values. The common way, the matching entries
  as datasets, would put their names and passwords into the system process
  before the user picks one.
- **The autofill picker asks** before it fills an entry into an app, or into
  a site its URL doesn't match. Field detection is heuristic, and the header
  and the confirmation keep a wrong fill visible.
- **Autofill never saves** a new login, so no request from another app
  makes Passdroid++ write; only the user's own login for a fill writes, as
  every login does.
- **Web domains only from trusted browsers**, checked by their signing
  certificates, **and no Digital Asset Links**, which would need internet
  access. A web domain from any other app can be claimed, and a WebView's
  host app reads what is filled into it.
- **No compatibility mode** for browsers without native autofill support.
  Chrome and Firefox support autofill services natively.
- **Decrypted values are Java strings**, which can't be wiped from memory.
  That can't be solved on Android; on-demand decryption keeps it to what is
  shown, copied, edited or filled into another app, the 2FA secrets for
  their codes, the URLs the autofill picker matches with the site in a
  trusted browser, an entry copied or moved to another vault, and every
  entry during an export, an import or a change of the key.
  The statistics screen decrypts into byte arrays, which are wiped.

### Open items

Not done, in rough order of value:

1. **zxcvbn strength meter for the master password**, which knows common
   words, patterns and leaked passwords. Needs a library with word lists of
   about 1–2 MB.
2. **"Vault format v2"**: AES-GCM for the database fields with the entry id
   and field name as associated data, and Argon2id instead of PBKDF2, in one
   migration at login. The riskiest kind of change, since it rewrites the
   whole vault. Only with device testing and a fresh export at hand.

Limitations that are not about security are listed in
[Known limitations](#known-limitations).

### Recommendations

- **Delete old exports and backups of the original Passdroid** wherever they
  are (cloud, email). They use the weak legacy key. If one may have leaked,
  **change the master password**, since cracking an old copy reveals it.
- If your master password is shorter than 15 characters, change it. The app
  reminds you after each login with it, except a login to fill another app,
  unless you chose "Don't remind me".
- Move the 2FA secrets of critical accounts to a separate authenticator app
  or to a vault of their own with another master password, or replace them
  with passkeys or hardware keys, then delete them from the vault with the
  passwords.
- Keep encrypted exports as the backup, since Android backup is off.

### Sources

- **PBKDF2 iterations**: OWASP recommends 600,000 iterations for
  PBKDF2-HMAC-SHA256.
  - [OWASP Password Storage Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)
- **Android's BouncyCastle provider**: Android P deprecated asking for it by
  name (`"BC"`), and Android 12 removed many of its algorithms.
  - [Cryptography Changes in Android P](https://android-developers.googleblog.com/2018/03/cryptography-changes-in-android-p.html)
  - [Android 12 behavior changes: BouncyCastle implementation removed](https://developer.android.com/about/versions/12/behavior-changes-all)
- **`allowBackup="false"`** turns off cloud backup also for apps targeting
  Android 12 and later; on some devices device-to-device transfer can't be
  turned off.
  - [`<application>` manifest element](https://developer.android.com/guide/topics/manifest/application-element)
- **NIST SP 800-63B-4** (August 2025): at least 15 characters for a password
  that is the only factor, at least 8 with another factor, no composition
  rules, a check against leaked and common passwords, at least 64 characters
  allowed, no forced periodic changes. From secondary sources; the final
  text was not checked directly.
  - [NIST SP 800-63B-4: Deciphering the New Password Security Standard](https://www.sakimura.org/en/2025/10/7710/)
  - [NIST SP 800-63B Rev 4 (Enzoic)](https://www.enzoic.com/blog/nist-sp-800-63b-rev4/)
  - [NIST Recommends Some Common-Sense Password Rules (Schneier)](https://www.schneier.com/blog/archives/2024/09/nist-recommends-some-common-sense-password-rules.html)

## Tests

Local JVM unit tests (`./gradlew testDebugUnitTest`):

| Class | Covers |
|---|---|
| `FileExportImportTest` | Cleartext, `sq2` and `sqt` round trips with awkward values (`]]>`, `<!DOCTYPE` in values, Unicode); cleartext in UTF-8; an entry without a system refused, a field that didn't decrypt left out; invalid characters; DTD rejection, also behind a comment and in UTF-16; files without some fields; pins carried by an export and an import, a file of an earlier format or with another value for the pin importing unpinned; settings; wrong key, modified file, unreasonable iteration count; a wrong key told apart from a file that can't be imported; format versions of older files, files of each older format, newer and invalid versions; the vault's settings in `<vault-settings>`, apart from the app's, in the clear and encrypted; elements a version doesn't know skipped; tags carried by an export and an import, normalized by the import, none from a file of an earlier format; an export told apart from another password manager's, also after a byte order mark and whitespace, and the format and the skipped items of the latter; an authenticator app's export; another app's encrypted export, which has its format before it is opened (`getEncryptedFormat()`) and takes another password after a wrong one, told apart from other files; a file with an entry too large to be loaded again refused, in the clear, `sq2`, `sqt` and another password manager's, not as a wrong key |
| `ThirdPartyImporterTest` | The entry made of another password manager's item: every field set, the system without a name, the first URL with a host, or the first web address if none has one, not a login in a URL as the system, Android links, the first valid 2FA secret, the note with the other values, a passkey, folders and tags with commas, the vault as a tag only with several, the date in local time; ISO 8601 times; JSON nulls, lists and numbers; the entry of an authenticator app's account (`forTotp()`); the file with the entries in a ZIP file; a byte order mark; unknown headers, JSON objects and texts, damaged JSON, other encodings, encrypted files inside others, ZIP files without an export and files with nothing to import, or without a 2FA secret, refused, without text of the file or a cause in the error; the files `findEncrypted()` doesn't take for encrypted, and Bitwarden's export for one account refused |
| `CsvImporterTest` | The CSV format of each password manager, also its older headers, with its own rules, e.g. Proton's types, LastPass's secure notes and KeePass's backslashes; columns in any order and case, unknown and repeated ones in the note; missing and empty values at the end; records with too many values and damaged quotes refused |
| `BitwardenJsonImporterTest` | Bitwarden's JSON export: logins and notes with every field, folders, an organization's collections, nulls, other types counted, the trash left out |
| `OnePasswordImporterTest` | 1Password's 1PUX data: a login with every field, the username, password and URL of the other categories, passwords without a place of their own, every type of value as text, other categories counted, the vaults as tags, nulls |
| `ProtonPassImporterTest` | Proton Pass's JSON export: a login with every field, the username of older files, notes, Wi-Fis and custom items, other types counted, the trash left out, folders with their path, also one inside itself, the vaults as tags, nulls |
| `AegisImporterTest` | Aegis's JSON export: every field, the default settings stored as the key alone and others as a URI, groups with commas and the one of older files, no issuer, nulls, other types, settings without codes and damaged ones counted |
| `TwoFasImporterTest` | 2FAS's backup file: every field, older files without a type, a service without a name, nulls, other types, settings without codes and damaged ones counted |
| `GoogleAuthMigrationTest` | The export QR codes of Google Authenticator, built field by field, and an example from elsewhere: ten accounts, the issuer in front of the account, the settings of the codes, accounts without codes counted, the missing codes of one and of several exports (`countMissing()`), unknown fields skipped, a `+` and missing padding in the base64 data; other texts and damaged data refused |
| `EncryptedExportTest` | What other apps' encrypted exports have in common: any exception but a `FileImporterException`, and too little memory, is an error of the file, not a wrong password, without a cause |
| `BitwardenEncryptedExportTest` | Bitwarden's password protected export: files with PBKDF2 and Argon2id, the salt as text, any password, a wrong one, damage at every byte and files cut off anywhere, settings at their limits and unknown ones, content that can't be imported |
| `AegisEncryptedExportTest` | Aegis's encrypted export: a file of Aegis, any of several passwords, a slot for a fingerprint skipped, a wrong password, damage at every byte and files cut off anywhere, settings at their limits, no slot for a password and too many, no 2FA secret to import |
| `ProtonEncryptedExportTest` | Proton Pass's export encrypted with PGP: files of the library Proton uses, with the S2K of today and with Argon2, the message in a ZIP file, 3000 wrong passwords, compressed content, damage at every byte and files cut off anywhere, content over the limit, data without integrity protection and an Argon2 memory over the limit refused |
| `KdbxDatabaseTest` | KeePass databases of KeePass, KeePassXC and another program, with every cipher and key derivation, attachments, a history and a recycle bin; a wrong password, and the note on key files; other versions refused; damage at every byte and files cut off anywhere; content that isn't valid, attachments and content over their limits; settings at their limits, unknown and missing ones |
| `KdbxXmlImporterTest` | The XML in a KeePass database: every field, groups as folders, the recycle bin and the history left out, protected values in one stream, the 2FA secret in every notation, with settings, and unusable ones in the note, no private key of a passkey left, times, a document type declaration refused |
| `ForeignCryptoTest` | Argon2 against hashes of the reference implementation, scrypt against RFC 7914, HKDF-Expand against RFC 5869, ChaCha20 against RFC 8439, AES-KDF against the repeated encryption, each limit just inside and just outside |
| `ZipEntryReaderTest` | Stored and deflated entries, also after attachments over the limit, a stored one with its size after the data; no such entry; files that are cut off, damaged, encrypted, of ZIP64 or no ZIP file refused; an entry over the limit refused, also if the header has a smaller size |
| `CsvParserTest` | Records ended by any line break, also `\r\r\n`; quoted values with commas, doubled quotes and line breaks; a quote inside an unquoted value; empty records skipped; quotes escaped with backslashes; the line each record starts on; a quoted value that never ends or goes on after its closing quote refused, with its line; the first record read alone |
| `MasterKeyTest` | PBKDF2 against the RFC 7914 vectors, empty and long passwords, UTF-8, create/unlock, random salts, legacy records, damaged legacy records, malformed records, iteration counts out of range, minimum length |
| `Base64Test` | The vectors of RFC 4648, round trips, also of 1 MB in linear time, empty and truncated input rejected |
| `PasswordEntryTest` | Reading and writing entries compatible with BouncyCastle, the zero IV and ECB conversions, on-demand decryption, decrypted copies, old entries without the newer fields; damaged fields (`canDecrypt()`, `isDecrypted()`), `isEncrypted()` with and without a key; `encryptedLength()` against the encrypted values, with characters of 1 to 4 bytes in UTF-8 and `null` fields, and the largest entry (`isTooLarge()`); copies encrypted with another key (`encryptedCopy()`): every field and the pin, pinned and not, decrypt with it and not with the old key, the newer fields of an old entry stay `null`, except the pin and the tags, none of a damaged entry or without a new key, the entry left as it is, and no decrypted value in the copy; decrypted entries encrypted with a key (`toEncrypted()`): every field, the pin and the tags decrypt with it, no id and no decrypted value in the new entry, the entry left as it is, without encrypted values, also for a second key, and none without a key or of an entry that is too large; tags as a list field, damaged ones, always written, and `encryptNoTags()`, with its own IV for each value; the pin through `encryptAll()` and `decryptListFields()`, always written with a length that doesn't tell, missing or damaged, and `encryptPinned()`, with its own IV for each value; the list order with damaged entries and no username, with pinned entries first, also one whose system didn't decrypt, the same order in a Turkish locale; the search match (`matchesSearch()`): part of the system, username, email or a tag in any case, every entry for an empty search, not a field that is `null` or didn't decrypt, the same in a Turkish locale |
| `TotpTest` | RFC 6238 vectors, the period a time is in, key formats, URI parameters, invalid secrets, equal secrets in any notation, what is stored for a scan, issuer and account, URIs for QR codes and with settings (`toUri()`), base32 encoded and decoded |
| `TotpMergeTest` | What bringing in 2FA secrets changes: the entry with the same username or email gets the secret, ignoring case and spaces, also in a Turkish locale; a new entry for another account, several entries of the account, one with another or an invalid secret, and an account on one side only; a secret the vault has under another name or as a URI, and one that is twice in the export, left out; two secrets for one entry; the note below the entry's own, once; the other fields untouched; damaged entries |
| `QrDecoderTest` | Decoding images and luminance data, light on dark codes, an export code of ten accounts in a frame of the scanner's size, no code, encoder round trip |
| `PasswordStrengthTest` | Bits and ratings |
| `PasswordGeneratorTest` | Lengths, the characters of each set, an unknown set, two passwords differ |
| `SessionTest` | Both kinds of logout wipe the key; logout listeners get the key before it is wiped, a failing one doesn't stop the logout, and none is called without a key; the same login (`isSameLogin()`) until the logout, also with a new key, and not after another login or in a later process; a timeout is due after a logout, not right after a login |
| `ShortPasswordReminderTest` | The reminder setting encrypted and decrypted, both values of the same length, a fresh nonce each time; not with another key or without one; modified, truncated and other text, other values and other associated data rejected |
| `PasswordModelTest` | The entries an import adds (`findNew()`): not one with the same values, also when the pin, the tags or the date differ or a value is `null` instead of empty; one that differs in any other value, or whose equal in the vault is damaged, and equal ones of one file |
| `TagsTest` | Tags trimmed, empty ones and repeats dropped, ignoring case and keeping the first spelling, also in a Turkish locale; no tags and `null`; Unicode; the tags of a text (`split()`) |
| `EntryDraftTest` | Drafts encoded and decoded with empty fields and both kinds of entry id, other text and another number of fields rejected; a `v1` draft read without tags; encrypted and decrypted, not with another key or without one; none of values too large to be loaded again; editor values compared field by field |
| `DateFieldTest` | Dates with and without a time, invalid values, the year-month-day format |
| `StatisticsTest` | Entries as the list has them: no entries; every field counted, but not one that is `null`, empty, only spaces or damaged, while any other character counts, as for `String.trim()`; the password, 2FA secret, note, URL and date not decrypted into the entry; different emails ignoring case and spaces, also in a Turkish locale, different usernames ignoring only spaces; entries with tags and the different tags, ignoring case, also in a Turkish locale, not empty or damaged tags; reused passwords and the entries using them, compared exactly; pinned entries, not an unpinned or damaged pin |
| `DbMigrationTest` | Data versions of databases that stored the app version, invalid versions |
| `VersionTest` | Equal versions have equal hash codes |
| `SettingsBackupTest` | The settings an import changes: only differing values, in the order of the settings screen, unknown settings ignored; every exported setting in `ORDER`, with a title and, for a list, labels; the current vault neither exported nor imported; the start view no app setting |
| `StringResourcesTest` | No line in `res/values*` ends with a backslash, see [Adding a string](#adding-a-string) |
| `FieldClassifierTest` | The login fields of a native form and of a web form described by HTML info only, by hints, input types and `autocomplete`; email fields, and the value of a login field (`loginValue()`): an email field's email, else the username, any other's username, else the email, none without either; a password page alone and a login page alone; a new password skipped; the nearest login field before a password field, not a newsletter's email field above the form, else the text field before it, else a login field after it, and without a password field the first login field; ids and hints like a login; a search box alone and no fields give none; `search` only at the start of a word, so not in `researcher_id`, and outweighed by a login hint or `autocomplete` but not by HTML `type=search`; the web domain of the fields, and fields on two sites |
| `UrlMatchTest` | Hosts with and without a scheme, `www.`, case, a port, a path and a trailing dot, also in a Turkish locale; subdomains match; `evilexample.com`, `example.com.evil.net` and a bare `com` don't; a host of one label matches only itself; no host |
| `TrustedBrowsersTest` | Every fingerprint is 32 bytes of hex, no duplicate packages, the fingerprint of a package |
| `VaultsTest` | The file of each vault and the vault of each file, `password.db` for the default vault; journals, the files of the write-ahead log and other names are no vaults; the Keystore key of each vault, the default vault's that of the versions with one vault; new ids random and of the right form; names without the spaces around them, and none left; the vault after and before another (`neighbor()`), wrapping around at the ends, with two vaults the other either way, none with one vault or for a vault not in the list; ids, and texts that aren't one; the start view of a stored value, the entries for any but `codes`; the vault's settings an import takes (`validSettings()`): the start view with an allowed value, never another attribute of the vault, none without settings; the vault's settings an import would change (`changes()`): only an allowed value that differs, never another attribute, none without settings; those a restore changes in a new vault (`newSettings()`): the start view of a backup with `codes`, none of one with `entries` or without settings |
| `VaultShortcutsTest` | What a tap on a vault's shortcut does (`actionFor()`): the vault gone, logged into it, logged into another one, logged out with it current or not; the id of each vault's shortcut |

org.json (`org.json:json`) is only a test dependency, in place of the
platform's `org.json`, which is a stub in the tests. The two differ in
details, e.g. `optString()` returns the text `null` for a JSON null on
Android, so JSON values are read with `ThirdPartyImporter.string()`. Of
BouncyCastle, only the tests use the provider, to check that the default
provider reads and writes what the BouncyCastle provider wrote. The encrypted
exports the tests read, made by the other apps themselves where there are
some, are in `app/src/test/resources/com/kodholken/passdroid/`; `SOURCES.md`
there says where each is from, and its password. There are no instrumented
tests; screens, the code that reads and writes the SQLite database (e.g. the
migrations and the fill of the empty pins and tags), the Keystore, the camera,
the clipboard, and the autofill service and its screens are only tested by
hand, see [Manual tests](#manual-tests).

Lint runs in CI (`lintDebug`) and must have no errors.

### Manual tests

What the unit tests don't cover, worth checking on a device before a
release:

- Log in, turn the screen off and on, log in again: no second logout.
- With "Log out on close" at 30 seconds, log in, open the recent apps from
  the list and swipe the app away, open it again, log in and stay on the
  list for 2 minutes, past the alarm the list set when it paused (30
  seconds and Android's window of up to 22.5 seconds): no logout. The same
  with the build installed over itself (`adb install -r`) in place of the
  swipe. `adb logcat -s Passdroid` shows an ignored timeout broadcast, or
  none if the alarm was cancelled first.
- On a fresh install, Back on the welcome screen leaves the app, and
  opening it again shows the welcome screen. On the login screen Back also
  leaves the app.
- With the app closed, i.e. not in the recent apps, start a debug build with
  `adb shell am start -n com.jurakovic.passdroid.debug/com.kodholken.passdroid.MainActivity`,
  go home and tap its icon: there is one login screen, and Back leaves the
  app. The same once logged in, with "Log out on close" off and an entry
  open: the icon returns to that entry.
- On the login screen, a screenshot is refused or black, and the recent
  apps show a blank preview. Logging in with the password and with the
  fingerprint still works. After a wrong password the field is empty, with
  the cursor in it.
- On a fresh install, or after clearing the app's data, restore from the
  welcome screen:
  - an encrypted export whose app settings differ from the defaults, with
    its password: the screen asks whether to apply them, listing them,
    before "Use the backup's password?". With "Apply", keeping the
    password: the list says how many entries were restored and which
    settings changed, and logging out and in again works with that
    password. A wrong password asks again, Cancel returns to the welcome
    screen;
  - the same with "Keep current": the settings keep their defaults, and
    the list's message names no app setting. Either way the list opens
    with the backup's screen after login;
  - with the system's light theme, a backup with the dark theme, with
    "Apply": the question lists the settings in the colors of the light
    theme, and the list's message, in the dark theme, in those of the dark
    one, its old values in a grey readable there. The same with the
    system's dark theme and a backup with the light theme;
  - an unencrypted export with such settings asks the same, and then the
    notice shows; a backup with the default settings asks nothing. Going
    home while the question is open drops the restore, and the button
    reads "Restore from a backup". After "Delete this vault" of the last
    vault, which keeps the app's settings, the question lists what differs
    from them;
  - an encrypted export, choosing a new password: the notice names the file
    and the number of entries; a too short or mismatched password is
    refused as in a setup; afterwards only the new password logs in, and a
    new encrypted export opens with it;
  - an unencrypted export: the list asks whether to delete the file, and
    both answers work;
  - an export of the original Passdroid, with its password and a new
    master password: the entries are there;
  - keeping a backup password shorter than 15 characters: the reminder
    follows the list's message;
  - an export of a vault set to "Screen after login: 2FA codes", encrypted
    keeping its password and in the clear with a new one: the list opens
    with the 2FA codes, its message lists "Screen after login" with "2FA
    codes" and "was Entries", before the app's settings when "Apply" was
    chosen, and Settings shows "2FA codes". A backup of the previous
    release opens with the entries, and its message doesn't name the
    screen after login;
  - a pending restore survives a rotation; going home and back drops it,
    with the notice, and the button reads "Restore from a backup" again;
  - a file that isn't an export shows the read error, and the screen still
    works. A setup without a restore works as before.
- Import an `sq2` export made with an earlier master password: the screen
  says that the file is encrypted with another master password, and
  "Enter password" opens the password screen, whose Cancel returns to the
  import screen. A wrong password shows the failure. The right one shows
  the number of entries, also after a rotation without asking for the
  password again, and the import works.
- With the default settings, pick a file to import, leave the app while
  the screen shows the number of entries and come back after 10 seconds:
  the login screen shows, and nothing was imported.
- Export over an existing, longer export file and import it again.
- Export with "Encrypt the exported file" checked: the file picker opens
  right away. Unchecked: the master password dialog appears; Cancel stops,
  a wrong password shows a message and the dialog again, and the right one
  opens the file picker and the export works. A screenshot of the dialog is
  refused, and the keyboard offers no suggestions. After the first login of
  a legacy database (its key upgraded), the right password is still
  accepted.
- In a test vault with a damaged entry (see below), export over a longer
  existing file: Cancel in the damaged entries dialog leaves the file as it
  was, and Export anyway writes a file that imports with the intact fields.
  With a temporary `throw` in `FileExportActivity.buildExport()` (a local
  build, not committed), an export over an existing file keeps its
  content.
- Export encrypted and in the clear, change "Log out on close", the logout
  delay, the clipboard clearing, the theme and "Screen after login", add
  an entry, and import the encrypted export from Settings: the screen names
  the file and its number of entries, then the ticked box "Also set this
  vault's settings" lists "Screen after login", and the ticked box "Also
  apply the app's settings" lists the four app settings. Each setting
  shows its title in bold and under it, indented, its new value in the
  accent color and "was" with its old value in grey, readable in the light
  and the dark theme, and a long one wraps without breaking a change. The
  check boxes' headings and the titles stand out from the grey old values.
  Untick either box: a rotation keeps both boxes and their ticks. Tick it
  again and import: the entries are those of the file, the message lists
  those five the same way, "Screen after login" first, and back on
  Settings the check boxes, the summaries and the theme are the imported
  ones. Back on the message instead of OK leaves the import screen with
  Import turned off and no box. Importing the same file again shows no box
  and lists no settings, nor does an export of the original Passdroid,
  which imports its entries and leaves "Screen after login" as it is.
  Repeat the changes and import with the app's box unticked: the entries
  and "Screen after login" are the file's, the four keep their values, and
  the message names only "Screen after login". Repeat them again and
  import with the vault's box unticked: "Screen after login" keeps its
  value and the message names only the four. The export in the clear does
  the same, then offers to delete the file, also after an import with a
  box unticked.
- Import from another password manager, with a made-up file of each format in
  [Importing from other password
  managers](#importing-from-other-password-managers), exported from the app
  itself where you have it, with a tag or a folder, a favorite and a 2FA
  secret where the format has them, and for Bitwarden's JSON, 1PUX and Proton
  Pass also a card:
  - into a vault with entries: the screen names the file, the format and the
    number of entries, says that they are added except those the vault has,
    and how many items can't be imported. It shows no box. A rotation keeps
    all that. Import: the message says how many were added, the vault's own
    entries are still there, and the new ones have their tags, pins and 2FA
    codes. It offers to delete the file, and both answers work;
  - importing the same file again says that 0 entries were added and how
    many were already in the vault, also after changing the pin or the tags
    of one of them. After changing the password of one, 1 is added;
  - on the welcome screen of a fresh install, "Restore from a backup" with
    such a file: the notice names it, the number of entries and that of the
    items that can't be imported. With a new master password the list opens
    with the entries, says how many were restored and asks whether to delete
    the file;
  - a CSV file with another header, an image, an empty text file and
    Bitwarden's encrypted JSON with the export type "Account restricted" are
    refused, on both screens. The error of the first names the supported apps,
    and that of a JSON file cut off in the middle, also in `adb logcat`, has
    none of its text;
  - a `.1pux` file and Bitwarden's ZIP export, each with more than 10 MB of
    attachments, can be imported, on both screens, and so can Proton Pass's
    ZIP export. A ZIP file of something else and one cut off in the middle are
    refused. One picked from a cloud storage app is imported too, or refused
    with a read error;
  - once with the release build, which R8 shrinks.
- Import an entry that is too large to be loaded again, into a test vault you
  delete afterwards. This makes a CSV file whose second line has a note of
  1.6 million characters:

  ```
  python3 -c "print('name,url,username,password,note\nBig,https://big.example,u,p,' + 'x' * 1600000)" > big.csv
  ```

  - the import screen says that an entry has more than 1.5 MB of text, also
    after a rotation, and Import is turned off. After a logout and a login the
    list shows the entries the vault had;
  - on the welcome screen of a fresh install, "Restore from a backup" shows
    the same error, and the screen still works;
  - with 1400000 in place of 1600000 the file is imported without a noticeable
    wait, and after a logout and a login the list shows the entry;
  - with 1499000 in place of 1600000 the file is imported too. Edit that
    entry, paste 1,000 more characters into its note and save: the screen says
    that it has more than 1.5 MB of text and stays open. After a logout and a
    login no draft is offered. Adding an entry with such a note is refused the
    same way;
  - once on Android 7 or 8, where loading a row that is too large fails with
    another exception.
- Import another app's encrypted export: Bitwarden's JSON with the export type
  "Password protected", Proton Pass's export encrypted with PGP, as the ZIP
  file it is, and a KeePass database of KeePass or KeePassXC, with a tag, a
  group, a 2FA secret and an attachment, from your own account or from the
  test files (see [Tests](#tests)):
  - the import screen names the file and the format and says that it is
    encrypted with a password, right away, without trying the master password.
    "Enter password" asks for the password of this file. A wrong password
    shows the failure. The right one shows what the file in the clear would,
    also after a rotation without asking again, and Import adds the entries,
    without an offer to delete the file;
  - on the welcome screen of a fresh install, "Restore from a backup" asks for
    the password of the file and names the format; a wrong one asks again.
    There is no question whether to keep the password: the notice shows, and
    the vault opens with a new master password only;
  - a file with an Argon2 memory of 1024 MiB, e.g. a test file with
    `kdfMemory` changed, is refused on both screens without asking for a
    password, and the error says to lower the memory;
  - a KeePass database with 64 MiB of memory and about 20 iterations of
    Argon2, as KeePassXC mostly sets them, opens on an old phone too, with the
    progress dialog showing meanwhile;
  - after a wrong password for a KeePass database, both screens also say that
    one with a key file can't be imported. One in the KDBX 3 format is refused
    without asking for a password, with the advice to save it as KDBX 4;
  - Passdroid++'s own encrypted exports, with the current and an earlier
    master password, import as before;
  - once with the release build.
- Import from Aegis and 2FAS, exported from the apps themselves where you
  have them, into a vault with the entries GitHub/alice, with a password,
  tags, a pin and no 2FA secret, and GitHub/bob with a 2FA secret. The file
  has accounts for GitHub/alice, GitHub/bob with another secret, one the
  vault doesn't have and a counter-based one:
  - the screen names the file, the format and 3 accounts, and below it 1
    added to entries of the vault, 2 new entries and 1 that can't be
    imported, also after a rotation. It shows no box;
  - Import: the message has the same numbers and offers to delete the file,
    and both answers work. Alice's entry has the code the other app shows,
    and its password, tags and pin as before, bob's its own secret, and the
    new ones the groups as tags;
  - importing the same file again shows 3 already in the vault and 1 that
    can't be imported, also after renaming one of the entries, and changes
    nothing;
  - on the welcome screen of a fresh install, "Restore from a backup" with
    the file: the notice says 3 entries and 1 that can't be imported, and the
    vault has the three;
  - the encrypted export of 2FAS is refused, on both screens. That of Aegis
    gives the same numbers and entries as the one in the clear once its
    password is entered, but isn't offered to be deleted;
  - once with the release build.
- Import from Google Authenticator, in Settings → Import / Export, with an
  export of more than ten accounts from the app itself, so of several QR
  codes, into a vault as for Aegis and 2FAS:
  - scan the first code with the camera: the screen shows 1 code read, what
    an import would change and how many codes are missing. The same code again
    changes nothing, and a toast says that it was read already. Read the
    second one from a photo. A rotation keeps all that. With the last code,
    the line with the missing ones is gone;
  - Import with a code missing: the message has the same numbers and says to
    delete the images, and OK and Back both close the screen. The entries
    have the codes Google Authenticator shows. Then scan all codes: only the
    accounts of the missing one are new;
  - a setup QR code is refused, in the scanner with a hint, from an image
    with a message;
  - with the default settings, leave the app for 10 seconds while codes are
    collected: after the login, the screen is gone, and opened again it has
    no codes and nothing was imported;
  - once with the release build.
- Export a vault without entries and import the file into another vault:
  the screen says that it contains no entries, Import stays disabled, and
  the vault keeps its entries.
- Copy a password, wait about a minute: the clipboard is empty. Copy a
  password, copy text in another app and come back within the minute: the
  text is kept. The same for an entry's note, which on Android 13 and later
  is hidden in the clipboard preview, and before shows "Copied to
  clipboard". A copied username shows in the preview, isn't cleared, and
  cancels the clearing of a password copied before.
- Open an entry: show and copy the password and the 2FA secret. Edit it and
  give it a note of several lines, which shows the same on the entry screen
  and after an export and import; view it again, delete it. Copy a password
  with a long press in the list, also while searching. Turn "Tap to copy"
  off and open an entry: a tap copies nothing, a long press copies, asking
  first for the password and the 2FA secret; the URL still opens with a tap.
- Pull the list down at its top, also while searching: it stops at the
  first entry, with no gap above it and no text behind it.
- Open the search: the field fills the action bar, without an x. Type: the
  x appears. Tap it: the field is empty and keeps the keyboard, all entries
  show, and the x is gone. Edit or delete an entry found by a search and go
  back: the list is still filtered. The same on the 2FA codes screen, whose
  search finds the codes by system, username, email and tags. Switch between
  the entries and the codes while searching: the other view is filtered by
  the same text.
- Add an entry with a 2FA secret and the tags `Work, bank,,work`, with a
  space before and after them: its screen shows `Work, bank` between the
  date and the note, and a tap on them copies nothing. An entry without tags
  shows no Tags row. Search `bank`, `BANK` and `wor`, in the list, on the
  2FA codes screen and in the autofill picker: the entry is found. Clear the
  search: all entries again. Edit the tags and save: the entry screen shows
  the change. Enough tags for several lines wrap there. Back after changing
  only the tags asks to discard.
- Open the 2FA codes screen with the clock icon in the list, with "Display
  username" on and off: the action bar has "Passdroid++", below it "2FA
  codes" (for more than one vault, see the vaults below), the search, the
  list icon and the menu (Add Password, Password Generator, Statistics,
  Settings, About, Logout), and the codes change when the bar runs out. A
  code with another period, e.g. an `otpauth://totp/` secret with
  `period=60`, counts its seconds down and changes when they run out. A
  rotation and a theme change keep the codes; Font size and "Display
  username", changed from its menu, apply on return from Settings. With more
  codes than fit, scroll down, open one by a long press and go back, then
  open Settings and go back: the codes stay where they were. A vault without
  2FA secrets shows the text that there are none, and no bar. Back closes the
  search, then returns to the entries, as does the list icon; Back on the
  entries asks whether to log out. A logout by the timeout or by turning the
  screen off while the codes are shown shows the login screen.
- Open Statistics from the list menu: the numbers match the entries. Add an
  entry with the password of another entry and go back to Statistics:
  Entries, Passwords and Reused passwords have changed, Tags has the entries
  with tags and the different tags, and Pinned follows the pins. In a vault
  without entries it shows only Entries, 0. A screenshot of it is refused,
  and it logs out like the other screens.
- Pin an entry from its screen, opened from the list: back on the list it is
  first, with the pin icon, and on the 2FA codes screen too if it has a 2FA
  secret. Pin a second one: both are first, in the usual order between
  them. Unpin one from the 2FA codes screen, opened by a long press on its
  row: both lists put it back in place. A search shows a pinned match before
  the other matches. Edit a pinned entry and save: it stays pinned. The menu
  says "Unpin" for a pinned entry and "Pin to top" otherwise, also after a
  rotation and for an entry with a damaged field. Export, change the pins
  and import the export: the exported pins are back. Change the master
  password: the pins stay. In portrait, pin an entry whose system and
  username or email don't fit on one line: the text wraps, and the icon
  stays at the end of the row, beside the first line.
- Scan a setup QR code with the camera and from a screenshot, on the add and
  the edit screen. An export QR code of an authenticator app shows where to
  import it, in the hint of the scanner and in a message for an image.
- Show a 2FA secret as a QR code and scan it with an authenticator app:
  same codes.
- Edit an entry, clear the system name and save: it is refused.
- On the add and the edit screen, Back without changes closes at once. With
  a change it asks first: Keep editing keeps the change, Discard closes the
  screen. A rotation with changes asks nothing.
- With the default settings (logout after 5 seconds), on the add screen
  type a system and tags and generate a password, then switch to another app
  for 10 seconds and come back: the login screen. After the login the list
  offers the unsaved entry by its system and time; Continue shows the values,
  the tags as they were typed, and Save stores them. The same on the edit
  screen opens that entry with the changes, and Discard leaves the entry as
  it was. Turning the screen off with the editor in front, then logging in,
  offers the draft too. Without changes, or after Back and Discard, nothing
  is offered.
- With the developer option "Don't keep activities" on and "Log out on
  close" off, on Android 14 or later, on the add screen type a system and a
  note and generate a password, then switch to another app, after half a
  minute turn the screen off for a minute, and come back: the login screen.
  After the login the list offers the unsaved entry, and Continue shows the
  note and the generated password too. The same with a changed password on
  the edit screen.
- In a debug build, open an entry's edit screen and change the password,
  then make the database read-only with
  `adb shell run-as com.jurakovic.passdroid.debug chmod 400 databases/password.db`.
  Save: a message says the entry wasn't saved, and the screen keeps the
  change. Delete on the entry screen: its message, and the entry stays. The
  same on the add screen. After `chmod 600` again, Save closes the screen
  and the entry screen shows the change.
- Damage two entries of a test vault in a debug build: in
  `adb shell run-as com.jurakovic.passdroid.debug sqlite3 databases/password.db`,
  replace the fifth character from the end of one entry's `system` and of
  another's `password` with a different one (e.g. `A` with `z`). That
  character is in the last block and fully used, while the low bits of the
  one before a trailing `=` are ignored, so changing that one may change
  nothing. Log in: the list loads with "(can't decrypt)" first. Both
  entries open with the notice and without Edit, show what did decrypt, and
  can be deleted. A search still finds the other entries, also typed with
  "I" or "i". (About once in 256 the damaged value still passes the padding
  check and shows as garbage; then change another character.)
- Pick the date of an entry, then "No time" in the time picker: the editor
  and the entry screen show the date alone. Pick a new date and cancel the
  time picker: the time the date had stays, or no time if it had none.
- Export an entry whose note contains `<!DOCTYPE html>`, then import the
  file again.
- Set up or change the master password with fewer than 15 characters: the
  note below the field counts the missing characters, and the password is
  refused. Log in with an existing short one: the reminder appears, also
  again after a rotation. After Later it comes back at the next login;
  after "Don't remind me" it doesn't, also not after a restart of the app.
  In a debug build, in
  `adb shell run-as com.jurakovic.passdroid.debug sqlite3 databases/password.db`,
  `SELECT value FROM system WHERE attribute = 'short_password_reminder';`
  gives 40 characters after each login, different each time, also for a
  vault with a long master password and after a login to fill a login into
  another app.
- Set Font to Monospace, then to Default. On the change password screen, a
  password shown with the eye button is in Roboto Mono, then in the default
  font, and so is the hint of the master password dialog before an
  unencrypted export. Font size doesn't change these fields. Change Font in
  the settings and log out: the last character typed in the login field,
  shown for a moment while the system's "Show passwords" setting is on, is
  in the font chosen. On a fresh install the setup screen has the default
  font; with Font set to Monospace, the screen of Settings → "Add vault…"
  has Roboto Mono.
- On the setup and the change password screen, each eye button shows and
  hides only its field, the cursor stays where it was, and the keyboard
  offers no suggestions while a field is shown. After a rotation all fields
  are hidden and keep their text. On the setup screen a screenshot is
  refused, and the recent apps show a blank preview.
- Rotate the add and the edit screen twice with text typed into every
  field: every value stays, also the hidden password and 2FA secret. The
  same for the master password fields of the login, setup, change password
  and import password screens.
- On Android 14 or earlier, and on 15 or later, pick an encrypted Aegis file
  to import, "Enter password", and tap the field: the panel moves up into the
  space above the keyboard, and OK and Cancel are visible and work while the
  keyboard is open. The same with an `sq2` export made with an earlier master
  password, whose text is longer. With the largest font and display size of
  the system, the panel scrolls to the buttons.
- With the keyboard open, both buttons are visible in the dialogs with a text
  field: those of an unencrypted export, of deleting and renaming a vault, of
  copying an entry to another vault, and of a restore, on the welcome screen
  and into a vault that is added, there also after a wrong password for a
  KeePass database, whose text is the longest, and for a vault without a name
  in "Use the backup's password?", with a backup password shorter than 15
  characters.
- With the developer option "Don't keep activities" on, open the generator
  from the add screen with every field filled in and go back: the system,
  username, email, URL, date and tags are back, the password, 2FA secret and
  note are empty, since they aren't in the saved state.
- Turn fingerprint unlock on and off, log in with it.
- Settings shows the groups `Vault "<name>"`, with the name of the vault
  logged into ("Vault name", "Screen after login", "Add to home screen",
  "Change master password", "Unlock with fingerprint", "Import / Export",
  "Delete this vault"), App ("Add vault…", "Autofill service"), "Logout and clipboard"
  ("Log out on close", "Logout delay", "Log out when the screen turns off",
  "Tap to copy", "Auto clear clipboard") and Appearance ("Display
  username", "Theme", "Font", "Font size", "Date format"). "Import /
  Export" opens its sub-screen, and "Delete this vault" → "Export first"
  opens the export. With "Log out on close" off, "Logout delay" is greyed
  out. On Android 7.x the vault's group has no "Add to home screen", and the
  App group has only "Add vault…". An import that changes the app's settings
  lists them in the order of the screen.
- Vaults, in a debug build installed over the previous release, with a
  vault that has fingerprint unlock on:
  - The login, the entries and fingerprint unlock work as before, and the
    login screen has no vault button: it looks as it did before there were
    vaults.
  - Settings → "Add vault…", the first item of the App group: the screen
    asks for a name. No name, the name of the vault logged into (also in
    another case, and "Default"), and a short or mismatched password are
    refused. A screenshot is refused, the keyboard offers no suggestions,
    and a rotation keeps the name. Back returns to Settings, and
    `adb shell run-as com.jurakovic.passdroid.debug ls databases` shows no
    new file. Continue returns to Settings with "Vault "<name>" added",
    still logged into the same vault: "Vault name" shows its name, and back
    on the list are its entries, now with its name as the subtitle. Open an
    entry: "Copy to vault…" lists the new vault, and a copy into it with
    the new master password works.
  - With the default settings, stay on the screen of Settings → "Add
    vault…" for 30 seconds: no logout. A logout after the timeout, and one
    by turning the screen off, while that screen is open, and one by
    turning the screen off while "Creating key…" runs: the screen, Settings
    and the list close, the login screen shows, and `ls databases` shows no
    new file. The same when the app is left right after Continue, on a
    device where "Creating key…" takes longer than the logout delay
    (likelier on Android 7.0 and 7.1, which derive the key in Java), and
    opened again once it is over, whichever came first: the timeout
    broadcast ("Timeout broadcast: logout" in `adb logcat -s Passdroid`) or
    the key ("Logout: the logout delay passed while the key was derived").
  - Restore a backup into a vault added in Settings → "Add vault…":
    - Without a name, "Restore from a backup" opens the file picker. With an
      export in the clear, type only a master password and tap Continue: a
      message asks for a name, with the name of another vault it says that
      there is one already, and either way the backup still waits. With a free
      name Continue adds the vault.
    - An encrypted export, picked once without a name on the screen and once
      with that of another vault: "Use the backup's password?" says so and has
      a field for the name, with the name on the screen in it, and the
      keyboard is open. "Use it" without a name, and with a taken one, shows
      the same messages, and below them the question stays open with the text
      typed. With a free name it adds the vault under that name, and it opens
      with the backup's password. "Choose a new one" leaves the name typed
      there on the screen, and so does Back, with the cursor at its end when
      the screen's name field had it. A screenshot of the question is
      refused, and the keyboard offers no suggestions. With a free name typed
      on the screen first, the question has no field.
    - With that question open and a name typed there, a rotation closes it,
      and the backup waits for a new master password, with that name on the
      screen. Going home closes it too and drops the backup.
    - An encrypted export, keeping its password, and one in the clear of a
      vault set to "Screen after login: 2FA codes", with a new password: a
      dialog titled "Vault "<name>" added" says how many entries were
      restored, and for the file in the clear lists "Screen after login" and
      asks whether to delete it, and both answers work. Back doesn't close it,
      and a rotation keeps it. Then Settings shows the same vault as before,
      and the list has **that vault's own entries, unchanged**, with its name
      as the subtitle, and opens them. After a logout the new vault opens only
      with its own master password, with the backup's entries, and the one
      from the file in the clear with its 2FA codes. A kept password shorter
      than 15 characters brings the reminder after that login.
    - A backup with other app settings and the other theme, with "Apply": the
      dialog lists the settings in the new theme, also after a rotation, and
      Settings has the new theme and values. With "Keep current" nothing
      changes, and the dialog names no app setting.
    - A KeePass database and an encrypted Aegis file, with their passwords:
      there is no question whether to keep the password, and the vault opens
      with a new master password only.
    - With the default settings, staying in the file picker for 10 seconds
      doesn't log out. After more than 2 minutes, picking a file leads to the
      login screen, and no vault is added.
    - Going home while the backup waits for a master password drops it, a
      rotation keeps it and the name, and Back returns to Settings;
      `ls databases` shows no new file. Turning the screen off while the
      backup waits, and while "Creating key…" runs, closes the screens, and
      there is no new file either.
    - Once with the release build.
  - Log out: the login screen shows the name of the vault logged out of
    with ▾, with a gap of 24dp between the button and the prompt. Tapped
    at one end of the button, away from the text, it opens the dialog with
    both vaults, the current one checked, and "Add vault…". The new vault
    has fingerprint unlock off. Switch between them: each master password
    opens only its own vault, and the entries are separate, the copied
    entry in the new one. Export from one vault and import the file into
    the other.
  - Swipe the login screen's button to the left, then to the right, with
    text in the password field: each swipe switches to the other vault and
    empties the field, and no dialog opens, whether the finger lifts on the
    button or off it, and also when it rests for a moment before it moves.
    A tap, and a double tap with TalkBack on, still open the dialog. A
    short drag, and one mostly up or down, switch nothing and open no
    dialog. Nor does a swipe that ends while "Logging in…" is shown, begun
    before the login with a second finger on Log in. With gesture navigation,
    a swipe that starts at either end of the button, inside the system's back
    gesture zone, is taken as Back.
  - Add a third vault with "Add vault…" in the login screen's dialog: the
    screen asks for a name, with the same checks as in Settings, Back
    returns to the login screen and leaves no new file, and Continue opens
    the new vault's empty list. Log out: a swipe to the left leads to the
    next vault in the order of the dialog, one to the right to the one
    before, and they wrap around: from the last vault a swipe to the left
    leads to the first, and from the first one to the right to the last.
  - Restore a backup into a vault added in the login screen's dialog:
    - Without a name, "Restore from a backup" opens the file picker. For an
      export in the clear, Continue asks for the name, and for an encrypted
      one, "Use the backup's password?" has a field for it, with the same
      checks as in Settings; the list of the new vault has the name typed
      there as its subtitle.
    - An encrypted export, keeping its password, and one in the clear of a
      vault set to "Screen after login: 2FA codes", with a new password: the
      list of the new vault opens with the backup's entries, with its name as
      the subtitle, says how many were restored, and for the file in the
      clear opens with the 2FA codes, lists "Screen after login" and asks
      whether to delete the file. After a logout the new vault opens only
      with its own master password, and the other vaults have their own
      entries, unchanged. A kept password shorter than 15 characters brings
      the reminder after the list's message.
    - A backup with other app settings asks whether to apply them, as on the
      welcome screen, and the list's message names those it changed.
    - A KeePass database and an encrypted Aegis file, with their passwords:
      there is no question whether to keep the password, and the vault opens
      with a new master password only.
    - Going home while the backup waits for a master password drops it, a
      rotation keeps it and the name, and Back returns to the login screen;
      `ls databases` shows no new file. Nor does it after turning the screen
      off while "Creating key…" runs.
    - With autofill on and the logout delay at 30 seconds, leave the file
      picker open, go to a browser, tap the suggestion on a login page, log in
      and fill, then return to the picker and pick a file within 30 seconds:
      the list of the vault logged into opens, and no vault is added.
    - Once with the release build.
  - Turn fingerprint unlock on in both vaults: choosing a vault opens its
    prompt, and so does a swipe to it, and each fingerprint opens its own
    vault. Turn it off in one vault, or change that vault's master
    password: the other's still works. Adding a fingerprint to the phone
    turns it off in both, each at its next unlock.
  - A logout after the timeout, one by turning the screen off, and a
    process restart (the developer option "Don't keep activities", or the
    app swiped away from the recent apps) return to the login screen with
    the same vault chosen.
  - Autofill while logged out: the login screen's button lists the vaults
    without "Add vault…", a swipe on it switches the vault, and it is
    hidden with one vault. The picker lists the entries of the vault logged
    into, and has its name as its subtitle, at the size of the list's; with
    one vault it has none. After a rename of the vault in Settings, the next
    fill shows the new name there.
  - With two vaults, the list has the vault's name as its subtitle, e.g.
    "Work", and the 2FA codes screen "Work (2FA codes)"; with one vault, the
    list has none, and the codes have "2FA codes". The clock icon, the list
    icon and Back change it at once; after a switch while searching, it is
    the one of the new view once the search is closed. The codes also have it
    right after a login into a vault set to "Screen after login: 2FA codes",
    and both views after a rotation. It is 14sp in portrait, in the light and
    the dark theme alike. Rotated to landscape on a phone, the subtitle gets
    smaller than in portrait, not bigger, also in the autofill picker. On a
    tablet, or an emulator with a smallest width of 600dp or more, it is 14sp
    in both orientations, on the list and in the picker. Rename a vault in
    Settings → "Vault name": the summary and the title of the vault's group
    at once, the subtitle, also that of the codes, and, after a logout, the
    login screen show the new name. Rename it again, then export from
    Settings before going back to the list: the subtitle shows the new name.
    An empty name and the other vault's are refused.
  - Settings → "Screen after login" is below "Vault name", with "Entries"
    as its summary. Set it to "2FA codes": a logout and a login with the
    password and with the fingerprint open the 2FA codes, and the offer of
    a draft and the reminder about a short master password still show
    there. Back on the codes asks whether to log out, and Back on the
    entries returns to the codes. The other vault, and one added
    afterwards, open with their entries. In
    `adb shell run-as com.jurakovic.passdroid.debug sqlite3 databases/<vault file>`,
    `SELECT value FROM system WHERE attribute = 'start_view';` gives
    `codes`. With the database read-only (`chmod 400`, as in the test of a
    failed save above), choosing a value says that the setting could not be
    saved, and the summary stays.
  - With vault A set to "Screen after login: 2FA codes" and B to
    "Entries", export A in the clear and encrypted: the file in the clear
    has `<vault-settings>` with `<setting name="start_view">codes</setting>`
    after the entries, and `<settings>` without `start_view`. Pick A's
    encrypted export for an import into B: the ticked box "Also set this
    vault's settings" lists "Screen after login" with "2FA codes" and "was
    Entries", above the app's box when the app's settings differ too, and
    Cancel leaves B opening with its entries. Import it with the box
    unticked: the message doesn't name the screen after login, and B still
    opens with its entries. Import it again, ticked, also after a rotation
    keeps the tick: the message lists "Screen after login" with "2FA codes"
    and "was Entries" before the app's settings that changed, Settings
    shows "2FA codes", Back on B's entries goes to its codes, and the next
    login into B opens the codes; A is unchanged. Importing the same file
    again shows no box and names no change. An export of B imported into A
    shows and sets "Entries", "was 2FA codes". A file whose only difference
    is the screen after login shows the vault's box alone and imports
    either way. A file encrypted with another master password shows the
    box only once its password is entered. An export of the previous
    release, and one of the original Passdroid, keep the vault's screen,
    and neither the import screen nor the message names it.
    With the database read-only, an import says "Import failed.", and
    neither the entries nor the screen change.
  - On emulators with Android 8.0 (API 26), 11 (API 30) and 15 or later,
    each with its own launcher, and on a Samsung phone, if there is one,
    Settings → "Add to home screen" is below "Screen after login". It opens
    the launcher's dialog with the vault's name and the app's icon, and
    after "Add" the shortcut is on the home screen. With the default
    settings, staying 10 seconds in that dialog doesn't log out.
  - With the default settings and the other vault current, log out, go home
    and tap the shortcut: the login screen names the shortcut's vault and
    opens its fingerprint prompt at once, and the fingerprint opens that
    vault. With fingerprint unlock off in that vault, the password field
    shows without a prompt. Back leaves the app, and its icon then opens
    that vault too. The same with the other vault's login screen left in the
    background, with a password typed: there is one login screen, with an
    empty field.
  - With "Log out on close" off, log into the shortcut's vault, change
    something on an entry's edit screen, go home and tap the shortcut: the
    edit screen shows, with the change. Do the same logged into the other
    vault: the login screen opens on the shortcut's vault, and the next
    login into the other vault offers the draft.
  - With "Log out on close" off, change the master password of one vault,
    and while "Changing password…" shows, go home and tap the other vault's
    shortcut: the login screen opens on that vault, and each vault still
    opens with the password it had. If the change was done before the tap,
    the vault it was made in has its new password.
  - With the default settings, open the file picker of an import, go home
    and tap the shortcut of the vault logged into: the file picker shows. Go
    home again, wait 3 minutes and open the app: the file picker still
    shows, and Back from it leads to the login screen.
  - Rename the shortcut's vault: the label follows. Delete the vault: the
    shortcut is greyed out, and a tap on it says "This vault no longer
    exists." Delete the last vault, set up a new one and add its shortcut:
    the greyed-out shortcut of the old default vault works again, with the
    new name.
  - With a launcher that can't add shortcuts, if there is one, "Add to home
    screen" is greyed out and says so.
  - With one vault, the menu of the entry screen has no "Copy to vault…"
    or "Move to vault…". With two, a damaged entry (see the test above
    that damages two entries) has neither, and still has "Pin to top".
  - Copy a pinned entry with a 2FA secret, a note, a URL, a date and tags: the
    dialog lists the other vault, and a screenshot of it and of the master
    password dialog is refused. A wrong master password asks again, Cancel
    writes nothing, and the right one shows "Copied to …" and leaves the
    entry open. Log into the other vault: the entry is there, pinned, with
    every field and a working 2FA code, and the first vault still has it.
  - Move an entry, opened from the list, and one opened with a long press
    on the 2FA codes screen: the screen closes with "Moved to …", the list
    and the 2FA codes screen no longer have it, and the other vault has it.
  - With the default settings, a logout after the timeout, and one by
    turning the screen off, while the master password dialog of a copy is
    open, and while "Checking…" runs: the entry screen closes, and the
    other vault has no new entry.
  - Make the other vault's database read-only (`adb shell run-as
    com.jurakovic.passdroid.debug chmod 400 databases/<vault file>`) and copy
    an entry into it: "The entry was not copied: …", and neither vault
    changes. Then make only the current vault's database read-only and move an
    entry: "The entry was copied to …, but not deleted here: …", the screen
    stays open and both vaults have the entry. `chmod 600` the files again.
  - With fingerprint unlock on in the other vault, a copy opens the
    prompt with "Unlock" and that vault's name: the fingerprint copies the
    entry, and "Use password" and Back open the master password dialog.
    After adding a fingerprint to the phone, a copy says that fingerprint
    unlock was turned off and asks for the master password. The current
    vault keeps fingerprint unlock on until its own next fingerprint
    unlock, which turns it off there too.
  - Settings → "Delete this vault": Cancel, and "Export first", which opens
    the export screen, keep it. A wrong master password is refused and
    asked for again. The right one returns to the login screen with the
    other vault, whose fingerprint unlock still works, and
    `adb shell run-as com.jurakovic.passdroid.debug ls databases` no longer
    shows the deleted vault's file. Deleting down to one vault hides the
    login screen's vault button again. Deleting the last vault leads to the
    welcome screen, whose setup creates `password.db` again.
- Open the password generator in portrait and landscape and change the
  length and the characters: the rating and the bar follow.
- On the add screen, "Generate password" fills in a password of the stored
  length and set without the generator, and again without asking; a typed
  password asks first. On the edit screen the first tap asks, and the new
  password is shown. The button next to it opens the generator, whose
  result is shown too and whose settings the next tap uses.
- The keyboard offers no suggestions learned from notes, and no autofill
  service offers to save the master password.
- Install a CI debug APK next to the release app, then the APK of a later
  run over it: both apps keep their data.
- Install the new APK over the previous release (a schema upgrade): the
  entries are there after the login, none of them pinned or with tags. A
  draft left by the previous release (type a system on its add screen and
  let it log out before the update) is offered after that login, and
  continues with an empty Tags field. Import an export of the original
  Passdroid and one of the previous release. The previous release, in turn,
  refuses an export of the new APK, in the clear and encrypted, as a newer
  format, and keeps its entries. In a debug build, in
  `adb shell run-as com.jurakovic.passdroid.debug sqlite3 databases/password.db`,
  `SELECT pinned FROM data;` gives values of the same length for pinned and
  unpinned entries, and `SELECT tags FROM data;` values of the same length
  for the entries from before the update and one added since without tags;
  neither gives a `NULL` once logged in.
- Install the new APK over a debug build with the pins and without the tags
  (schema 4), and log in: `SELECT count(*) FROM data WHERE tags IS NULL;`
  gives 0, the pinned entries are still pinned, and the entry screens show
  no Tags row.
- The empty pins and tags, in a debug build with a test vault: log out, and in
  `adb shell run-as com.jurakovic.passdroid.debug sqlite3 databases/password.db`
  empty some, `UPDATE data SET pinned = NULL WHERE id IN (<two ids>);` and
  `UPDATE data SET tags = NULL WHERE id IN (<two other ids>);`. Log in:
  `SELECT count(*) FROM data WHERE pinned IS NULL OR tags IS NULL;` gives 0,
  the pins of the first two are of the same length as the others and differ
  from each other, and so are the tags of the other two and of an entry
  without tags. The first two entries are not pinned, the other two have no
  tags, and the others keep their pins and tags. Empty them again and log in
  with the fingerprint, then again and log in to fill a login into another
  app: the count is 0 each time. Empty them again, log out, make the
  database read-only
  (`adb shell run-as com.jurakovic.passdroid.debug chmod 400 databases/password.db`)
  and log in: the login works, the list shows every entry, the first two
  unpinned, and `adb logcat -s Passdroid` shows the failed fill. After
  `chmod 600` and another login the count is 0.
- The home screen and the About screen show Passdroid++ and the version.
- Autofill, on emulators with Android 8.0 (API 26), 11 (API 30) and 15 or
  later, with a test vault. Chrome needs a Google Play image; Firefox
  installs from its APK. Turn it on in Settings → "Autofill service", whose
  summary follows; choosing Passdroid++ in Android's settings works too:
  - In Firefox, on a login page whose host is under an entry's URL, the
    suggestion "Passdroid++" appears. Tapping it opens the login screen. The
    password and the fingerprint both unlock, the picker lists the entry
    first, and a tap fills the username and the password. The same in Chrome
    with "Autofill using another service" on.
  - The suggestion is the icon and "Passdroid++", whole on one line, dark
    text on light with the system's light theme and light text on dark with
    its dark theme, also with the app's Theme setting the other way. The
    same on a Samsung phone, if there is one, on several login pages in a
    browser: its dropdown is narrower on some pages than on others, and
    stays light in the dark theme.
  - An entry that doesn't match asks first. Back on the login screen, and in
    the picker, fills nothing and stays on the page.
  - After a fill with the default settings, wait 10 seconds and open
    Passdroid++: the login screen. With "Log out on close" off, a second
    fill goes straight to the picker. Turning the screen off on the picker
    logs out and closes it.
  - In an app with a native login form, e.g. a small test app, the header
    names the app by its label, also on API 30 and later, the confirmation
    appears, and the fill works.
  - A login split over two pages, e.g. Google's sign-in in a browser, fills
    the login on the first page and the password on the second.
  - Passdroid++'s own add screen and login screen get no offer. A screenshot
    of the picker is refused.
  - On Android 8.0 everything above works, except Chrome.
  - Turning it off in Settings asks first; afterwards no login form offers
    Passdroid++. The setting isn't shown on Android 7.x.
- The screens of an ended login, in a debug build with two vaults A and B,
  autofill on and the logout delay at 30 seconds:
  - With an entry of A open, go to a browser, run
    `adb shell am kill com.jurakovic.passdroid.debug`, tap the suggestion on
    a login page, log into B and fill, then open Passdroid++ within 30
    seconds: B's list, not an entry.
  - Change the note on the edit screen of an entry of A, go to a browser for
    35 seconds, tap the suggestion, log into B and fill, then open
    Passdroid++ within 30 seconds: B's list, without the offer of a draft.
    Log out and into A: the list offers it. The same, but logging into A
    for the fill: its list offers the draft at once.
  - The same with "Log out on close" off and the screen off for a minute
    before the fill, on Android 14 or later.
  - Fill within the 30 seconds, so without a logout, and open Passdroid++:
    the edit screen is still there, with the change.
  - In A, type a system and tags on the add screen and generate a password,
    go to a browser, run `adb shell am kill com.jurakovic.passdroid.debug`,
    tap the suggestion, log into A and fill, wait a minute and open
    Passdroid++: the login screen. Log into A: the list offers the unsaved
    entry, and Continue shows the generated password too. The same, but
    logging into B for the fill and then in the app: B's list offers
    nothing, or its own draft if it had one, and A's list, after a login to
    A, offers the entry. The same with a changed password on the edit screen
    of an entry of A.
  - Leave the file picker of an export of A open, turn the screen off and
    on, log into B for a fill, return to the picker and save: the export
    screen closes, and the file is empty.
- `aapt2 dump xmltree --file AndroidManifest.xml
  app/build/outputs/apk/release/app-release-unsigned.apk` shows the autofill
  service with its permission, the autofill activities and
  `VaultShortcutActivity` not exported, and the `<queries>`.

## Making changes

### Adding a field to entries

1. `PasswordEntry`: the `enc`/`dec` fields with getters and setters,
   `decryptAll()`, `encryptAll()`, `decryptedCopy()`, `toEncrypted()`, which
   copies every decrypted field, so that a restore into an added vault
   doesn't lose it, `dropDecrypted()`, which drops the decrypted value in
   the entries encrypted for another vault, `decryptListFields()` if the list
   shows or searches it, and a `decryptX()` method if it is decrypted on
   demand.
2. `PasswordData`: `COLUMNS`, `onCreate()`, `readEntry()`, `getValues()`.
3. `Constants.DBVERSION` + 1, and an `ALTER TABLE` step in
   `DbMigration.handleDatabaseUpgrade()`. The old rows have `NULL` in the
   new column, which would show in a copy of the database which entries were
   not written since. So `encryptAll()` always writes the field, like the
   tags, also when it has no value, and `DbMigration.fillEmptyValues()`
   writes it into the old rows at the next login.
4. `PasswordEntry.isDecrypted()`, `canDecrypt()` and `isEncrypted()`, so a
   password change, the entry screen, the export and saves check the field
   too, and `encryptedLength()`, so that its text counts for the limit of an
   entry. For a field the list shows, also `listFieldsDecrypted()`, which the
   tests check after `decryptListFields()`.
5. `ThirdPartyEntry.toPasswordEntry()` sets every field, so also the new
   one, from what other password managers have for it. If it is a value of
   the account, not one the user changes later like the tags,
   `PasswordModel.findNew()` compares it too.
6. `FileExporter.createXmlTree()` and `FileImporter`'s `parseSystemNode()`.
   Old files must still import without it. Increase
   `FileExporter.FORMAT_VERSION`, so earlier versions refuse the files
   instead of leaving the field out.
7. The add, edit and show layouts and activities, `FontSetting` if it shows
   a value. A field the editors edit, like `tags`, also goes into
   `EntryDraft`: into its `differ()`, and into the stored draft under a new
   `VERSION`, which must still read the previous one, since a logout just
   before an update leaves one behind. A field the editors don't edit, like
   `pinned`, stays out of `EntryDraft` and the editors' layouts;
   `EditActivity.updatePassword()` copies it from the stored entry into the
   entry it saves, which it builds from the editor's fields alone.
8. Tests in `FileExportImportTest`, `PasswordEntryTest` and
   `ThirdPartyImporterTest`, in `PasswordModelTest` for a field `findNew()`
   compares, and in `EntryDraftTest` for a field the editors edit.
9. `Statistics.count()`, with a `hasX()` in `PasswordEntry` for a field
   the list doesn't decrypt, its row in `StatisticsActivity`, with a label
   in `strings.xml`, and a test in `StatisticsTest`.

### Adding a setting

Add it to `res/xml/settings.xml`, in its group (see
[Settings, theme and fonts](#settings-theme-and-fonts)): the vault's,
`vault_group`, only for what is stored in the vault or acts on it, else
one of the app's. If it should be exported, add it to
`SettingsBackup`: the boolean list, or the list map with the array resource
of its allowed values and the map with its labels; its title; and its place
in `ORDER`, the order of the settings screen, in which an import lists what
it changed. Settings that only make sense on one device, like fingerprint
unlock, are not exported.

A setting of one vault, like the screen after login, is not persisted in
the preferences but stored in the vault's `system` table instead (see
[Vaults](#vaults)), and goes into `Vaults.getSettings()` and
`validSettings()` to be exported in `<vault-settings>` and imported again,
into `newSettings()` with the value of a new vault, which a restore shows
its changes against, and into `describeChanges()` with its title and labels,
so that an import and a restore show it.
Neither kind needs a new format version, see
[Changing a file format](#changing-a-file-format).

### Adding a string

A string in `res/values/strings.xml` may wrap over several lines in the
source: aapt2 turns each line break, with the spaces around it, into one
space. Don't end a line with `\`. aapt2 reads it as an escaped line break
and puts a real one into the text, where the screen would break the line
mid-sentence. `\n` is the only way to break a line, e.g. `\n\n` at the start
of a paragraph's line for an empty line before it, as in `about_text`.
`StringResourcesTest` fails on a line that ends with `\`.

### Changing a file format

Keep reading every older format; exports are the users' backups. A new
setting isn't a format change: earlier versions skip what they don't know
of the settings, see [Adding a setting](#adding-a-setting). Write a new
format only with a new signature or a higher `FileExporter.FORMAT_VERSION`,
add it to the table in `FileImporter.getFormatVersion()`, and add a round
trip test plus a test that reads a file in the old format. If entries are
stored differently in the database, increase `DbMigration.DATA_VERSION` and
add the conversion to `postLoginMigration()`.

## Releasing

Releases are made with the "Publish" workflow,
`.github/workflows/publish.yml`, from the Actions tab ("Run workflow"). It
runs the tests and lint, builds and signs the APK, tags the commit
`v<version>`, and creates a GitHub release with the APK and its checksum.
The work is done by `publish.sh`, which runs locally as well, see
`./publish.sh --help`.

### Version and version code

- **Version** (`publish.sh version`): the latest tag of the major version
  stream, bumped by "Bump Type" (major, minor or patch, by default minor).
  The stream ("Major version stream", `base_ver`) is by default `auto`: the
  major of the latest `v<major>.x.y` tag, release or preview, but at least
  3, since the version numbers continue those of Passdroid. So a major
  release, or its first preview, moves the stream on by itself; a lower
  number picks an older stream, e.g. for a 3.x fix after 4.0.0. Run from
  master, the version is the next release, e.g. 3.3.0 after 3.2.0. Run from
  another branch, or with "Preview", it is the next preview, e.g.
  3.3.0-preview.1, then 3.3.0-preview.2, published as a pre-release. While
  a preview is open (ahead of the latest release), a bump it covers
  continues it and a bump past it starts a new version from the latest
  release: after 3.0.0 and 3.0.1-preview.2, patch gives 3.0.1 (or
  3.0.1-preview.3 from another branch), minor gives 3.1.0 (or
  3.1.0-preview.1). With no tag in the stream it is `<base_ver>.0.0`.
  "Version" sets the version directly. An existing tag is an error.
- **Version code**: the number of the workflow run, or the "Version code"
  input. Keep the file name `publish.yml`: renaming it starts the run numbers
  at 1 again, and Android doesn't install an update with a lower version
  code.

### Steps

1. **Build** (`publish.sh build`): `testDebugUnitTest lintDebug
   assembleRelease` with that version.
2. **Package** (`publish.sh package`): checks with `aapt2` that the unsigned
   APK has that version, signs it with `apksigner` (v2 and v3, no v4 file),
   verifies it, and writes `release/Passdroid_v<version>.apk` and
   `release/checksums.txt`. Without the signing secrets the run fails:
   Android never installs an unsigned APK.
3. **Release**, in a second job, the only one with write access: tags the
   built commit `v<version>` (`publish.sh release`; the tag may already be
   there when a failed release is run again) and creates the GitHub release
   with `gh release create --generate-notes`, as a pre-release if the
   version has a `-`.

The "Step" switches turn off building, packaging or releasing, e.g. to sign
an APK for testing without a release; packaging needs building, and
releasing needs both.
"Source branch" builds another branch with the `publish.sh` of the branch
the workflow runs from. Runs don't overlap (`concurrency`), so two runs
can't pick the same version. The run summary shows the version code, the
commit and the checksum. Both workflows pin their actions by commit hash.

### Signing key

The APK is signed with the key from these repository secrets:

- `RELEASE_KEYSTORE_BASE64`: the keystore file, base64 encoded
- `RELEASE_KEYSTORE_PASSWORD`
- `RELEASE_KEY_ALIAS`: only needed if the keystore holds more than one key
- `RELEASE_KEY_PASSWORD`: only needed if it differs from the keystore
  password

GitHub hides the values of secrets in the logs, so a secret must not be a
word that appears in them, like "passdroid".

Create the keystore yourself, on your own computer, never in CI or in shared
storage, for example with

```
keytool -genkeypair -v -keystore passdroid-release.jks -alias passdroid -keyalg RSA -keysize 4096 -validity 10000
```

Keep it and its password backed up: Android only installs an update that is
signed with the same key. Locally, `publish.sh package` signs with the
keystore in `KEYSTORE_FILE`, and reads the passwords from
`KEYSTORE_PASSWORD` and `KEY_PASSWORD` or asks for them.

### Debug signing key

The Build workflow signs the debug APK with the keystore in the repository
secret `DEBUG_KEYSTORE_BASE64`, so that a CI build installs over an earlier
one and keeps its data. Without the secret it uses a key generated for the
run. To set it up once:

1. Create a keystore with the standard debug alias and passwords, which
   `app/build.gradle` expects:

   ```
   keytool -genkeypair -v -keystore passdroid-debug.jks -alias androiddebugkey -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
   ```

2. Store the output of `base64 -w0 passdroid-debug.jks` as the secret
   `DEBUG_KEYSTORE_BASE64`.
3. Locally, `./gradlew assembleDebug -PdebugKeystore=<path to
   passdroid-debug.jks>` signs with the same key, so a CI build installs
   over a local one and keeps its data. A local build has version code 1,
   so to install it over a CI build, give it a higher one with
   `-PversionCode=`, or install it with `adb install -r -d`.

Keep the keystore secret even though its passwords are well known: whoever
has it can build an APK that installs over the debug app and reads its data.
Use the debug app for test vaults only.

## Known limitations

- `Utils.debug()` logs in every build, release builds too; nothing secret is
  logged.
- The four `Timeout*Activity` base classes are copies of each other,
  `InitializeActivity` repeats their session handling for a vault added
  from Settings, and each screen that starts an external activity repeats
  the timeout check in `onActivityResult()`.
- Re-encrypting all entries (password change, legacy upgrade) runs on the UI
  thread.
- The pure Java PBKDF2 of Android 7.0–7.1 hashes the HMAC pads again in
  every iteration, which makes it about twice as slow as needed.
- A progress dialog that is open while the screen rotates is lost with its
  result; the user has to repeat the action. The same goes for the date and
  time pickers of `DateField`: a date picked before the screen rotates while
  the time picker is open is lost, since only the time picker stores it.
- The 2FA codes screen redraws the bar 20 times a second.
- Two loops read a whole stream, `FileImporter.readAll()` and
  `FileImporter.read()`; only the second has the size limit.
- A very deeply nested import file, XML or JSON, can crash the app
  (`StackOverflowError` is not caught). Only a file the user picks; nothing
  is lost.
- The error for a file with an entry of more than 1.5 MB of text doesn't tell
  which entry it is.
- A vault in which an earlier version stored an entry too large to be loaded,
  e.g. from a file changed by hand, still can't be opened. An entry it stored
  over the limit that still fits loads, but an export with it can't be
  imported, and a change to it is only saved with less text.
- A carriage return in a value comes back as a line feed after export and
  import, since XML normalizes line ends. Fixing it needs an escape in the
  export format.
- Importing an export of Passdroid++ or Passdroid replaces all entries;
  there is no merge. Only the entries of other password managers are added,
  and the 2FA secrets of authenticator apps merged.
- Of other password managers' exports, encrypted ones other than Bitwarden's
  password protected JSON and Proton Pass's, KeePass databases before KDBX 4
  or with a key file, and KeePass's XML files can't be imported, nor can
  attachments, the history of passwords and passkeys.
- The key derivation of another app's encrypted export runs in Java, so it
  takes several times as long as in the other app, except AES-KDF, which is
  the platform's, and PBKDF2, which is from Android 8.0 on. If the screen
  turns off meanwhile, the logout drops the result, and nothing is imported.
- A JSON file in the clear is parsed twice, once to see whether it is
  encrypted, both times on the UI thread.
- Of authenticator apps, only the JSON files of Aegis, the unencrypted ones of
  2FAS and the export QR codes of Google Authenticator can be imported. Their
  secrets find the entries of the vault only by equal names: one for `GitHub`
  becomes a new entry next to `github.com`.
- An import from another password manager decrypts all entries of the vault
  on the UI thread, as an export does, and one from an authenticator app
  each time the screen shows what it would change, e.g. after every scanned
  QR code, and once more to store it.
- The shortcut of a deleted vault stays on the home screen, disabled, until
  the user removes it: an app can't remove a shortcut from there.
- Adding a vault's shortcut that is on the home screen already may add a
  second one, depending on the launcher.
- The settings are the app's, the same for every vault, except the screen
  after login: applying the app's settings of a vault's export, which an
  import and a restore offer, applies them to every vault.
- Only one vault is open at a time; there is no search across vaults.
- Autofill has no compatibility mode, so browsers without native autofill
  support, and Chrome without "Autofill using another service", get no
  offer. There are no inline suggestions in the keyboard: the system shows
  its dropdown.
- Autofill finds the login fields by heuristics: some forms aren't
  recognized, and some fields are misread.
- A login split over two pages asks twice, once on each page.
- Sites are matched without a public suffix list, so an entry URL like
  `co.uk` would match every site under it.
- Many strings are hardcoded in English in the code instead of resources.

The open security items, e.g. a strength meter for the master password,
are listed in [Open items](#open-items).
