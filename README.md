<div align="center" markdown="1">

<img src="app/src/main/res/drawable-hdpi/safe_icon_large.png" width="72" alt="Passdroid++ icon">

# Passdroid++

**Offline password manager and 2FA authenticator for Android**

[![Release](https://img.shields.io/github/v/release/jurakovic/passdroid)](https://github.com/jurakovic/passdroid/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/jurakovic/passdroid/build.yml?branch=master)](https://github.com/jurakovic/passdroid/actions/workflows/build.yml)
[![Android 7.0+](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)](#installing)
[![License: GPL v3](https://img.shields.io/github/license/jurakovic/passdroid)](LICENSE.TXT)
<!--[![Downloads](https://img.shields.io/github/downloads/jurakovic/passdroid/total)](https://github.com/jurakovic/passdroid/releases)-->

[<img src="https://img.shields.io/badge/Download-APK-3DDC84?style=for-the-badge&logo=android&logoColor=white" height="40" alt="Download APK">](https://github.com/jurakovic/passdroid/releases/latest)
[<img src="https://github.com/ImranR98/Obtainium/blob/main/assets/graphics/badge_obtainium.png?raw=true" height="40" alt="Get it on Obtainium">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/jurakovic/passdroid)

</div>

Passdroid++ is an offline password manager for Android. It keeps your
passwords, 2FA secrets and notes in an encrypted database on your phone,
protected by one master password. It has no internet access, so nothing it
holds can leave the phone through the app.

Passdroid++ is based on Passdroid by Magnus Eriksson, whose last release was
2.3 (2012). It runs on Android 7.0 and later. See [Changes from Passdroid
2.3](#changes-from-passdroid-23) for what is new, and [Moving from the
original Passdroid](#moving-from-the-original-passdroid) if you used it. To
choose between Passdroid++ and other password managers, see [Compared with
other password managers](#compared-with-other-password-managers), and to
bring your entries from one of them, [Moving from another password
manager](#moving-from-another-password-manager). To bring the 2FA secrets of
an authenticator app, see [Moving from an authenticator
app](#moving-from-an-authenticator-app).

## Highlights

- **No internet permission.** Nothing leaves the phone through the app.
- **Strong encryption.** AES-256, with the key derived from the master
  password with PBKDF2 and 600,000 iterations.
- **2FA codes.** Store 2FA secrets next to the passwords and scan setup QR
  codes with the camera.
- **Fingerprint unlock** on Android 9 and later.
- **Autofill** of logins in other apps and browsers on Android 8.0 and
  later: only the entry you pick, when you pick it.
- **Encrypted exports** for backups and for moving to another phone.

## Screenshots

<table>
  <tr>
    <td><img src="screenshots/login.png" width="200" alt="Login"></td>
    <td><img src="screenshots/list.png" width="200" alt="Password list"></td>
    <td><img src="screenshots/2fa-codes.png" width="200" alt="2FA codes"></td>
  </tr>
  <tr>
    <td><img src="screenshots/entry.png" width="200" alt="Entry"></td>
    <td><img src="screenshots/add-entry.png" width="200" alt="Add an entry"></td>
    <td><img src="screenshots/settings.png" width="200" alt="Settings"></td>
  </tr>
</table>

## Features

### Entries

Each entry has a **system** (the name of the service, required), **email**,
**username**, **password**, **2FA secret**, **URL**, **date**, **tags** and
**note**, in that order. The note comes last and can have several lines.
Every field is encrypted.

- The list is sorted by system, with the pinned entries first, and shows the
  username, or the email if there is no username, unless "Display username"
  is off. Search matches the system, username, email and tags, and the x in
  the search field clears it.
- **Tags** group entries, e.g. `work, bank`: type any number of them,
  separated by commas, and search for one to find its entries. Spaces around
  a tag, empty tags and repeats, also in another case, are dropped when you
  save.
- **Pin to top** in the menu of the entry screen pins an entry, e.g. a
  service you use often. A pinned entry has a pin icon and comes first in
  the list and on the 2FA codes screen. **Unpin** puts it back in its place.
- A long press on an entry in the list asks whether to copy its password.
- **Statistics** in the list menu counts the entries, how many have each
  field, how many different emails, usernames and tags they have, how many
  passwords are used by more than one entry, and how many entries are
  pinned.
- On the entry screen a tap on the system, email, username or note copies
  it. The password and the 2FA secret are hidden behind an eye button and ask
  before they are copied. The URL opens in the browser. With "Tap to copy"
  off in Settings, a long press copies instead, so a tap never copies by
  accident.
- The date is set to the time the entry is added, e.g. to record when an
  account was created, and can be changed or cleared. Its time is optional:
  "No time" in the time picker keeps the date alone.

### Master password and encryption

- The master password is turned into the encryption key with
  PBKDF2-HMAC-SHA256 and 600,000 iterations, which makes every guess slow for
  someone who has a copy of the data. Each field is encrypted with AES-256.
- A new master password needs at least 15 characters. The setup and change
  screens show how many are still missing. If an existing master password is
  shorter, a reminder with a "Change" button appears after each login with
  it, except a login to fill another app, until you tap "Don't remind me".
  That choice is stored encrypted, and a copy of the app's data doesn't show
  it.
- On the setup and change screens an eye button next to each password field
  shows what you typed, and hides it again.
- The master password can be changed in Settings. If it is forgotten, the
  data can't be recovered.

### Vaults

Keep entries apart in vaults, e.g. one for work and one for home. Each
vault has its own master password and its own entries, and fingerprint
unlock is turned on for each vault on its own. One vault is open at a time.

- **Add a vault** in Settings → "Add vault…": give it a name and a master
  password. You stay logged into the vault you are in; log out to open the new
  one. With more than one vault, the list of vaults on the login screen has
  "Add vault…" too, which logs you into the new vault. Either way you can fill
  the new vault from a backup with "Restore from a backup", see [Import and
  export](#import-and-export). Back leaves nothing behind.
- With more than one vault, the login screen shows the name of the vault it
  opens. Tap it to choose another one, or swipe it to the left for the next
  vault and to the right for the one before, in the order of the list.
  Passdroid++ opens the vault chosen last. With one vault, the login screen
  looks as it did before there were vaults.
- **Add a vault to the home screen** in Settings → "Add to home screen"
  while you are logged into it, on Android 8.0 and later. The shortcut,
  named after the vault, opens the login screen on that vault, with its
  fingerprint prompt if it has fingerprint unlock on, and makes it the vault
  Passdroid++ opens. If you are logged into that vault, the shortcut opens
  Passdroid++ as it is; if you are logged into another vault, it logs you
  out of that one first. Renaming the vault renames the shortcut. Deleting
  the vault disables it, and you then remove it from the home screen
  yourself.
- Autofill fills logins from the vault you are logged into, see
  [Autofill](#autofill).
- The master password change, exports and imports work on the vault you
  are logged into: an export holds its entries and its screen after login,
  and importing one replaces its entries and, unless you untick it, its
  screen after login, while the entries of [another password
  manager](#moving-from-another-password-manager) and the 2FA secrets of [an
  authenticator app](#moving-from-an-authenticator-app) are added to its own.
  To fill a new vault from a backup, restore the backup while you add the
  vault, or import it in the new vault's Settings.
- **Copy or move an entry** to another vault with "Copy to vault…" or
  "Move to vault…" in the menu of the entry screen, below "Pin to top":
  choose the vault and unlock it with its fingerprint, if it has
  fingerprint unlock on, or its master password. The entry is copied with
  all its fields, its 2FA secret and its pin, and a move then deletes it
  from the vault you are logged into, which you stay logged into. There is
  no check for duplicates: copying an entry twice gives two entries. The
  menu has neither with one vault, nor for an entry that can't be
  decrypted.
- The settings are the app's, the same in every vault, except "Screen after
  login", which each vault has for itself, and which an import sets for the
  vault imported into, if you choose to.
  Importing a backup into one vault, or restoring one into a new vault,
  applies the backup's app settings to all of them only if you choose to,
  after showing those that would change. In Settings, the group titled with
  the vault's name holds what belongs to the vault you are logged into, and
  the groups below it are the app's.
- **Rename** the vault you are logged into in Settings → "Vault name". With
  more than one vault, the list of entries and the 2FA codes screen show
  the vault's name at the top.
- **Screen after login**: in Settings, choose whether the vault you are
  logged into opens with its entries (the default) or its 2FA codes, e.g.
  for a vault that keeps 2FA secrets apart from the passwords. It belongs
  to the vault: an export of the vault carries it, restoring that export
  brings it, and so does importing it, unless you untick it.
- **Delete** the vault you are logged into in Settings → "Delete this
  vault". It asks for the vault's master password and can't be undone, so
  export its entries first if you may need them. After the last vault,
  Passdroid++ starts again with the welcome screen.
- With more than one vault, the names of the vaults show on the login
  screen, so anyone holding the phone sees which vaults there are. The name
  of a vault added to the home screen shows there too.

### Fingerprint unlock

On Android 9 and later you can log in with a fingerprint, or another strong
biometric, instead of the master password. It is off by default and is turned
on in Settings.

- The key is protected by the Android Keystore and can only be used right
  after the biometric check.
- The master password always works as well.
- Fingerprint unlock turns itself off when fingerprints are added to the
  phone and when the master password is changed. Turn it on again
  afterwards.

### Automatic logout

- After Passdroid++ has been in the background for **5 seconds**. You can
  choose 5 or 30 seconds, 1 or 5 minutes, or turn "Log out on close" off.
- **When the screen turns off** (a setting, on by default).
- While the system file picker or image picker, Android's dialog that makes
  Passdroid++ the autofill service, or the home screen's dialog that adds a
  vault's shortcut, is open for Passdroid++, you get at least 2 minutes.
- Logging out forgets the key and everything that was decrypted.
- Unsaved changes on the add or edit screen are kept, encrypted, and
  offered after the next login, unless the entry has more than 1.5 MB of
  text.

### Clipboard

- Copied passwords, 2FA codes and notes are marked as sensitive, so Android
  13 and later don't show them in the clipboard preview.
- With "Auto clear clipboard" (on by default) they are removed after about 45
  seconds, at the latest within a minute, and when the screen turns off.
- Where Android lets Passdroid++ read the clipboard, which since Android 10 is
  only while it is open, something you copied in another app in the meantime
  is left alone.

### Autofill

On Android 8.0 and later Passdroid++ can fill your logins into other apps
and browsers. Turn it on in Settings → "Autofill service", which asks
Android to use Passdroid++, and tap it again to turn it off. Choosing
Passdroid++ as the autofill service in Android's settings works too. Then,
in Chrome, tap More (⋮) → Settings → "Autofill and passwords" → "Autofill
settings", select "Autofill using another service" and tap "Restart Chrome"
(see [Chrome Help](https://support.google.com/chrome/answer/142893?co=GENIE.Platform%3DAndroid)).
A browser that has its own password manager and no setting to use another
autofill service, such as Opera, doesn't ask Passdroid++, so nothing is
offered there.

- On a login form, Passdroid++ shows up with its icon in the autofill
  suggestions. Tap it, log in if you aren't logged in, with the master
  password or the fingerprint, and tap the entry to fill in. Nothing is
  filled in before you tap an entry, and the usual automatic logout follows.
- With several vaults, Passdroid++ fills only from the vault you are logged
  into, never from another one, such as the first one or "Default", nor
  from all of them. Logged out, the login screen opens on the vault chosen
  last, and you can choose another one there, but not add one. Logged in,
  the list of entries opens straight away with that vault's entries: to
  fill from another vault, log out in Passdroid++ first.
- A login stored in several vaults is offered only from the vault you are
  logged into. There is no search across vaults: each vault has its own
  master password, and only one is unlocked at a time.
- With several vaults, the list of entries to fill shows the vault's name
  at the top, as the app's list of entries does.
- In Chrome, Firefox, Firefox Focus, Brave, Edge, Samsung Internet, Vivaldi
  and DuckDuckGo, the entries whose URL matches the site come first and fill
  in right away. Passdroid++ checks by its signature that the browser is the
  real one.
- In other apps, and for an entry whose URL doesn't match the site, pick the
  entry from the list or the search, and confirm that it goes into the app
  or the site the screen names.
- The login field gets the username or the email, whichever it asks for,
  else the other.
- Passdroid++ doesn't save new logins, and doesn't support passkeys.

### 2FA codes

- Store a 2FA secret in an entry: the key a service shows for manual setup,
  or an `otpauth://totp/` link. The entry shows the current code and how long
  it is valid. A tap copies it, or a long press with "Tap to copy" off.
- The **2FA codes screen** (the clock icon in the list) shows the codes of
  all entries, with a bar that shows how long they are valid. A tap copies a
  code, a long press opens the entry. Like the list, it shows the username
  or email next to the system unless "Display username" is off, and it lists
  the pinned entries first. It has the list's search and menu, and says
  "2FA codes" at the top, with more than one vault after the vault's name.
  The list icon returns to the list. Back returns to the screen the vault
  opens with (see "Screen after login" under [Vaults](#vaults)), and there
  asks whether to log out.
- **Scan a setup QR code** with the camera, or read it from an image such as
  a screenshot. Empty system, email and username fields are filled in from
  the QR code. The camera permission is asked for when the scanner is first
  opened.
- **Bring your 2FA secrets** from another authenticator app, see [Moving from
  an authenticator app](#moving-from-an-authenticator-app).
- **Show a 2FA secret as a QR code**, to move it to a separate authenticator
  app.
- SHA-1, SHA-256 and SHA-512, 6 to 8 digits and any period are supported.
  Counter-based codes (HOTP) are not.

### Password generator

- Open it from the list menu, or from the add and edit screens to fill in the
  password.
- On the add and edit screens, "Generate password" fills in a new password
  right away, with the length and characters last chosen in the generator;
  the button next to it opens the generator. It asks before replacing a
  password it didn't generate.
- Letters and digits, letters only, digits only, or letters, digits and
  symbols, up to 99 characters. The length and the characters are
  remembered. The default is 17 letters and digits.
- The strength is shown in bits, rated from "very weak" to "excellent".

### Import and export

- **Export** to a file you choose, encrypted (recommended) or unencrypted XML.
  An encrypted export needs the master password that was current when it was
  made, and a modified file is not imported. An unencrypted export asks for
  the master password first.
- Exports include the vault's screen after login and your settings, except
  fingerprint unlock and the autofill service.
- **Import** a file: Passdroid++ first shows how many entries it holds and
  which of the vault's settings, such as the screen after login, it would
  change. An encrypted file made with the current master password opens
  directly; for one made with another master password, "Enter password"
  asks for that password first. Exports of the original Passdroid can be
  imported.
- A file in a newer format, from a later version of Passdroid++, is refused
  until you update Passdroid++.
- **Importing an export of Passdroid++ or Passdroid replaces all entries**
  with those in the file. The file's screen after login is set only if "Also
  set this vault's settings" is ticked, and its app settings, the same in
  every vault, are applied only if "Also apply the app's settings" is
  ticked. Each box lists the settings that would change, shows only when
  some would, and is ticked at first. The vault keeps its own screen after
  login with the first box unticked, and for a file without one. A file
  without entries isn't imported, so an import never leaves the vault empty.
  The message after the import lists each setting it changed, the screen
  after login first, with its new value under it and the old one in grey.
- **Import from another password manager**: the unencrypted exports of
  Bitwarden (JSON or CSV), 1Password (1PUX or CSV), Proton Pass (ZIP or CSV),
  LastPass, KeePassXC, KeePass, Firefox, Apple Passwords and Chrome (CSV) can
  be imported too. So can Bitwarden's password protected JSON, Proton Pass's
  export encrypted with PGP and the databases of KeePass and KeePassXC (KDBX
  4), for which "Enter password" asks for the password of the file. Their
  entries are **added** to those of the vault, except those it already has.
  See [Moving from another password
  manager](#moving-from-another-password-manager).
- **Import from an authenticator app**: the JSON files of Aegis, encrypted or
  not, the unencrypted ones of 2FAS, and the QR codes Google Authenticator
  exports accounts with. Each 2FA secret is **added to the entry** of its
  account, or as a new entry if the vault has none. See [Moving from an
  authenticator app](#moving-from-an-authenticator-app).
- A file to import can have at most 10 MB. In a ZIP file of another password
  manager, only the file with the entries counts, not the attachments; a
  KeePass database counts with its attachments.
- An entry can have at most 1.5 MB of text. A file with a larger one, e.g.
  with a very long note, is refused, since Android couldn't load the entry
  again: shorten its text in the other app and export again.
- After importing an unencrypted file, Passdroid++ offers to delete it.
- **Restore a backup** into a new vault, on the welcome screen before setting
  up a master password, or when you [add a vault](#vaults): "Restore from a
  backup" picks the file. For an encrypted one, enter the master password it
  was made with, or for another app's file the password of the file. If the
  backup's app settings differ from the current ones, Passdroid++ then asks
  whether to apply them; the entries and the screen after login are always
  restored. Keep the backup's password as the vault's master password or
  choose a new one in the screen's fields. If a vault you add has no name yet,
  keeping the password asks for it. A file in the clear, and one of another
  app, always takes a new one. The vault then opens with the backup's screen
  after login; one added in Settings opens once you log into it, and the vault
  you are in stays as it is. The message after the restore lists the backup's
  screen after login, unless it is the entries, before the app's settings that
  changed. The export of another password manager and the file of an
  authenticator app can be picked there too.

### Appearance

- Light or dark theme, or follow the system setting.
- The values of the entries and the master password fields can use a
  monospace font (Roboto Mono), which makes characters like 0 and O or l
  and 1 easier to tell apart; the values also in a small, normal or large
  size. Text follows the system font size.
- Dates in the format of the device, or as year-month-day (2026-10-25 14:30).

### Privacy

- **No internet permission.** The only permissions that give access to
  anything are the camera, for scanning QR codes, and biometrics, for
  fingerprint unlock. Android may also list one that only keeps the app's
  internal messages to the app itself.
- **Android backup is off**, so the database is not copied to the cloud.
  Encrypted exports are your backup, see [Backups](#backups).
- **Autofill**, if you turn it on: other apps can ask for a login, but get
  only the entry you pick, and nothing before you pick it. To name the app
  that asks, Passdroid++ can see which apps with a launcher icon are
  installed.
- Screenshots and the preview in the recent apps are blocked on the screens
  that show your data and where you set up, log in with or change the master
  password.
- On the screens where you type secrets, the keyboard is asked not to learn
  from what you type, and autofill services are kept out.
- On Android 14 and later, passwords and 2FA codes are hidden from
  accessibility services, except tools such as screen readers.

## Compared with other password managers

| | Passdroid++ | [KeePassDX](https://www.keepassdx.com) | [Bitwarden](https://bitwarden.com) | [Proton Pass](https://proton.me/pass) | [1Password](https://1password.com) | [Google Password Manager](https://passwords.google) |
|---|---|---|---|---|---|---|
| Open source | Yes (GPL-3.0) | Yes (GPL-3.0) | Yes | Yes | No | No |
| Price | Free | Free | Free, paid plans | Free, paid plans | Paid only | Free |
| Account needed | No | No | Yes | Yes | Yes | Yes (Google) |
| Internet access | None | None | Yes | Yes | Yes | Yes |
| Sync between devices | No, encrypted exports by hand | Through a file you sync yourself | Its cloud or your own server | Its cloud | Its cloud | Your Google account |
| Platforms | Android | Android; its files open in KeePass apps on all platforms | Android, iOS, desktop, browsers | Android, iOS, desktop, browsers | Android, iOS, desktop, browsers | Android, Chrome, iOS |
| Autofill in other apps | Yes | Yes | Yes | Yes | Yes | Yes |
| Passkeys | No | Yes | Yes | Yes | Yes | Yes |
| 2FA codes (TOTP) | Yes | Yes | Paid plans | Paid plans | Yes | No |
| Import from other managers | CSV; also Bitwarden's JSON and Proton Pass's ZIP, unencrypted or encrypted with a password, 1Password's 1PUX and KeePass databases (KDBX 4) | KeePass files | Yes | Yes | Yes | CSV |
| Independent security audit | No | None published | Yes | Yes | Yes | None published |

Passdroid++ suits you if you want your passwords on one phone, with no
account, no cloud and no internet access.

As of November 2026, from each app's own website and documentation.

## Installing

- Android 7.0 or later. Fingerprint unlock needs Android 9 or later,
  autofill and the shortcuts of vaults on the home screen Android 8.0 or
  later. A camera is optional.
- Passdroid++ is not on Google Play. Download `Passdroid_v<version>.apk` from
  the [releases](https://github.com/jurakovic/passdroid/releases) and open it
  on the phone. The first time, Android asks you to allow installing apps
  from the browser or the file manager.
- Releases marked as pre-release are previews of the next version.
- `checksums.txt` in each release has the SHA-256 checksum of the APK.
- [Obtainium](https://github.com/ImranR98/Obtainium) can watch the releases
  and install updates.
- The application id is `com.jurakovic.passdroid`, so Passdroid++ installs
  next to the original Passdroid and doesn't share its data.

## Moving from the original Passdroid

1. In the original app, go to Settings → Import / Export → Export to file,
   check "Encrypt the exported file" and export. It writes
   `passdroid_db.xml` to the phone's storage.
2. In Passdroid++, tap "Restore from a backup" on the welcome screen, pick
   the file, and enter the master password of the original app. Then choose
   a new master password of at least 15 characters, since the original one
   was used with the weak key. If Passdroid++ is set up already, go to
   Settings → Import / Export → Import from file instead.
3. Check that all entries are there. Then delete the export file and
   uninstall the original app.

The original Passdroid derives its key from the master password in a very
weak way: anyone with a copy of its database or of an export can try
passwords extremely fast. Delete old copies wherever they are (cloud storage,
email), and if one may have leaked, don't reuse that master password. See
[INTERNALS.md](INTERNALS.md#legacy-formats).

## Moving from another password manager

1. In the other app, export your passwords in one of these formats. Choose one
   that is encrypted with a password where the app has it, so that your
   passwords are never in a file anyone can read; the others are **without
   encryption**. Passdroid++ tells by the file's content which app it is from:

   | From | Export as |
   |---|---|
   | Bitwarden | ".json (Encrypted)" with the export type "Password protected"; or unencrypted: JSON, also in a ZIP file with the attachments, or CSV, which has less, e.g. not the date an entry was added |
   | 1Password | 1PUX; or CSV, which has less, e.g. not the date an entry was added |
   | Proton Pass | Encrypted with PGP, for which you set a passphrase, the password of the file; or unencrypted: ZIP, or CSV, which has less, e.g. no custom fields |
   | LastPass | CSV |
   | KeePassXC | The database itself, the `.kdbx` file, in the format KDBX 4, which you choose in the database settings under Security; or unencrypted: CSV |
   | KeePass | The database itself, the `.kdbx` file, in the format KDBX 4, which KeePass uses once Argon2 is the key derivation function in the database settings; or unencrypted: "KeePass CSV (1.x)" |
   | Firefox | CSV |
   | Apple Passwords | CSV |
   | Chrome and other browsers based on Chromium, Google Password Manager | CSV |

2. In a new Passdroid++, tap "Restore from a backup" on the welcome screen,
   pick the file, enter its password if it is encrypted, and choose a master
   password. If Passdroid++ is set up already, go to Settings → Import /
   Export → Import from file: the entries are added to those of the vault,
   except those it already has, so importing a file twice adds nothing the
   second time.
3. Check that all entries are there. Then **delete the file**. One without
   encryption holds your passwords for anyone to read, wherever it is:
   Passdroid++ offers to delete it from the phone.

What the entries get:

- The name, username, password, 2FA secret, URL and note, the email from
  Proton Pass, and the date an account was added, where the file has it.
- Tags stay tags. A folder, group or collection becomes a tag with its path,
  e.g. `Work/Servers`, and so does the vault if a file has the entries of
  several. An archived entry is tagged `Archived`.
- Favorites and pinned entries are pinned.
- Everything else goes into the note, below its text: custom fields, more
  URLs, the links of Android apps, and 2FA secrets Passdroid++ has no codes
  for, such as Steam's.

What isn't imported:

- Cards, identities, email aliases, SSH keys and other items that are no
  login or note. Passdroid++ says how many a file has.
- Attachments, the history of passwords, and passkeys. An account you log into
  with a passkey needs another way to log in before you delete the old app.
  From Bitwarden's JSON, Proton Pass's ZIP and KeePass databases, the note of
  such an entry says "Passkey: not imported"; the other files don't tell.
- Other encrypted exports, such as Bitwarden's with the export type "Account
  restricted", which only your Bitwarden account can open.
- KeePass databases in an earlier format, KDBX 3 or that of KeePass 1, and
  those that need a key file or a hardware key besides the password.
- An encrypted file that would take too much memory or time to open on a
  phone. Passdroid++ says so before it asks for the password. Lower the
  settings of the encryption in the other app, in Bitwarden under "Encryption
  key settings", in KeePass and KeePassXC in the database settings, and export
  again.

## Moving from an authenticator app

1. In the other app, export your accounts:

   | From | Export |
   |---|---|
   | Aegis | Settings → Import & Export → Export, as "Aegis (.JSON)" and with "Encrypt the vault" ticked. The password of the file is that of Aegis, or the separate one you set there for backups and exports |
   | 2FAS | A backup file, with "Export file without password" ticked |
   | Google Authenticator | "Transfer accounts" → "Export accounts", which shows QR codes with up to ten accounts each |

2. Import them in Passdroid++. The screen shows what an import does with the
   2FA secrets before it stores anything:
   - **A file**: go to Settings → Import / Export → Import from file and pick
     it. For the encrypted one of Aegis, "Enter password" asks for its
     password. In a new Passdroid++, you can also tap "Restore from a backup"
     on the welcome screen, pick the file and choose a master password: each
     account then becomes an entry.
   - **QR codes**: go to Settings → Import / Export → Import from Google
     Authenticator and scan each code. The screen says how many are still
     missing. You can import without them and scan the export again later. If
     Google Authenticator is on the same phone, take photos of the codes with
     another device, bring them to the phone, and choose "Read from image".
3. Compare some codes with those of the other app. Then **delete the file, or
   the photos** of the QR codes, wherever they are. Unless the file is
   encrypted, they hold your 2FA secrets for anyone to read: Passdroid++
   offers to delete an unencrypted file from the phone.

What happens to the 2FA secrets:

- A secret is added to the entry of its account: the one with the same name
  and the same username or email, if it has no 2FA secret yet. Upper and
  lower case don't matter, but the names must be the same otherwise: the
  secret of `GitHub` isn't added to `github.com`. The entry's other fields
  stay as they are, except that a note from Aegis goes below its own.
- If there is no such entry, or more than one, the secret becomes a new
  entry with the name and the account. You can copy the secret to the entry
  it belongs to, and delete the new one.
- A 2FA secret of the vault is never replaced: if the account's entry has
  another one, the imported secret becomes a new entry too.
- A secret that is already in the vault, whatever its entry is called, is
  left out, so importing an export twice changes nothing the second time.
- A new entry gets the groups as tags, and a favorite of Aegis is pinned.

What isn't imported:

- Accounts Passdroid++ has no codes for: counter-based ones (HOTP), those of
  Steam and Yandex, mOTP, and codes with other algorithms than SHA-1, SHA-256
  and SHA-512 or with fewer than 6 or more than 8 digits. Passdroid++ says how
  many an export has. Keep the other app for them.
- Encrypted files of 2FAS, and one of Aegis that would take too much memory to
  open on a phone, which only happens if its settings were changed by hand.

To keep the 2FA secrets apart from the passwords, add a [vault](#vaults) for
them. A file can be restored while you add it, with "Restore from a backup";
for the QR codes of Google Authenticator, log into the new vault and import
them there. "Screen after login" lets it open with the codes. What it means to
keep both in one vault is in [INTERNALS.md](INTERNALS.md#decisions).

## Backups

Android backup is off, so make an encrypted export now and then and keep it
somewhere safe, e.g. on your computer. An export opens with the master
password that was current when it was made, so make a new one after
changing the master password. To move to a new phone, restore the export on
the welcome screen of the freshly installed app. An export holds one vault:
with several, export each, restore one on the welcome screen, and restore each
of the others while you add its vault.

## Changes from Passdroid 2.3

Passdroid 2.3, the last release of the original Passdroid, is the baseline
of Passdroid++.

### Security

- **Key derivation:** PBKDF2-HMAC-SHA256 with 600,000 iterations and a random
  salt. Passdroid 2.3 used a single HMAC-SHA256 with a fixed key and no salt,
  so a copied database or export could be attacked very fast. Its exports
  can still be imported, and are then stored with the new key derivation.
- **Encrypted exports:** AES-256-GCM, which also detects changes to the file.
  2.3 used AES-CBC with a fixed IV and no authentication.
- Random values (IVs and salts) come from `SecureRandom` instead of
  `java.util.Random`, which is not secure.
- Master passwords need at least 15 characters. 2.3 accepted any, even an
  empty one.
- Every logout, also the automatic ones, wipes the key and the decrypted
  entries; 2.3 only did that for a logout from the menu. Passwords and 2FA
  secrets are only decrypted while they are shown, copied or edited, a
  password also when you fill it into another app, 2FA secrets also for
  their codes, an entry's for a copy or a move to another vault, and all of
  them for an export, for an import from another password manager or an
  authenticator app, which looks for what the vault already has, and for a
  change of the encryption key, e.g. to a new master password: these decrypt
  copies of all entries and drop them afterwards. The statistics decrypt them
  only into memory that is wiped right away.
- Copied passwords are removed from the clipboard after 45 seconds and are
  hidden in the clipboard preview. 2.3 only cleared the clipboard when the
  screen turned off.
- Android backup is off, the keyboard and autofill are kept out of what you
  type, and passwords are hidden from accessibility services.
- Imports read at most 10 MB, counted unpacked in a ZIP file, and reject XML
  that could expand to huge amounts of text, entries of more than 1.5 MB of
  text, which would keep the vault from opening again, and other apps'
  encrypted files that would take too much memory or time to open.
- Uses the standard crypto provider instead of Android's deprecated
  BouncyCastle one. The encryption is the same.
- Generated passwords are 17 characters long by default instead of 10.

### New features

- Fingerprint unlock.
- Vaults, each with its own master password and entries.
- Autofill of logins in other apps and browsers.
- Email, 2FA secret and date fields.
- Tags, any number for each entry.
- 2FA codes on the entry and on their own screen, scanning of setup QR codes,
  and showing a secret as a QR code.
- Search also matches the username, the email and the tags, not only the
  system.
- Pin entries to the top of the lists, e.g. the ones you use often.
- Dark theme and a theme setting, a monospace font option and a font size
  setting.
- Copy values with a tap, and an eye button for the password and the 2FA
  secret.
- Settings for the logout delay and for logging out when the screen turns
  off.
- Strength rating in the password generator.
- Settings are included in exports.
- Import of the unencrypted exports of other password managers and of the
  authenticator apps Aegis, 2FAS and Google Authenticator, of the encrypted
  ones of Bitwarden, with a password, Proton Pass and Aegis, and of KeePass
  databases.

### Bugs fixed from 2.3

- A value containing `]]>` made the export impossible to import.
- Control characters in a value, e.g. from pasted text, made the export
  impossible to import.
- With a search active, a long press copied the password of another entry.
- "Log out on close" was ignored: the app always logged out after 5 seconds.
- Editing an entry could save it without a system name.
- An encrypted file that couldn't be imported for another reason, e.g. a
  newer file format, was reported as a wrong password.

### Updated for current Android

- Targets Android 17 (API 37) and builds with current Android tools. Android
  7.0 is still the minimum.
- Import and export go through the system file picker, without the storage
  permission, which newer Android versions no longer grant.
- No more crashes with the alarm and broadcast rules of Android 12 and 14.
  The back gesture and the edge-to-edge screens of newer Android versions
  are handled.
- The logout also works with the delayed broadcasts of Android 14, and a
  screen that Android restores after closing the app in the background
  doesn't show anything without a login.
- Material themes, so the app looks the same on all devices.
- A new application id, so it installs next to the original.
- Unit tests, a GitHub workflow that checks every change to the code, and
  one that publishes signed releases.

## Documentation

[INTERNALS.md](INTERNALS.md): building Passdroid++ from source, how it
works, the database and file formats, the security design with its threat
model, trade-offs and open items, and releasing.

## License

Passdroid++ is free software under the GNU General Public License, version 3
or later, see [LICENSE.TXT](LICENSE.TXT). Copyright (C) 2009-2019 Magnus
Eriksson, and the contributors of Passdroid.

It includes the Roboto Mono font (SIL Open Font License 1.1, see
`app/src/main/assets/fonts/RobotoMono-OFL.txt`) and uses ZXing and CameraX
(Apache License 2.0) and BouncyCastle (MIT License). The application icon is
by VisualPharm.
