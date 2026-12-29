# Google Drive Sync — OAuth 2.0 Setup Guide

Sketchify syncs your notes, ink canvases, and pasted images directly to a private `Sketchify/` folder in **your own Google Drive**. Because Sketchify has no central cloud server, you create your own free personal Google Cloud OAuth credentials in about 5 minutes.

Sketchify only requests the minimal **`https://www.googleapis.com/auth/drive.file`** scope, which grants access exclusively to files and folders created by Sketchify—never to any other files in your Google Drive.

---

## Step 1 — Create a Google Cloud Project

1. Open [Google Cloud Console](https://console.cloud.google.com/) and sign in with your Google account.
2. Click the project selector dropdown in the top bar and choose **New Project**.
3. Name the project **`Sketchify Sync`** (or any name you prefer) and click **Create**.
4. Wait a few seconds for creation to finish, then select **`Sketchify Sync`** in the project selector.

---

## Step 2 — Enable the Google Drive API

1. In the left navigation menu, go to **APIs & Services → Library**.
2. Search for **`Google Drive API`**.
3. Click **Google Drive API**, then click **Enable**.

---

## Step 3 — Configure Google Auth Platform (Consent Screen & Scopes)

1. In the left navigation menu, go to **Google Auth Platform** (previously *APIs & Services → OAuth consent screen*).
2. If prompted, click **Get Started**:
   - **App name:** `Sketchify`
   - **User support email:** your Google email address
   - **Audience:** select **External**
   - **Contact Information:** your Google email address
   - Agree to the policy and click **Create**.
3. Add the minimal Drive scope:
   - Go to **Google Auth Platform → Data Access → Add or remove scopes**.
   - Filter for **`drive.file`** and check **`.../auth/drive.file`** (*See, edit, create, and delete only the specific Google Drive files you use with this app*).
   - Click **Update**, then **Save**.
4. Choose your **Publishing Status** (**Option A** or **Option B**):

### Option A — Quick Testing Mode (30-Second Setup)

Best if you want to start syncing immediately with zero extra pages.

1. Go to **Google Auth Platform → Audience**.
2. Keep Publishing Status as **Testing**.
3. Under **Test users**, click **+ Add users**, enter your Google email address, and click **Save**.

> **Note:** Google automatically expires OAuth refresh tokens after **7 days** while an app is in *Testing* mode. When it expires, Sketchify will prompt you to click **Sign in with Google** again (takes 5 seconds).

### Option B — Non-Expiring Production Mode (Free GitHub Pages)

Best if you want refresh tokens that stay signed in indefinitely without 7-day expiry.

1. Create a tiny public GitHub repository (for example, `sketchify-oauth-pages`) containing two static files:
   - `index.html`: a short page stating *"Personal Sketchify Sync OAuth application."*
   - `privacy.html`: a short privacy policy stating *"This personal application only accesses files it creates in your own Google Drive via the `drive.file` scope and does not transmit data to any third-party server."*
2. Enable **GitHub Pages** on that repository (**Settings → Pages → Deploy from branch `main`**) to get `https://<your-username>.github.io/sketchify-oauth-pages/`.
3. In Google Cloud Console, go to **Google Auth Platform → Branding**:
   - **Application home page:** `https://<your-username>.github.io/sketchify-oauth-pages/`
   - **Application privacy policy link:** `https://<your-username>.github.io/sketchify-oauth-pages/privacy.html`
   - Under **Authorized domains**, add `<your-username>.github.io`.
   - Click **Save**.
4. Go to **Google Auth Platform → Audience** and click **Publish App → Confirm** to move from *Testing* to **In Production**.
   - You do **not** need to submit for Google public app verification for personal use.
   - When you sign in on your own account, Google will show a one-time *"Google hasn't verified this app"* screen—click **Advanced → Go to Sketchify (unsafe)** to approve your own project.

---

## Step 4 — Create Desktop OAuth Credentials (Windows)

1. Go to **Google Auth Platform → Clients** (or **APIs & Services → Credentials → + Create Credentials → OAuth client ID**).
2. Click **+ Create Client**:
   - **Application type:** **Desktop app**
   - **Name:** `Sketchify Windows`
3. Click **Create**.
4. Copy both values from the confirmation dialog (or download the JSON for backup):
   - **Client ID** (ends in `.apps.googleusercontent.com`)
   - **Client Secret** (starts with `GOCSPX-...`)

> Google requires both the **Client ID** and **Client Secret** for Desktop OAuth clients even when PKCE (`S256`) is enabled. Sketchify encrypts both values locally using **Windows DPAPI** bound to your Windows user profile.

---

## Step 5 — Create Android OAuth Credentials (Android APK)

Complete this step when setting up the Sketchify Android companion app.

1. Obtain the **SHA-1 signing certificate fingerprint** for your Android build:
   - From the Sketchify repository root:
     ```powershell
     .\gradlew.bat :androidApp:signingReport
     ```
   - Or directly from your keystore with `keytool`:
     ```powershell
     keytool -list -v -keystore "$env:USERPROFILE\.android\debug.keystore" -alias androiddebugkey -storepass android -keypass android
     ```
   - Copy the `SHA1:` value (format `AA:BB:CC:...`).
2. In Google Cloud Console, go to **Google Auth Platform → Clients → + Create Client**:
   - **Application type:** **Android**
   - **Name:** `Sketchify Android`
   - **Package name:** `com.sketchify.android`
   - **SHA-1 certificate fingerprint:** paste the SHA-1 value from above
3. Click **Create**, then open the newly created **`Sketchify Android`** client, expand **Advanced settings**, check **Enable custom URI scheme**, and click **Save**.
   - This allows Google to redirect back to `com.sketchify.android:/oauth2redirect` after sign-in.
4. Copy the **Android Client ID**.
   - Android uses **PKCE only**—Google does not issue a Client Secret for Android clients.

---

## Step 6 — Sign In Inside Sketchify Desktop

1. Launch **Sketchify** on Windows.
2. Click **Settings** in the bottom-left sidebar.
3. Paste your **Desktop Client ID** and **Desktop Client Secret**.
4. Click **Save Credentials** (encrypted immediately with Windows DPAPI).
5. Click **Sign in with Google**.
6. Approve the `drive.file` permission in your browser tab. Once you see **"Signed in to Sketchify"**, close the browser tab.
7. Sketchify automatically runs an initial sync and creates `Sketchify/{notes,ink,images,conflicts}` in your Google Drive. Subsequent edits auto-sync after a 4-second debounce, or click **Sync** in the sidebar anytime.

---

## Step 7 — Sign In Inside Sketchify Android

1. Install and launch **Sketchify** on your Android device.
2. Open the navigation drawer (`☰`) and tap **Settings** (or tap the sync status badge in the top bar).
3. Paste your **Android Client ID** (from Step 5) and tap **Save ID** (stored in Android Keystore `EncryptedSharedPreferences`).
4. Tap **Sign in with Google** and approve the `drive.file` permission in the Chrome Custom Tab.
5. Android redirects back to Sketchify (`com.sketchify.android:/oauth2redirect`) and runs an initial sync, downloading your notes, images, and read-only Ink Canvases from Drive.

---

## Troubleshooting

- **`Error 400: invalid_request` (Custom URI scheme is not enabled):**
  - Open your **Sketchify Android** OAuth client in Google Cloud Console (**Google Auth Platform → Clients**), expand **Advanced settings**, enable **Custom URI scheme**, and click **Save**. Also verify the package name is `com.sketchify.android` and the SHA-1 matches the keystore that signed your APK.

- **`Error 403: access_denied` (App has not completed the Google verification process):**
  - If using **Option A (Testing)**, confirm your exact Google email is listed under **Google Auth Platform → Audience → Test users**.
- **`invalid_grant` / "Sign-in expired" after 7 days:**
  - Expected in **Testing** mode—click **Sign in with Google** again, or switch to **Option B (In Production)** so refresh tokens do not expire weekly.
- **`invalid_client` during token exchange:**
  - Confirm you pasted the **Desktop app** Client ID *and* Client Secret (not the Android Client ID) into Sketchify Desktop Settings.
- **Browser callback does not complete:**
  - Sketchify binds a temporary one-shot loopback listener on `http://127.0.0.1:<ephemeral-port>/callback`. Check that no local firewall blocks loopback (`127.0.0.1`) HTTP connections.
