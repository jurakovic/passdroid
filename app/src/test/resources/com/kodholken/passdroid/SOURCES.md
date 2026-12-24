# Test files

Exports of other apps, as they or other projects made them. All data in them
is made up.

From [KeePassXC](https://github.com/keepassxreboot/keepassxc) (GPL-2.0 or
GPL-3.0), `tests/data/` at commit `2413eacab4915fedc98ea90e58400374bcb70429`:

| File | Password | What it is |
|---|---|---|
| `bitwarden_encrypted_export.json` | `a` | Bitwarden's password protected JSON export, PBKDF2 |
| `bitwarden_encrypted_argon2id_export.json` | `a` | The same with Argon2id |
| `keepass_format400.kdbx` (`Format400.kdbx`) | `t` | A KDBX 4 database of KeePass: Argon2d, ChaCha20, an attachment, a text of its own |
| `keepass_aes_kdf.kdbx` (`NewDatabaseBrowser.kdbx`) | `a` | A KDBX 4 database with AES-KDF by its KDBX 3 id, not compressed, with `TOTP Seed` and a history |
| `keepass_format300.kdbx` (`Format300.kdbx`) | not needed | A KDBX 3 database |

From [keepass-rs](https://github.com/sseemayer/keepass-rs) (MIT License,
Copyright (c) 2019 Stefan Seemayer), `tests/resources/` at commit
`4abbda8b4c2610695b421f5101098000c1fd349f`, KDBX 4 databases:

| File | Password | What it is |
|---|---|---|
| `keepass_rs_argon2id_twofish.kdbx` (`test_db_kdbx4_with_password_argon2id_twofish.kdbx`) | `demopass` | Argon2id, Twofish |
| `keepass_rs_argon2.kdbx` (`test_db_kdbx4_with_password_argon2.kdbx`) | `demopass` | Argon2d, AES |
| `keepass_rs_deleted_entry.kdbx` (`test_db_kdbx4_with_password_deleted_entry.kdbx`) | `demopass` | With a list of deleted entries |
| `keepass_41_aes.kdbx` (`test_db_kdbx41_with_password_aes.kdbx`) | `demopass` | KDBX 4.1, by KeePass |
| `keepass_rs_totp_sha512.kdbx` (`test_db_kdbx4_with_totp_sha512_entry.kdbx`) | `test` | A 2FA secret with SHA-512 |

Made for these tests with `keepassxc-cli` 2.7.6, from an XML file with
`import`, then `attachment-import` and `edit`:

| File | Password | What it is |
|---|---|---|
| `keepassxc_cli.kdbx` | `žaba p4ss` | A KDBX 4 database with groups in each other, tags, a 2FA secret, a second URL, a protected text, texts of a passkey, an attachment, a history and an entry in the recycle bin |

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
