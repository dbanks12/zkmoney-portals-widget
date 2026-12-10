# zk.money Portals widget

An Android home-screen widget for the zk.money portals on Ethereum. It shows:

- the AZTEC price, market cap, and fully diluted valuation (FDV)
- the total value in the zk.money portals
- the deposits, withdrawals, and net flow of the last 24 hours, in total and for each portal
- the balance of each portal: V6 portals above a line, V5 portals below

The widget has no backend. Your phone reads free public APIs directly. It needs no account and no API key, and it collects no data.

It works on Android 8.0 or later, with any launcher that supports widgets.

<p>
  <img src="docs/widget.png" alt="The widget: AZTEC price, market cap, and FDV, the portal TVL, 24h flows, and the balance of each V6 and V5 portal" width="480">
</p>

<p>
  <img src="docs/home-screen.png" alt="The widget on an Android home screen" width="240">
  <img src="docs/app.png" alt="The app's help screen, with buttons to add the widget and to refresh it" width="240">
</p>

The screenshots come from an Android emulator on 10 December 2026.

## Install on your phone

You do not need a computer for these steps.

1. On your phone, open the [Releases page](https://github.com/dbanks12/zkmoney-portals-widget/releases/latest).
2. Under **Assets**, tap the file that ends in `.apk`, for example `zkmoney-portals-widget-v0.1.0.apk`. Your browser downloads it.
3. Open the downloaded file. You can tap the download notification, or open the **Files** app and go to **Downloads**.
4. Android may say that your browser is not allowed to install apps. Tap **Settings**, turn on **Allow from this source**, and go back.
5. Tap **Install**. If Google Play Protect warns about an unknown app, tap **More details**, then **Install anyway**. Play Protect warns about every app that does not come from the Play Store.
6. Go to your home screen. Touch and hold an empty space, then tap **Widgets**.
7. Scroll to **zk.money Portals**. Touch and hold the **zk.money portals** widget, drag it to the home screen, and lift your finger.

The widget fills in within a few seconds when the phone has a network. You can also open the **zk.money Portals** app and tap **Add widget to home screen**.

### Use the widget

- The widget refreshes about every 30 minutes when the phone has a network.
- Tap **↻** to refresh now. The status shows `refreshing` until the new values arrive.
- A value in grey comes from an earlier refresh, because the last read of it failed.
- The header shows `err` when any read of the last refresh failed.
- To make the widget bigger or smaller, touch and hold it, then drag its edges.

### Get updates automatically

[Obtainium](https://obtainium.imranr.dev/) installs updates straight from GitHub Releases.

1. Install Obtainium from its website or from F-Droid.
2. In Obtainium, tap **Add App**.
3. Paste `https://github.com/dbanks12/zkmoney-portals-widget` and tap **Add**.

Obtainium checks for new releases and offers each update. Without Obtainium, repeat steps 1 to 5 above with the newer APK. Your widget stays on the home screen.

### Check the APK signature (optional)

Each release APK is signed with the same key. Its SHA-256 certificate fingerprint is:

```
C7:96:D8:A4:9E:9A:3A:66:6D:35:F4:5B:76:B6:59:4C:5A:F2:09:E5:EF:28:B1:11:26:AB:F3:23:C6:E8:B6:67
```

Each release also has a `.sha256` file with the hash of the APK.

## Build from source

This section assumes no Android experience. It takes about 30 to 60 minutes the first time, mostly downloads.

### 1. Install Android Studio

Android Studio is the free Android development tool from Google. It includes a Java Development Kit (JDK), so you do not need to install Java yourself.

1. Download the latest stable version from [developer.android.com/studio](https://developer.android.com/studio).
2. Install it:
   - **Windows:** run the `.exe` installer and accept the defaults.
   - **macOS:** open the `.dmg` and drag Android Studio into **Applications**.
   - **Linux:** extract the archive, for example to `~/android-studio`, and run `bin/studio.sh`.
3. On the first start, choose the **Standard** setup. The wizard downloads the Android SDK. Accept the licenses when it asks.

If you want to build only from a terminal, you still need the Android SDK and a JDK. Install JDK 17 or later, for example [Eclipse Temurin 21](https://adoptium.net/). Then install the Android SDK through Android Studio once, or with the [command-line tools](https://developer.android.com/studio#command-line-tools-only).

### 2. Get the code

With git:

```bash
git clone https://github.com/dbanks12/zkmoney-portals-widget.git
```

Without git, open the repository page, click **Code**, then **Download ZIP**, and extract the ZIP.

### 3. Open the project

1. Start Android Studio.
2. Click **Open**, select the `zkmoney-portals-widget` folder, and click **OK**.
3. If Android Studio asks whether you trust the project, click **Trust Project**.

### 4. Sync Gradle

Gradle is the build tool. Android Studio starts a Gradle sync when it opens the project. The first sync downloads Gradle, the build plugins, and the libraries. A progress bar shows at the bottom of the window.

- If the sync does not start, click **File > Sync Project with Gradle Files**.
- If Android Studio says that SDK Platform 37 is missing, click the link in the message to install it. You can also open **Tools > SDK Manager**, check **Android SDK Platform 37** under **SDK Platforms**, and click **Apply**.

### 5. Build the APK

In Android Studio, click **Build > Generate App Bundles or APKs > Generate APKs**. When the build ends, click **locate** in the notification. The APK is `app/build/outputs/apk/debug/app-debug.apk`.

From a terminal, run these commands in the project folder:

```bash
./gradlew :app:testDebugUnitTest   # unit tests with saved API replies
./gradlew :app:assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/app-release.apk
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

The terminal build needs to know where the SDK is. Set `ANDROID_HOME` to the SDK folder, or write `sdk.dir=<path to the SDK>` in a file named `local.properties` in the project folder. Android Studio writes this file for you. The SDK folder is usually:

- **Windows:** `C:\Users\<you>\AppData\Local\Android\Sdk`
- **macOS:** `~/Library/Android/sdk`
- **Linux:** `~/Android/Sdk`

A local build signs the APK with your own debug key. Android does not let an APK with a different key update an installed app. To switch between your own build and a release from GitHub, uninstall the app first.

### 6. Install the APK on your phone

You can install with a USB cable and `adb`, or copy the APK to the phone.

**Option A: copy the APK to the phone (sideload)**

1. Copy the APK to the phone, for example with a USB cable, a cloud drive, or by email to yourself.
2. Open the APK on the phone and follow steps 3 to 7 of [Install on your phone](#install-on-your-phone).

**Option B: install with a USB cable and adb**

1. On the phone, open **Settings > About phone** and tap **Build number** seven times. Android says that you are now a developer.
2. Open **Settings > System > Developer options** and turn on **USB debugging**. The menu path differs a little between phone brands. Search the settings for "USB debugging" if you cannot find it.
3. Connect the phone to the computer with a USB cable.
4. On the phone, tap **Allow** when it asks to allow USB debugging from this computer.
5. In Android Studio, select your phone in the device list at the top and click the green **Run** button. Android Studio builds the app and installs it.

To use a terminal instead, find `adb` in the `platform-tools` folder of the SDK, then run:

```bash
adb devices                                            # your phone shows as "device"
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Then add the widget as in steps 6 and 7 of [Install on your phone](#install-on-your-phone).

### 7. Make a release

A push of a tag that starts with `v` starts the GitHub Actions workflow in `.github/workflows/release.yml`. The workflow runs the unit tests, builds the release APK, and attaches it to a new GitHub Release.

```bash
git tag v0.1.1
git push origin v0.1.1
```

The version code comes from the tag: `vX.Y.Z` gives `X*10000 + Y*100 + Z`.

The workflow signs the APK with the key in these repository secrets: `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD`. Without them, for example in a fork, the workflow signs with a debug key and prints a warning. A local release build reads the same names, with `RELEASE_KEYSTORE` as the path of the keystore file. Never commit a keystore. `.gitignore` ignores `*.jks` and `*.keystore`.

## Troubleshooting

**"App not installed" or "package conflicts with an existing package"**
An app with the same ID but a different signing key is already on the phone. This happens when you switch between your own build and a GitHub release. Uninstall **zk.money Portals**, then install again.

**"There was a problem parsing the package"**
The download is incomplete, or the phone runs Android 7 or older. Download the APK again. The app needs Android 8.0 or later.

**The install button is grey or does nothing**
Some phones block a tap while a screen filter or chat bubble draws over other apps. Close those and try again.

**The widget is not in the widgets list**
Restart the launcher or the phone after the install. Some launchers list widgets under the app name, **zk.money Portals**.

**The widget stays empty or shows `err`**
Check that the phone has internet access. Tap **↻**. The public APIs sometimes fail or limit requests, and the widget then keeps the last good values in grey. Taps within 30 seconds of the last refresh do nothing, to respect the free API limits.

**The widget does not refresh in the background**
Android delays background work in battery saver and Doze. Some phone brands stop background work of apps that you have not opened lately. Open **Settings > Apps > zk.money Portals > Battery** and choose **Unrestricted** or **Not optimized**.

**The bottom rows are cut off**
Touch and hold the widget and drag its bottom edge to make it taller. The widget needs about 3 home-screen rows.

**Gradle sync fails with "SDK location not found"**
Open the project once in Android Studio, or create `local.properties` as in step 5.

**Gradle sync fails with "Unsupported class file major version" or a Java version error**
The build needs JDK 17 or later. In Android Studio, open **Settings > Build, Execution, Deployment > Build Tools > Gradle** and set **Gradle JDK** to the bundled JetBrains Runtime (`jbr-21`). In a terminal, set `JAVA_HOME` to a JDK 17 or later.

**Gradle sync fails with "requires a newer version of Android Studio"**
Update Android Studio to the latest stable version with **Help > Check for Updates**.

**`adb devices` shows "unauthorized" or nothing**
Unlock the phone and accept the USB debugging prompt. Try another cable, because some cables only charge. On Windows, you may need the USB driver of your phone brand.

## Data sources

The phone calls these public services directly. None needs a key or an account.

| Value | Source | Fallback |
| --- | --- | --- |
| Portal balances and vault share prices | One JSON-RPC batch of `eth_call` to the [PublicNode](https://ethereum-rpc.publicnode.com) Ethereum node | [1rpc.io](https://1rpc.io/eth), then [Blockscout](https://eth.blockscout.com) for each portal |
| 24h flows | Blockscout token transfers for each portal | The last good flows, in grey |
| AZTEC price, market cap, FDV | [CoinGecko](https://www.coingecko.com/en/coins/aztec) | [DexScreener](https://dexscreener.com) |

DAI counts as one dollar. sUSDS and steakUSDC are ERC-4626 vaults, so the widget converts one share to its USDS or USDC value, and each of those counts as one dollar.

The widget counts flows with these rules:

- A deposit is a transfer of the portal's token into the portal from a per-user deposit contract.
- A withdrawal is a transfer out to the stablecoin or plain withdrawal executor.
- A transfer through the migration executor moves funds from V5 to V6. It is not a deposit or a withdrawal.
- The widget ignores every other transfer, such as a fee. Flows use today's price.

A normal refresh makes 7 requests. The portal list is in `app/src/main/kotlin/zkportals/widget/Portals.kt`. All addresses are public contracts.

## Battery

- WorkManager refreshes the widget every 30 minutes, and only when the phone has a network. The app holds no wake lock and runs no foreground service.
- When you remove the last widget from the home screen, the app cancels its schedule.

## License

MIT. See [LICENSE](LICENSE).
