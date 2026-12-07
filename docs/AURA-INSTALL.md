# Install GBXR on XREAL Project Aura

The app runs on the compute puck. That puck is the Android XR device. The glasses are the display. This is not a phone app that streams a picture to the glasses.

These steps are written from Android's usual developer-mode flow and from the review of this repo. The lines marked **Not checked on a device** were not tried on an Aura unit.

## 1. Turn on developer mode

On the puck:

1. Open **Settings**.
2. Open **About** (on a phone this is **About phone**).
3. Tap **Build number** seven times. The puck should say that developer mode is on.
4. Go back, open **Developer options**, and turn on **USB debugging**.

**Not checked on a device:** Aura may put About and Developer options under different names than a phone. If Build number is not on the first About screen, look for a Software or Build section inside About.

## 2. Plug in a data cable

Use a USB-C cable that carries data, not a charge-only cable. Plug it into the puck's **Glasses Port**.

**Not checked on a device:** that this port shows up as an adb device. If `adb devices` stays empty, try another cable before trying another port.

## 3. Check that the computer sees the puck

```bash
adb devices
```

You want a line that ends in `device`. `unauthorized` means the puck is waiting for you to allow the computer. Put the glasses on and accept the prompt, then run the command again.

## 4. Install the debug APK

The CI artifact is named `gbxr-debug-apk`. Unzip it and install:

```bash
adb install -r -g app-debug.apk
```

`-r` replaces an older copy. `-g` grants the runtime permissions the app asks for: microphone, camera, notifications, and scene understanding (planes, hit tests, and anchors). The app also asks for those itself, and it keeps running if one of them is denied.

Hand tracking is not requested. The app does not use it.

## 5. Android XR Engine Hub

Android XR can sideload an APK from the Engine Hub when adb does not see the puck. Copy the APK onto the puck or pick it from the Hub's install flow.

**Not checked on a device:** the current Hub button labels and whether that path grants the same runtime permissions as `adb install -g`. If a permission is missing, the app falls back: no camera means the bots do not look, no scene understanding means you get the flat screen, no microphone means the bots can still speak but cannot hear you.

## Point the app at a backend

The debug APK defaults to `https://gbxr-edg1931-4478s-projects.vercel.app`, with the Supabase project URL and public client keys already filled in. The GitHub repository variable `GBXR_BACKEND_URL`, when set, replaces the backend URL for a CI build. A manual workflow run can override that with the `backend_url` input. On a debug build you can change the backend URL, Supabase URL, and anon key on the settings screen (it is on the sign-in screen and at the bottom of the crew list).

The URL has to be `https://…`, except for the local test below. The debug app allows cleartext only to `localhost` and `127.0.0.1`.

### Local backend on your computer

The server accepts `dev:<userId>` tokens only when `DEV_AUTH=1`. That flag is ignored on Vercel and when `NODE_ENV=production`. Do not turn it on for a deployed backend.

```bash
cd backend
# .env: DEV_AUTH=1, and do not set NODE_ENV=production
npm install
npm run dev
```

The server listens on port 8787. Forward that port to the puck:

```bash
adb reverse tcp:8787 tcp:8787
```

In the app's debug settings:

- Backend URL: `http://127.0.0.1:8787`
- Local dev user id: any short id, such as `dev-user`
- Leave the dev user blank if you want email and password instead

Then tap **Continue as local dev user**. The app sends `Bearer dev:<id>`. No account is created and nothing is sent to Supabase.

### Supabase email and password

For a real account, leave the dev user id blank. The build already has the Supabase project URL and the public client key, so there is nothing to type. Change them on the debug settings screen only to point at a different project.

Tap **Create account** or **Sign in**. The password is sent only to that Supabase project. The app does not log it. The backend checks the session JWT with `SUPABASE_JWKS_URL`.

If email confirmation is turned on in Supabase, create-account will tell you to check email, and sign-in works after you confirm.

## What the glasses should show

The crew panel defaults to about 700 by 800 dp, smaller than the old portrait panel, because Aura's view is about 70 degrees wide. You can change the size in debug settings.

The panel uses a light background and dark text. On these optics, black is transparent, so a black panel would be a hole onto the room. Dark avatar clothes (charcoal coats, navy suits) will look faint. That is the display, not a missing texture.

**Not checked on a device:** the 700×800 size in the real field of view, how faint dark outfits look, and which "glasses on" signal the puck actually reports. The app treats a device-availability state of STARTED as worn, and otherwise uses AR tracking. If neither signal is available, it assumes the glasses are on so the bots are not silenced by a missing API.

## What you still have to set

Named settings only. The public client URL and keys are in the Android build. Server secrets stay in the dashboards.

- GitHub repository variable `GBXR_BACKEND_URL` (optional). When set, it replaces the baked-in backend URL for the CI debug APK.
- Vercel **Deployment Protection** (SSO). It is on, and it blocks the app from calling the API. This repo does not change that setting.
- Supabase **Authentication → Providers → Email**, and whether confirmation is required.
- Backend environment `SUPABASE_JWKS_URL`. Do not set `DEV_AUTH` on the Vercel project.
