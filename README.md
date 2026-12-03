# Midas (Android)

Mobile companion & responsive port of the **Midas** C# WPF CSV Search Engine.

## Features
- Multi-file CSV selection (Storage Access Framework)
- High-speed multi-threaded streaming search with Kotlin Coroutines
- Regex & Fixed-String modes + Ignore Case toggle
- Responsive UI: automatically adapts between Card view (phones) and Data Table view (tablets/landscape), with a 1-tap toggle in the top bar
- Copy selected row (tab-separated) & Export filtered results to UTF-8 CSV
- Custom Blue-themed Midas adaptive launcher icon

## How to build the `.apk`

### Option 1: Android Studio (Local)
1. Unzip `Midas-Android.zip` and open the folder in **Android Studio** (Ladybug or newer).
2. Let Gradle sync.
3. Click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. Your APK will be at `app/build/outputs/apk/debug/app-debug.apk`.

### Option 2: GitHub Actions (No Android Studio needed)
1. Upload the unzipped contents to a new GitHub repository.
2. Go to the **Actions** tab → **Build Midas APK** → **Run workflow**.
3. Download the compiled `Midas-APK` artifact (`.apk`) ready to install on any Android phone.
