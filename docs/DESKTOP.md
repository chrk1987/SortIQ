# StorIQ for Linux and Windows

Finds duplicate and unwanted files in the folders or external disks you choose. It covers file cleanup only:
the phone app's music, lyrics and Google Drive features are not included. The code is in `desktop/`.

Status: tested on Linux with sample files. Not yet tested on Windows or with a real external disk.

## Install and run

Run the build commands from the project folder. They need Java 17 or newer, and a `local.properties` file with the
Android SDK path (`sdk.dir=/home/you/Android/Sdk`), because the phone app is in the same build.

### Linux (Ubuntu / Debian)
```
./gradlew :desktop:packageDeb
sudo apt install ./desktop/build/compose/binaries/main/deb/storiq_1.0.0_amd64.deb
```
Then open **StorIQ** from the apps menu. Java is included in the package.

To try it without installing:
```
./gradlew :desktop:run
```

### Windows
The runnable jar can be built on any computer:
```
./gradlew :desktop:windowsJar
```
1. Copy `desktop/build/windows/StorIQ-windows.jar` to the Windows PC.
2. Install 64-bit Java 17 or newer on that PC.
3. Double-click the jar, or run `java -jar StorIQ-windows.jar`.

An `.msi` installer, with Java included, has to be built on a Windows PC. There is no `gradlew.bat` in the repository
yet, so install Gradle there and run `gradle wrapper` once to create it. Then:
```
gradlew.bat :desktop:packageMsi
```
The installer is written to `desktop\build\compose\binaries\main\msi\`.

## Clean up a folder or external disk
1. Plug in the external disk. It should appear under **Drives** within a few seconds.
2. Click the disk, or use **Add folder…** to choose folders.
3. Press **Scan**. Scanning changes nothing.
4. Look through the lists. **Open** shows a file and **Folder** shows where it is.
5. Tick files yourself, or press **Select suggested**.
6. Press **Move to StorIQ Trash**.
7. To free the space, open **StorIQ Trash** and choose **Delete forever**. **Put back** restores the files instead.

Try a small folder first. A full disk can take a long time, because possible duplicates are read completely.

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
