# Webtop sign-in

Checked against the live site on 22 November 2026 (web bundle `main.ce6696d347e39bfb.js`) and Webtop's Android app 1.04 (`com.smartschool.webtop`, version code 89).

## Webtop only answers browsers

Webtop's servers sit behind a CloudFront firewall. A request whose `User-Agent` is not a browser's gets `403` with an HTML page that says "Request blocked", whatever the session.

| `User-Agent` | Result |
| --- | --- |
| `okhttp/…`, `curl/…`, `python-requests/…`, a made-up name, none | `403`, HTML |
| Chrome on Android, Android WebView (`; wv`), desktop Chrome, `Dalvik/…` | served |

This applies to every host under `smartschool.co.il`, including the message sender pictures on `serverImages`. Scholix used OkHttp's default agent, so grades, timetable, attendance, messages and sign-in all failed the same way, and the HTML was read as an ended session.

`WebtopHttp.browserIdentity` adds the device's own WebView agent to Webtop requests that do not name one. `ScholixApp` reads that agent at start; until then, and in JVM tests, a fixed Chrome agent is used.

## Password sign-in

`POST user/LoginByUserNameAndPassword`. The site now sends these fields:

```json
{ "UserName": "…", "Password": "…", "Data": "<AES(UserName + loginCounter)>",
  "captcha": "<Cloudflare Turnstile token>", "RememberMe": true,
  "BiometricLogin": "", "UniqueId": "…", "deviceDataJson": "…" }
```

The page runs Turnstile invisibly before it submits. The server decides whether the token is needed: a refusal with `errorDescription: "CaptchaRequired"` makes the page show the visible check. Other refusals are `UserNameBlocked`, `IPAddressBlockedDueToFailures` and `MoreThan5Retries`. A sign-in for an unknown user without a token returned a plain `status: false`, so the token is not demanded on every attempt.

Scholix still signs in with the saved username and password and no token. When Webtop answers `CaptchaRequired`, a verification code or a blocked request, the error says so and offers **Sign in on Webtop**.

## How Webtop's app keeps you signed in

The app is a WebView around the same site. It keeps no session of its own.

- It loads `https://webtop.smartschool.co.il/account/login?device=1&platform=android`. The query is how the page knows it runs inside the app.
- It gives the page a `MobileDevice` JavaScript object: `isBiometricDevice()`, `getDeviceID()`, `biometricFingerprintPrompt()`, downloads, QR and notifications. Its `loginUser(token)` and `logoutUser()` only store a token in the app's preferences, and the current site no longer calls them.
- When a page finishes loading it calls `window.loginComponentReference.setRegistrationID('android', <push token>)`. The page posts that to `user/setRegistrationId` after sign-in, and it becomes the account's device ID.
- With "remember me" ticked the page stores `SavedUser` in its own storage: the username and password, RSA-encrypted with the site's public key. On the next visit the page signs in by itself with `POST user/loginByBio` (`id`: the saved value, `param1: "2"`, `param2`: the device ID, `param3`: selected user, `param4`: the page's `wt_uid`, `param5`: mobile flag). A Ministry account uses `POST user/loadRememberMeMoe` with the device ID and cookies. Neither request carries a CAPTCHA token.

So the login is retained by the WebView's own storage and cookies, plus a stable device ID from the app.

## Sign in on Webtop, inside Scholix

`WebtopSignInActivity` hosts the same page the same way.

**Sign in on Webtop** opens it from every place Webtop is signed in: a page's sign-in error, the refresh-failed snackbar, the first-run add-account form, and the add and edit provider sheets in Settings. No Webtop sign-in leaves Scholix for an outside browser.

- Each account gets its own WebView profile (`browserProfile`) and device ID (`deviceId`), saved with the account. The profile keeps the page's "remember me" apart from the off-screen Ministry sign-ins, which clear the shared WebView storage.
- A script that runs before the page's own code provides `MobileDevice`, and records the response of whichever `user/…` request signs the page in: a `status: true` answer whose `data` has a `userId`, and is not a pending verification code or forced password change.
- Twice a second Scholix asks the page what it recorded. It also hands the page the device ID once the sign-in screen exists, and ticks "remember me" once.
- When the page has signed in and the `webToken` cookie exists, Scholix waits up to four seconds for the page to register the device ID, saves the response and the cookies into the account, and closes the screen. Pages showing a Webtop error then load again.
- If the page was still signed in and went straight to the dashboard, there is no response to read. An existing account takes the new cookies and keeps its saved profile.

The session cookie is read from the WebView's cookie store; the page's report only supplies the profile fields.

### The page needs a WebView with fixed layout parameters

A WebView created inside Compose's `AndroidView` has `WRAP_CONTENT` layout parameters unless they are set. Android WebView then lays the page out with a viewport 0 px high, whatever size the view is drawn at. Webtop's page is `html { height: 100% }` with `overflow: hidden`, so the whole sign-in form was clipped and only fixed-position parts showed: the cookie banner and the accessibility button. Measured in the emulator on 22 November 2026: `innerHeight` 805, `html` height `0px`, `(max-height: 1px)` matching, and the form present in the page but 0 px tall.

`WebtopSignInActivity` and `ScholixBrowserActivity` now give their WebView `MATCH_PARENT` layout parameters. Keep them on any WebView that shows a full page.

Which saved credentials renew a session later depends on how the page signed in:

| Account | Signed in on the page with | Later renewal |
| --- | --- | --- |
| Saved Webtop username and password | Webtop password | The saved password, as before |
| Saved Ministry credentials | Ministry sign-in | The off-screen Ministry sign-in, as before |
| Any other combination, or a new account | either | Only Webtop's page (`loginMethod: "browser"`). Scholix sends nothing by itself and offers **Sign in on Webtop**, where the page signs in again from its "remember me". |

## Not verified

No Webtop account was available while this was written.

- The page scripts were run against a fake page. In an emulator, **Sign in on Webtop** opened the real page from a Webtop error state, and the page had the `MobileDevice` object, the response recorder, the device ID and the "remember me" tick. That run is also where the zero-height viewport was measured.
- The build with the layout-parameter fix was not run on a device: the emulators stopped accepting installs. That the sign-in form is now visible is therefore unconfirmed.
- A full sign-in through `WebtopSignInActivity`, and the page's later "remember me" sign-in, have not been run against a real account.
- Whether Webtop accepts Scholix's device ID in place of a push token for `user/setRegistrationId`.
- How long a `webToken` lasts. An empty one was set with a nine-hour expiry.
