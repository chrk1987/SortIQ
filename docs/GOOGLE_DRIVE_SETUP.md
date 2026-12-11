# Google Drive cleanup: one-time setup

StorIQ's Drive cleanup uses Google's Authorization API and the Drive v3 REST API.
Google only issues tokens to apps registered in a Google Cloud project. Until then,
sign-in fails with `UNREGISTERED_ON_API_CONSOLE`.

## 1. Google Cloud project
1. Open https://console.cloud.google.com/ and create (or pick) a project.
2. **APIs & Services → Library**: enable **Google Drive API**.

## 2. OAuth consent screen
1. **APIs & Services → OAuth consent screen** → User type **External**.
2. App name `StorIQ`, support email, developer email.
3. **Scopes**: add `https://www.googleapis.com/auth/drive`.
4. **Test users**: add every Google account that will test Drive cleanup (up to 100).
   While the app is in *Testing*, only these accounts can sign in, and no Google review is needed.

## 3. Android OAuth clients (one per signing key)
**Credentials → Create credentials → OAuth client ID → Android**:

| Build   | Package name           | SHA-1 |
|---------|------------------------|-------|
| Debug   | `com.storiq.app.debug` | `52:05:00:89:3B:1C:E2:A3:10:49:C1:B6:3F:C2:5E:84:46:22:1D:D5` |
| Release | `com.storiq.app`       | `69:93:8D:B7:87:AE:41:B7:95:2A:3B:D0:83:67:35:44:2B:CB:25:FB` |

Print fingerprints again with:
```
keytool -list -v -keystore debug.keystore -storepass android -alias androiddebugkey
keytool -list -v -keystore my-upload-key.jks -alias upload
```
When the app ships on Google Play with Play App Signing, also add a client with the
**App signing key** SHA-1 from Play Console → Setup → App integrity.

No code change and no `google-services.json` is needed for Drive. Changes take a few minutes to apply.

**Current setup (development):** Google Cloud project `cardatax` (shared with CarDataX), Android client
`135997163812-sv8smfo043hl010sdppiuggdlkbhmnul.apps.googleusercontent.com` for the debug build.
The consent screen therefore shows "CarDataX". Before release, move to a dedicated StorIQ project.

## 4. Before public release
`auth/drive` is a **restricted** scope. Publishing to all users needs Google's OAuth
verification plus an annual third-party security assessment (CASA). Plan for this before
release, or ship Drive cleanup to test users only.

## Why not Google Photos?
Since March 2025 the Google Photos Library API only exposes media the app itself uploaded.
Third-party apps can no longer list or delete a user's existing Photos library.
