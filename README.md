# 👣 My Step Counter

**হাঁটো প্রতিদিন, সুস্থ থাকো** — Walk daily, stay healthy.

একটি সম্পূর্ণ offline Android Step Counter অ্যাপ। Step গোনা আর আপনার সব তথ্য ফোনেই থাকে — কোনো account নেই, বিজ্ঞাপন নেই, tracking নেই। Internet শুধু Settings থেকে Update চেক করার সময় ব্যবহার হয়।

A fully offline Android step counter. Counting and all your data stay on your phone — no account, no ads, no tracking. Internet is used only when you check for updates in Settings.

## Screenshots

<!-- TODO: add screenshots here, e.g. ![Home](docs/home.png) -->

## Features / ফিচার

- Hardware step sensor (`TYPE_STEP_COUNTER`) দিয়ে সবচেয়ে সঠিক গোনা, অ্যাপ বন্ধ থাকলেও ও ফোন restart-এর পরেও চলে; sensor না থাকলে accelerometer fallback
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
- Backup Export/Import (JSON ফাইল)
- App Update: GitHub Releases থেকে চেক (repo ঠিকানা বসালে চালু হবে), Auto-check, Stay অপশন
- Privacy Policy ও Developer Info স্ক্রিন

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

`app/src/main/java/com/mashrafe/stepcounter/UpdateChecker.java`-তে `GITHUB_OWNER` আর `GITHUB_REPO` নিজের GitHub username ও repo নাম বসান। তারপর GitHub-এ Release তৈরি করলেই (tag যেমন `v1.1`) অ্যাপ Update খুঁজে পাবে।

## Tech

Pure Java, কোনো third-party library নেই। minSdk 26 (Android 8.0+), targetSdk 34. Package: `com.mashrafe.stepcounter`, Version 1.0 (Build 1).

## Developer

Designed & Developed by **Md. Mashrafe Fardoush** — © 2026 My Step Counter.
❤️ যত্ন আর নিষ্ঠা দিয়ে তৈরি।
