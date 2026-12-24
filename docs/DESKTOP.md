# StorIQ for Linux and Windows

Finds duplicate and unwanted files in the folders you choose on this computer, external disks and Android phones. It covers file cleanup only:
the phone app's music, lyrics and Google Drive features are not included. The code is in `desktop/`.

Status: tested on Linux. The Windows installer was tested only under Wine (install and uninstall), so the app itself
still needs a try on a real Windows PC. Phone scanning was tested on a Redmi K50i
(Android 14); moving and putting back phone files only on a simulated phone.

## Install and run

Run the build commands from the project folder. They need Java 17 or newer, and a `local.properties` file with the
Android SDK path (`sdk.dir=/home/you/Android/Sdk`), because the phone app is in the same build.

### Linux (Ubuntu / Debian)
```
./gradlew :desktop:packageDeb
sudo apt install ./desktop/build/compose/binaries/main/deb/storiq_1.0.3_amd64.deb
```
Then open **StorIQ** from the apps menu. Java is included in the package.

To try it without installing:
```
./gradlew :desktop:run
```

### Windows (64-bit)
1. Copy `StorIQ-Setup-1.0.3.exe` to the Windows PC and double-click it. Java is included, and no administrator
   password is needed.
2. Windows may show "Windows protected your PC", because the installer is not signed with a paid certificate. Choose
   **More info → Run anyway**, but only for a file you built yourself or got from someone you trust.
3. Open **StorIQ** from the Start menu or the desktop.

To remove it, use **Settings → Apps → Installed apps → StorIQ**. Files in `StorIQ Trash` folders are not touched.

To build the installer on Linux:
```
sudo apt install nsis unzip curl
desktop/windows-installer/build-exe.sh
```
It is written to `desktop/build/windows/`. The first build downloads Java for Windows (47 MB).

## What to scan
| Good to scan | Avoid |
|---|---|
| Downloads | Code projects (Git, Android, Node and so on) |
| Pictures, Videos, Music, Documents | Folders where programs or games are installed |
| Phone backups and copied camera folders | Development tools such as the Android SDK or Flutter |
| External disks and USB drives | The whole home folder, if it holds projects or tools |

Projects and programs often need the same file in several places, so removing a "duplicate" there can break them.
StorIQ never suggests files in a Git project when you scan the main project folder or one above it. If you scan only a
subfolder of a project, or a project without Git, it can suggest images, documents and archives.

## Clean up a folder or external disk
1. Plug in the external disk. It should appear under **Drives** within a few seconds.
2. Click the disk, or **Add folder…** to see every drive and phone. Tick the folders you want, or click a folder's name to look inside it, then press **Done**.
   To scan the whole disk, tick **Everything on …**.
3. Press **Scan**. Scanning changes nothing.
4. Look through the lists. **Open** shows a file and **Folder** shows where it is.
5. Tick files yourself, or press **Select suggested**.
6. Press **Move to StorIQ Trash**.
7. To free the space, open **StorIQ Trash** and choose **Delete forever**. **Put back** restores the files instead.

Try a small folder first. A full disk can take a long time, because possible duplicates are read completely.

## Clean up a phone
1. On the phone, turn on **USB debugging**: tap **Settings → About phone → Build number** (**MIUI** or **OS version** on
   Xiaomi) 7 times, then look in **Developer options**.
2. Connect it by USB, unlock it and tap **Allow**. It appears under **Phone**, with its SD card if it has one.
3. Click it, tick folders such as DCIM, Download or WhatsApp, and scan as above.

- The computer needs Google's `adb` tool. On Ubuntu: `sudo apt install adb`. On Windows: unzip Google's
  [Platform-Tools](https://developer.android.com/tools/releases/platform-tools) as `platform-tools` in your user folder.
- The phone compares its own files, so nothing is copied to the computer. Keep it connected until the scan ends.
- Choose phone and disk folders together to see which photos are already backed up. Those copies are never suggested.
- Apps' private folders (`Android/data`, `Android/obb`) are skipped. iPhones are not supported.
- Turn USB debugging off again when you are done, especially before using public chargers or computers.

## What it finds
| List | What is in it | Suggested? |
|---|---|---|
| Duplicates | Files where every byte is the same (SHA-256 of the whole file). Files under 1 KB are ignored. | Extra copies of photos, videos, music, documents, archives and installers |
| Temporary files | Unfinished downloads, temp files and Office lock files over a day old, thumbnail caches, crash dumps, logs over 30 days old | Yes, except logs and crash dumps |
| Installers | Setup files such as `.msi`, `.deb` and `.apk`; `.exe`, `.iso` and AppImage only in Downloads | Setup files over 30 days old in Downloads |
| Large & old | Over 50 MB and not changed for 6 months | Never |
| Empty files, empty folders | Nothing inside | Never |

## How files are protected
- One copy of every duplicate always stays. This is checked again just before anything moves.
- A copy on a different drive is marked as a possible backup and is never suggested.
- A file that changed after the scan is left where it is.
- Hidden folders, system and program folders and `node_modules` are skipped.
- Files inside a Git project are never suggested.
- Removed files go to a `StorIQ Trash` folder inside the scanned folder, not the system's bin, because USB drives often
  have no bin. **Put back** never overwrites a file that is already there.

## For developers
Run the tests with `./gradlew :desktop:test`.
