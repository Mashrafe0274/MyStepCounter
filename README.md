# 👣 My Step Counter

**হাঁটো প্রতিদিন, সুস্থ থাকো** — Walk daily, stay healthy.

একটি সম্পূর্ণ offline Android Step Counter অ্যাপ। Step গোনা আর আপনার সব তথ্য ফোনেই থাকে — কোনো account নেই, বিজ্ঞাপন নেই, tracking নেই। Internet শুধু Settings থেকে Update চেক করার সময় ব্যবহার হয়।

A fully offline Android step counter. Counting and all your data stay on your phone — no account, no ads, no tracking. Internet is used only when you check for updates in Settings.

## Screenshots

<!-- TODO: add screenshots here, e.g. ![Home](docs/home.png) -->

## Features / ফিচার

- Hardware step sensor (`TYPE_STEP_COUNTER`) দিয়ে সবচেয়ে সঠিক গোনা, অ্যাপ বন্ধ থাকলেও ও ফোন restart-এর পরেও চলে; sensor না থাকলে accelerometer fallback
- Welcome Splash: অ্যাপ খুললেই Logo + নাম + স্বাগতম লেখা, progress line ৪.৫ সেকেন্ডে ভরে সুন্দর transition-এ অ্যাপে ঢোকে; চাপ দিলে এড়িয়ে যাওয়া যায়। Step গোনা splash-এর জন্য অপেক্ষা করে না — service/sensor সঙ্গে সঙ্গেই শুরু হয় / Welcome splash on every open (logo, name, welcome text, 4.5s progress line, tap to skip); counting starts immediately regardless
- Hourly breakdown, History (৭ দিন / ৩০ দিন গ্রাফ + তালিকা), দিনের বিস্তারিত হিসাব
- Streak, Records, Badges (প্রথম Goal, ২০ হাজার দিন, ১ লক্ষ / ১০ লক্ষ মোট, ৭/৩০ দিনের Streak)
- Daily Goal (default 10,000) — পূরণ হলে notification + vibration
- Walking / Running আলাদা হিসাব, Speed, Active Time, Distance (Height থেকে), Calories (Weight থেকে)
- গাড়ির ঝাঁকুনির ভুল Step আটকানো + Pause/Resume
- Home Screen Widget, Live Notification
- Daily Quote — প্রতিদিন নতুন বাংলা অনুপ্রেরণার লাইন (English mode-এ English), চাপ দিলে Copy, চেপে ধরলে Share
- Bangla + English ভাষা (Step, Goal, Distance-এর মতো শব্দ English-এই থাকে)
- Appearance: Dark / Mid Theme / Light / System; Design: Background (Classic/Gradient/Plain), Accent Color (সবুজ/নীল/বেগুনি/কমলা/গোলাপি), App Icon (সবুজ/Dark/Light), Text Size (ছোট/সাধারণ/বড়/আরও বড়), Font (Serif/Sans/Rounded)
- Profile (ছবি, নাম, Height, Weight, Daily Goal), Search, Notifications
- Backup Export/Import (JSON ফাইল) + Auto Backup: File Manager বা Google Drive থেকে একবার Folder বেছে দিলে (Drive প্রথমবার picker-এর ☰ মেনু থেকে বাছতে হয় — Android অ্যাপকে সরাসরি Drive খুলতে দেয় না; একবার বাছলে পরেরবার সরাসরি ওই Drive Folder-এই খোলে, ভুলে ফোনের Folder বাছলে সতর্কবার্তা আসে) প্রতিদিন রাত ৯:০০টায় (Asia/Dhaka) অ্যাপ বন্ধ থাকলেও নিজে নিজে Backup (notification নেই); Change Folder / Refresh / Restore (হ্যাঁ-না), শেষ Backup-এর সময় ও সফল/ব্যর্থ অবস্থা, permission হারালে warning, লেখার পর পড়ে যাচাই করে তবেই আগের Backup বদলায়
- App Update: GitHub Releases থেকে চেক, Auto-check (প্রায় ১৫ মিনিট পরপর background + অ্যাপ খুললে/resume-এ সঙ্গে সঙ্গে), Stay অপশন; নতুন version থাকলে splash-এর পরপরই popup, বাটন "বাতিল/Cancel" — বাতিল করলে পরেরবার অ্যাপ খুললে আবার popup আসবে; GitHub rate limit হলে আলাদা বার্তা ও বিকল্প পথে চেক; changelog-এর সব item serial নম্বরসহ scroll করে দেখা যায় (কোনো সীমা নেই), শুধু encoded MSC1 block থেকে; অ্যাপের ভেতর থেকেই download + signature/hash যাচাই করে install
- Privacy Policy ও Developer Info স্ক্রিন; Developer Info-তে Developer-এর বাকি ৯টা App-এর (My Strength Builder, My Expense, My Social Tracker, My Gaming App, My GK Master, My Weather App, My Calculator Pro, My Theme, My Ramadan) dark-green promotion card — আসল Logo বড় করে, কোণায় ছোট serial badge, নাম, ছোট line আর Open Now / Play Now button, চাপলেই GitHub latest-release download খোলে / Developer Info also promotes the developer's other nine apps with their real logo prominent, a small serial badge on its corner, name, short line and an Open Now / Play Now button opening the GitHub latest-release download

## সত্যি কথা / Honest limitations

- কোনো অ্যাপই ১০০% নিখুঁত Step গ্যারান্টি দিতে পারে না। ফোন পকেটে রাখলে হিসাব সবচেয়ে ভালো হয়।
- কিছু ফোন (বিশেষ করে battery-saver চালু থাকলে) background অ্যাপ বন্ধ করে দেয়, তাতে Step মিস হতে পারে। অ্যাপের ভেতরে নির্দেশনা আছে: Battery restriction বন্ধ ও Autostart চালু রাখুন।
- No app can guarantee 100% step accuracy. Pocket carry works best. Some phones kill background apps — allow background running and Autostart for this app.

## Permissions / অনুমতি কেন লাগে

| Permission | কেন / Why |
|---|---|
| Physical Activity | Step গোনার জন্য / count steps |
| Notifications | Goal-এর খবর ও Live Steps / goal alerts and live steps |
| Foreground Service (health) | অ্যাপ বন্ধ থাকলেও গোনা চালু রাখতে / keep counting |
| Boot Completed | Restart-এর পর গোনা শুরু করতে / resume after reboot |
| Vibration | Goal পূরণ হলে জানাতে / goal alert |
| Battery Optimization ছাড় | ফোন যাতে গোনা বন্ধ না করে / prevent killing |
| Internet | **শুধু Update চেকের জন্য** / update check only |

## Build / তৈরি করা

দরকার: JDK 17, Android SDK platform 34 + build-tools 34.0.0. Gradle লাগে না — `build.sh` সরাসরি `aapt2 + javac + d8 + zipalign + apksigner` ব্যবহার করে।

```bash
./build.sh
# তৈরি হবে: MyStepCounter.apk
```

`tools/` ফোল্ডারে JDK/SDK থাকলে script সেটাই ব্যবহার করে, নইলে `JAVA_HOME` / `ANDROID_HOME` environment variable দেখে। GitHub Actions-এ push করলেই APK build হয়ে artifact হিসেবে পাওয়া যাবে (`.github/workflows/build-apk.yml`)।

Signing: `debug.keystore` (প্রথম build-এ তৈরি হয়, project-এই থাকে)। একই keystore দিয়ে সাইন করা APK-র উপরেই update install হবে — keystore হারালে পুরনো অ্যাপ মুছে নতুন করে install করতে হবে, তাই এটি যত্নে রাখুন। GitHub Actions-এর build নিজের debug keystore বানায়, তাই তার signature স্থানীয় build-এর থেকে আলাদা হতে পারে।

## Update চালু করা / Enabling updates

Update check চালু আছে: repo [Mashrafe0274/MyStepCounter](https://github.com/Mashrafe0274/MyStepCounter)। GitHub-এ নতুন Release তৈরি করলেই (tag যেমন `v1.1`) অ্যাপ Update খুঁজে পাবে।

Release body-তে পড়া যায় এমন changelog/history দেওয়া যাবে না — শুধু title line আর encoded block থাকবে; "What Is New In This Version" তালিকা শুধু অ্যাপের popup-এ decode হয়ে দেখাবে:

```text
# My Step Counter Version 1.5

# <!--MSC1:BASE64_OF_NUMBERED_CHANGELOG_LINES-->
```

Base64 বানানো: `printf '1. ...\n2. ...\n' | base64 -w0` (UTF-8 numbered lines)।

প্রতিটি Release-এর সঙ্গে repo-র `update-info.txt`-ও হালনাগাদ করতে হবে (প্রথম line-এ tag, তারপর একই encoded MSC1 block — পড়া যায় এমন লেখা নয়): GitHub API rate limit হলে অ্যাপ বিকল্প পথে ওখান থেকেই changelog নেয়, tag না মিললে নেয় না।

## Tech

Pure Java, কোনো third-party library নেই। minSdk 26 (Android 8.0+), targetSdk 34. Package: `com.mashrafe.stepcounter`, Version 2.15 (Build 26).

## Developer

Designed & Developed by **Md. Mashrafe Fardoush** — © 2026 My Step Counter.
❤️ যত্ন আর নিষ্ঠা দিয়ে তৈরি।

## Running, GPS, Weather, Health & Backup / দৌড়, GPS, আবহাওয়া, স্বাস্থ্য ও Backup

- **Running features**: splits per km/mile, distance/time/calories targets with sound+vibration, 3-2-1 countdown, pause/resume + auto-pause, cadence, speed graph, best pace, interval training, share result-card image, run reminder, voice announcement per km/mile (TTS, else beep+vibration), big-number mode, lock-screen notification pause/resume, warm up/cool down, weekly run goal, compare with previous run, personal bests (1/2/5 km), shoe mileage, rest advice, metronome, elevation gain (barometer phones only, hidden otherwise), race vs best run, monthly challenge, hydration reminder, stretching guide, breathing exercise, 5 km prediction, beginner 8-week plan, run badges, CSV/GPX export, run notes, weight log + graph, morning/evening split, run streak, pace alerts, distance alerts (configurable), run photo attach, weekly report, yearly total, delete/fix a run, music controls, big pause button, effort rating, goal countdown.
- **GPS Map (opt-in, off by default)**: route tracking during runs/walks, OpenStreetMap tiles (internet first time, then cache), GPS distance beside step-estimated distance, saved route viewable later, GPX export. GPS uses more battery.
- **Weather**: Open-Meteo (no key), temperature/condition/rain chance on Home and Run screens; offline shows last fetched with time; manual city entry if location is denied.
- **Health**: BMI with category + scale, BMR (Mifflin-St Jeor, needs Age+Sex in Profile), TDEE at activity levels. Estimates only, not medical advice.
- **Backup**: export/import file (SAF, can be a Google Drive folder), Auto Backup to a user-chosen folder daily/weekly (survives uninstall), 30-day backup reminder, restore confirmation with backup date/totals and safe merge. **No account, no Google Sign-In** — personal use only. GitHub holds only code/APK, never personal data.
- Internet is used only for: update check, weather, map tiles. Step counting and all data stay offline on the phone. Location is requested only when GPS/weather is enabled and never uploaded beyond weather/map-tile requests.
