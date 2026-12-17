# Publishing on Google Play

Everything needed for the store listing is in this repository. Each push builds two files, both attached to the GitHub release:

| File | What it is for |
|---|---|
| `EverythingCalculator-1.N.apk` | Direct download from GitHub. Updates itself from GitHub releases. |
| `EverythingCalculator-1.N-GooglePlay.aab` | Upload this to Google Play. It has no self-updater (Play does the updating) and no install-packages permission. |

Both are signed with the same key, which Play uses as your **upload key**. Let Play manage the app signing key (the default).

## One-time setup
1. Create a Google Play developer account at https://play.google.com/console (one-time fee).
2. **Create app**: name *Everything Calculator*, default language English (United States), App, Free.
3. **Main store listing**: paste the files from `store/en-US/`:
   - `title.txt`, `short_description.txt`, `full_description.txt`
   - App icon: `store/en-US/images/icon.png` (512 × 512)
   - Feature graphic: `store/en-US/images/featureGraphic.png` (1024 × 500)
   - Phone screenshots: `store/en-US/images/phoneScreenshots/` (1080 × 1920)
   - 10-inch tablet screenshots: `store/en-US/images/tenInchScreenshots/` (1920 × 1200)
   - Category: **Tools** (or Education). Tags: Calculator, Math.
4. **Privacy policy URL**: https://github.com/yzquierdo17-web/EverythingCalculator/blob/main/PRIVACY.md
5. **App content** forms:
   - Ads: **No ads**
   - Target audience: 13+ is simplest. Choosing children's age groups adds extra Families policy requirements.
   - Content rating questionnaire: a utility with no user-generated content, violence or gambling. It should come out as *Everyone*.
   - **Data safety**: the developer collects nothing. Google's ML Kit (camera scan and handwriting) collects **device information and app performance data for diagnostics**, encrypted in transit and not shared. Use Google's guide to fill this part in: https://developers.google.com/ml-kit/android-data-disclosure
   - **Data safety, Claude AI**: when someone uses Ask Claude, the app sends the problem text and photo to Anthropic. Declare **Photos** and **Other user-generated content** as *collected*, *optional*, for *App functionality*, encrypted in transit. Because the user starts each request and expects it to go to Claude, Play does not count this as *sharing*.
   - **Camera**: used for AR measuring and photos of problems. ARCore is marked optional, so phones without it can still install the app.
   - **Foreground service** (`specialUse`): explain that the floating calculator bubble shows over other apps while the user has it turned on, and can be stopped from its notification. Play may ask for a short video of the feature.
   - **Display over other apps**: same explanation.
6. **Testing**: new personal developer accounts must run a closed test with at least 12 testers for 14 days before going to production. Create a closed testing track, upload the `.aab`, add testers by email and share the opt-in link.
7. **Production**: once the test period is done, promote the release to Production and submit for review.

## Each update
Download the new `-GooglePlay.aab` from the latest GitHub release, then in Play Console go to **Release → Production → Create new release** and upload it. Paste `store/en-US/changelogs/default.txt` into the release notes.
