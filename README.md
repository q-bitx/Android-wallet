# Q-BitX Android Wallet

Q-BitX wallet for Android with local Dilithium3 signing, 24-word recovery,
native `dil1q` and legacy `M` address support, QR codes, balances, transaction
history, and 17 interface languages. Based on L2b2n's MIT-licensed Android wallet.
See [LICENSE](LICENSE) and [NOTICE](NOTICE.md).

## Install or update

1. Download [QBitX-Android-0.1.2.apk](https://github.com/q-bitx/Android-wallet/releases/download/v0.1.2/QBitX-Android-0.1.2.apk)
   from the [official GitHub release](https://github.com/q-bitx/Android-wallet/releases/tag/v0.1.2).
   The release also includes a SHA-256 checksum.
2. On Android 8.0 or later, open the APK. If Android prompts you, allow installs
   from the browser or file manager you used. You can turn that permission off
   again after installation. Set an Android screen lock before opening the wallet.
3. If Q-BitX Wallet is already installed, install the update over it. Keep a verified backup
   before updating and do not uninstall or clear app data to apply this release.
   The visible version is 0.1.2 and its Android version code is 39.

On Windows, compare the hash with the release checksum using PowerShell:

```powershell
Get-FileHash .\QBitX-Android-0.1.2.apk -Algorithm SHA256
```

## Create or restore a wallet

- **Create.** Choose your language, tap **Create Wallet**, and write down the
  24 English words in order. Enter words 4, 12 and 20 when prompted and complete
  the two safety questions. A new wallet starts with two native PQ accounts.
- **Restore from words.** Tap **Import Wallet**, enter the 24 words, and tap
  **Import**. Recovery restores the first two accounts from that seed. Re-add
  any later accounts in their original order. An unrelated seed cannot restore
  separately imported keys. See [Seed format](SEED_FORMAT.md).
- **Restore from a file.** Tap **Import Wallet → Import from file (wallet.dat)**
  and select an unencrypted Q-BitX Core SQLite backup. If Android asks for your
  device PIN when you return from Files, confirm it to continue the import. The app imports its
  supported PQ keys as separate accounts. For the supported formats and limits,
  see [wallet.dat compatibility](WALLET_DAT.md).
- **Back up all accounts.** Open **Settings → Export wallet.dat** and save the
  file offline. It is unencrypted and contains all wallet keys stored in the app.
  To use it on a PC, load a copy as a separate wallet in compatible Q-BitX Core
  and retain the original desktop backup.

Keep the words and backup file private. Anyone with either can spend the funds
controlled by the corresponding keys. The Q-BitX team cannot recover lost keys.

## Receive and send QBX

1. Select the account from the wallet selector. The displayed balance belongs to
   that account. Tap **Receive** to copy its address or show its QR code. Use
   **All addresses** to view the addresses for a wallet or across wallets.
2. To make a payment, tap **Send**, enter the recipient address and amount, and
   select a fee rate. If the node returns identical rates, the app groups them
   into one option. Review the destination, amount and final fee before approving
   the transaction. The phone signs it locally and sends the signed transaction
   to the configured node.
3. Tap **History** to check the payment status. If the result of a submission is
   uncertain, check its status before attempting the payment again.

The default node is `https://rpc.qbitx.org/`. The app can show current balances
and track locally known payments. Full historical discovery after restoring a
wallet is limited by the RPC node's available indexes. See [RPC compatibility](RPC_COMPATIBILITY.md).

## Build and verification

The app uses Java 17, Gradle 8.7, Android SDK 36, NDK 26.3.11579264 and
CMake 3.22.1. Configure JAVA_HOME and ANDROID_HOME, then run:

```sh
gradle testDebugUnitTest lintDebug assembleRelease
```

The release APK runs with debugging disabled. It retains the historical Android
Debug signing certificate to support in-place updates from the previews.
See the [security review](SECURITY_REVIEW.md) for scope and limitations. The
GitHub release status denotes the first stable distribution of this app. The
project has no independent production security certification.
