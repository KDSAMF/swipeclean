# SwipeClean — Offline Android Gallery Cleaner

SwipeClean is a native Android gallery-review app. Swipe right to keep a photo or video and swipe left to add it to a deletion queue. Items are not deleted until the user confirms the Android system deletion request.

## Project

- Kotlin + Jetpack Compose + Material 3
- Android MediaStore gallery access (photos AND videos: JPG, JPEG, PNG, WEBP, MP4, MOV, etc.)
- Room database for local review decisions (KEEP/DELETE/Unreviewed)
- Coil for local image loading with thumbnail caching
- Tinder-style swipe cards with undo, haptics, pinch-to-zoom
- Pending deletion queue with Android MediaStore deletion API confirmation
- Summary screen with storage estimate
- Gallery filters: All media, Photos only, Videos only, Screenshots, Camera, Downloads
- Video thumbnails with duration badges
- Offline-only: no INTERNET permission, no backend, no analytics, no ads
- Android 10+ (minSdk 29), targetSdk 35

## Build in Android Studio

1. Install the current stable Android Studio and Android SDK Platform 35.
2. Open this `SwipeClean` directory (the directory containing `settings.gradle.kts`).
3. Allow Android Studio to sync Gradle and resolve the Android build dependencies.
4. Select a physical Android 10+ device or emulator containing local photos.
5. Press **Run**. The app requests photo access on first launch.

The installed app has no internet permission. Gradle may need internet during development to download build dependencies; this is separate from app runtime behavior.

## Build an APK with GitHub Actions

The repository includes `.github/workflows/android-build.yml`. Push the project to a GitHub repository and run **Build SwipeClean APK** from the Actions tab (or push to `main`/`master`). The workflow builds a debug APK and publishes it as the `SwipeClean-debug-apk` workflow artifact.

## Privacy and deletion

- Images are read from local MediaStore URIs.
- Swipe decisions are stored in the on-device Room database.
- Left swipes only queue URIs; they do not delete files.
- The header shows a delete-queue button (trash icon + count) whenever photos are marked for deletion, so the queue can be flushed at any time without finishing the review.
- Pressing back with a non-empty queue offers to delete the queued photos before closing.
- Final deletion is delegated to Android's user-approved MediaStore flow; afterwards the queue is reconciled against MediaStore and only confirmed deletions are reported as freed space.
- The app manifest intentionally does not request `INTERNET`.

## Notes

- Gallery categories are detected using MediaStore bucket names and relative paths; OEM folder naming can vary.
- Android 14+ selected-photo access is requested alongside full image access.
- The potential storage figure is the sum of MediaStore-reported sizes for queued photos; actual recovered space is only known after Android confirms deletion.
- Device testing is required for permission and deletion UX across Android versions.
