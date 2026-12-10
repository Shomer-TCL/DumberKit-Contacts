# Contacts: Flip 2 acceptance

Use a spare Flip 2, test accounts and synthetic contact cards. Do not test moves,
deletions, restores, or permissions against a live address book. Test the FOSS
debug APK first and the intended signed install separately.

| Area | Test | Expected |
|---|---|---|
| Keypad and search | Hold Call, #, OK and digits in the letter picker; type a search, press OK and Back rapidly, and switch tabs as the list changes | One action per intended press; focus never selects an arriving result accidentally. The active query/tab and item order stay correct when a refresh arrives. |
| Contact saves | Double-tap Save; revoke write permission or make an account unavailable before saving | A single write is submitted. A failed write leaves the editor open and permits retry. |
| Accounts and deletion | Make same-name entries in two test accounts; move or delete selected copies while one account is unavailable | The app operates on the intended rows and reports any partial or failed changes. Unselected copies remain, including after bulk delete from the list. |
| Group actions | Hold Call or # on a group contact. Open the group ringtone picker, change membership while it is open, then choose Silent | Only one action starts for a fresh key press. The ringtone applies to the captured members, and a provider failure is reported. |
| vCard import | Import vCard 3 and 4, URI-form phone numbers, repeated categories, unsupported optional data, and a large multi-contact file. Close Settings, then interrupt and reopen | Confirm before importing; preserve valid contact fields; report progress, ambiguity and partial failure without blindly retrying an uncertain insert. |
| Export scope | Exclude one of two test accounts, return through the document picker after recreating Settings, and open the output with another vCard reader | Only the chosen sources are exported. If the pending selection is missing, no unfiltered export takes place. Errors, including a failed writer, are surfaced. |
| Sharing | Share a synthetic contact with a long name and punctuation; cancel, repeat, and verify each vCard independently | One scoped, read-only share per user action, with files in the contact-share cache rather than a broad filesystem grant. |
| Private contacts | Open a hidden local contact in the app. In Settings turn sharing on/off and test with the intended companion app, with and without Contacts permission | In-app access still works. Companion access requires both the new opt-in and Android Contacts permission. The switch persists. |
| Automatic backups | Select a test destination; simulate a failed export or revoked destination and then a successful backup; turn backups off during pending work | Only a complete stored backup updates the successful-backup time. Existing backups survive failed attempts, and disabled jobs do not start another backup. |
| External intents | Use Android’s normal contact view/edit/create entry points and the user's explicit file picker | Supported system actions still open the intended contact or new-contact screen. Internal app routes are not exposed as external equivalents. |

A build or host test does not establish how a specific Contacts provider,
vendor firmware, or cloud account behaves. Confirm those paths before replacing
a working address book on a daily phone.
