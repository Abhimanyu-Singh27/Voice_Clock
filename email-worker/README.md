# Voice Clock email verification service

This Worker sends and verifies account OTPs. The Brevo API key and sender address live in Cloudflare Worker secrets, so the APK contains only the public Worker URL.

## One-time owner setup

1. Create a free Cloudflare account and install Node.js if it is not already installed.
2. From this directory, run `npm install` and `npx wrangler login`.
3. Run `npx wrangler d1 create voice-clock-email`. Copy the returned database ID into `wrangler.jsonc` in place of `REPLACE_AFTER_CREATE`.
4. Run `npx wrangler d1 migrations apply voice-clock-email --remote`.
5. Deploy the Worker code once with `npx wrangler deploy`.
6. Add the secrets without putting them in source control:

   - `npx wrangler secret put BREVO_API_KEY`
   - `npx wrangler secret put BREVO_SENDER_EMAIL`
   - `npx wrangler secret put BREVO_SENDER_NAME`
   - `npx wrangler secret put OTP_HMAC_SECRET`

   Use the existing Brevo API key, its verified sender email, a sender name, and a newly generated random secret for `OTP_HMAC_SECRET`.

   Each secret command asks for its value without putting it in the source files. `wrangler secret put` deploys the updated Worker version.

7. Copy the printed `workers.dev` URL into `www/email-service-config.js` as `window.VOICE_CLOCK_EMAIL_API_URL`.
8. Run `npx cap sync android`, then build the APK with `android/gradlew.bat :app:assembleDebug`.

No email setup page is included in the app. Future email address or API-key changes are made by the owner in Cloudflare Worker secrets, then take effect for every install without changing or reinstalling the APK.

Cloudflare currently lists the Workers Free plan at 100,000 Worker requests per day and D1 Free at 100,000 rows written per day. Daily limits apply; exceeding them pauses requests until reset. Provider limits and prices can change, so review the official [Workers pricing](https://developers.cloudflare.com/workers/platform/pricing/) and [D1 pricing](https://developers.cloudflare.com/d1/platform/pricing/) before deployment.
