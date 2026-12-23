# Test files

Exports of other apps, as they or other projects made them. All data in them
is made up.

From [KeePassXC](https://github.com/keepassxreboot/keepassxc) (GPL-2.0 or
GPL-3.0), `tests/data/` at commit `2413eacab4915fedc98ea90e58400374bcb70429`:

| File | Password | What it is |
|---|---|---|
| `bitwarden_encrypted_export.json` | `a` | Bitwarden's password protected JSON export, PBKDF2 |
| `bitwarden_encrypted_argon2id_export.json` | `a` | The same with Argon2id |

From [Aegis](https://github.com/beemdevelopment/Aegis) (GPL-3.0),
`app/src/test/resources/com/beemdevelopment/aegis/importers/` at commit
`d5b5246efee1fa2c0cf2466e3df87a4f8b33a2f8`:

| File | Password | What it is |
|---|---|---|
| `aegis_encrypted.json` | `test` | Aegis's encrypted export |

From [Proton Pass](https://github.com/ProtonMail/WebClients) (GPL-3.0),
`packages/pass/lib/import/providers/protonpass/mocks/pgp-export.zip` at commit
`5a3351530e61bd90be28f9da744ed2ebea77c5d8`:

| File | Password | What it is |
|---|---|---|
| `proton_pass_unknown_password.zip` | not published | Proton Pass's export encrypted with PGP |

Made for these tests with `@protontech/openpgp` 6.3.1, the library Proton Pass
encrypts its exports with, and its settings (`encryptPassExport()`):

| File | Password | What it is |
|---|---|---|
| `proton_pass_export.pgp` | `žaba p4ss` | The file in the ZIP file, with the key derivation Proton Pass uses today |
| `proton_pass_argon2_export.pgp` | `žaba p4ss` | The same with Argon2, which the library offers too |
