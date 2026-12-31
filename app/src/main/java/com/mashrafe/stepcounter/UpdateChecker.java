package com.mashrafe.stepcounter;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Update system via GitHub Releases (Mashrafe0274/MyStepCounter).
 * - Background check about every 15 minutes (RTC_WAKEUP inexact alarm,
 *   battery-friendly), only while auto-check is ON.
 *   No internet = silent, retry next cycle.
 * - New version: exactly one notification per version. The version is only
 *   marked as notified after the notification is actually posted; if the
 *   notification permission is missing / notifications are blocked, nothing
 *   is marked and the next cycle tries again.
 * - Pending version + changelog + APK download URL are stored for the
 *   in-app bottom-sheet popup shown immediately after the splash and
 *   on every return to the foreground (resume) while it is pending.
 *   Tapping বাতিল/Cancel only closes the sheet: the pending version is
 *   kept, so the popup returns on the next open until the user updates
 *   (or turns auto-check OFF / Stay ON). The same (already installed)
 *   version never pops up: pending must be strictly newer.
 * - GitHub API rate limit (403/429) is NOT reported as "no internet":
 *   a fallback reads the latest tag from the github.com
 *   /releases/latest redirect (not the rate-limited API), the encoded
 *   MSC1 block from the repo's update-info.txt (tag-matched, still
 *   encoded only), the asset SHA-256 from the expanded-assets
 *   fragment, and points the in-app download at the fixed asset
 *   name. If even that fails, a
 *   manual check says so distinctly and still offers any already
 *   known pending version. Automatic checks stay silent offline.
 * - Release body must NOT show a readable changelog on GitHub (user rule
 *   2026-12-30). The body is only a title line plus an encoded block:
 *   {@code # <!--MSC1:<base64 of the numbered Bangla changelog lines>-->}
 *   The HTML comment is invisible on the rendered GitHub page and the
 *   Base64 is unreadable; the app decodes it for the popup only.
 *   See {@link #decodeChangelogBody(String)}.
 * - The current version always comes from the package manifest
 *   (PackageInfo versionName/versionCode) — the single source of truth.
 *   Never hard-code a version string here.
 */
public class UpdateChecker {
    public static final String GITHUB_OWNER="Mashrafe0274";
    public static final String GITHUB_REPO="MyStepCounter";

    /** Intent extra set on the notification tap intent so MainActivity can
     *  open the update sheet (also handle it in onNewIntent). */
    public static final String EXTRA_OPEN_UPDATE="open_update";

    private static final int NOTIF_ID=88;

    /**
     * @deprecated Cache of the manifest versionName, kept only so existing
     * call sites keep compiling. It is filled from PackageInfo the first
     * time any Context-taking method here runs; before that it is "".
     * Prefer {@link #currentVersion(Context)} everywhere.
     */
    @Deprecated
    public static volatile String CURRENT_VERSION="";
    private static volatile long cachedVersionCode=-1;

    /** Current versionName from the package manifest (e.g. "1.4"). */
    public static String currentVersion(Context ctx){
        refreshVersion(ctx);
        return CURRENT_VERSION;
    }

    /** Current versionCode from the package manifest (e.g. 5), or -1. */
    public static long currentVersionCode(Context ctx){
        refreshVersion(ctx);
        return cachedVersionCode;
    }

    private static void refreshVersion(Context ctx){
        if(ctx==null||!CURRENT_VERSION.isEmpty()) return;
        try{
            PackageInfo pi=ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(),0);
            if(pi.versionName!=null) CURRENT_VERSION=pi.versionName;
            cachedVersionCode=Build.VERSION.SDK_INT>=28
                    ?pi.getLongVersionCode():pi.versionCode;
        }catch(Exception ignored){
            // Leave cache empty; retried on the next call.
        }
    }

    public static boolean configured(){ return true; }

    /**
     * Decode the hidden changelog block from a GitHub release body.
     * Expected body format (nothing readable on the GitHub page):
     * <pre>
     * # My Step Counter Version 1.5
     *
     * # &lt;!--MSC1:BASE64_OF_NUMBERED_CHANGELOG_LINES--&gt;
     * </pre>
     * Both lines start with '#': the second renders as an empty heading
     * (invisible) on GitHub, and pre-1.5 parsers skip '#' lines, so an
     * old installed version shows its generic line instead of garbage.
     * The Base64 payload is the UTF-8 numbered changelog, one item per
     * line (e.g. "1. ...\n2. ..."). A bare {@code MSC1:...} line without
     * the HTML comment wrapper is also accepted. Whitespace/newlines
     * inside the payload are ignored.
     *
     * @return the decoded changelog text, or null if there is no valid
     *         encoded block (caller then falls back to plain lines).
     */
    public static String decodeChangelogBody(String body){
        if(body==null||body.isEmpty()) return null;
        java.util.regex.Matcher m=java.util.regex.Pattern
                .compile("MSC1:([A-Za-z0-9+/=\\s]+?)(?:-->|$)",
                        java.util.regex.Pattern.MULTILINE)
                .matcher(body);
        if(!m.find()) return null;
        String b64=m.group(1).replaceAll("\\s+","");
        if(b64.isEmpty()) return null;
        try{
            byte[] raw=java.util.Base64.getDecoder().decode(b64);
            String text=new String(raw,"UTF-8").trim();
            return text.isEmpty()?null:text;
        }catch(Exception e){
            return null; // corrupt block: caller shows the generic line
        }
    }

    /** Error prefix when GitHub's API rate limit blocked the check and
     *  the non-API fallback could not complete either. Optionally
     *  followed by ":<reset epoch seconds>". */
    public static final String ERROR_RATE_LIMIT="RATE_LIMIT";

    /** Fixed release asset name (every release uploads exactly this). */
    public static final String APK_ASSET_NAME="MyStepCounter.apk";

    /**
     * Changelog items for the popup: ONLY the decoded MSC1 block, in
     * order, with NO item cap (the sheet scrolls and numbers them
     * serially). A readable/plain release body yields no items, so
     * version history never shows outside the popup. Empty list means
     * the caller shows its generic line.
     */
    public static java.util.List<String> parseChangelogItems(String body){
        java.util.List<String> items=new java.util.ArrayList<>();
        String decoded=decodeChangelogBody(body);
        if(decoded==null) return items;
        for(String raw:decoded.split("\n")){
            String line=raw.trim();
            if(line.isEmpty()||line.startsWith("#")) continue;
            line=line.replaceFirst("^[-*•]\\s*","")
                     .replaceFirst("^[\\d০-৯]+[.)]\\s*","");
            line=line.replace("**","").trim();
            if(!line.isEmpty()) items.add(line);
        }
        return items;
    }

    /** True for a GitHub API rate-limit response (primary 403 with
     *  remaining=0 / "rate limit" body, or 429 / secondary limit with
     *  Retry-After). Other 403s are not rate limits. */
    public static boolean isRateLimitResponse(int code,String remaining,
                                              String retryAfter,String body){
        if(code==429) return true;
        if(code!=403) return false;
        if(remaining!=null&&remaining.trim().equals("0")) return true;
        if(retryAfter!=null&&!retryAfter.trim().isEmpty()) return true;
        return body!=null&&body.toLowerCase(java.util.Locale.US)
                .contains("rate limit");
    }

    /** Tag from a /releases/latest redirect Location
     *  (".../releases/tag/v2.11" or relative), or null. */
    public static String tagFromReleaseLocation(String location){
        if(location==null) return null;
        String marker="/releases/tag/";
        int i=location.indexOf(marker);
        if(i<0) return null;
        String tag=location.substring(i+marker.length());
        int cut=tag.length();
        for(char c:new char[]{'/','?','#'}) {
            int j=tag.indexOf(c);
            if(j>=0&&j<cut) cut=j;
        }
        tag=tag.substring(0,cut).trim();
        try{ tag=java.net.URLDecoder.decode(tag,"UTF-8"); }
        catch(Exception ignored){}
        return tag.isEmpty()?null:tag;
    }

    /**
     * Extract ONLY the encoded MSC1 block from release-page HTML
     * (where it may sit inside embedded JSON as
     * \u003c!--MSC1:...--\u003e) and return it in canonical
     * {@code <!--MSC1:...-->} form, or null. Readable page text is
     * never returned/stored. The payload must Base64-decode to
     * non-empty text, exactly as {@link #decodeChangelogBody} checks.
     */
    public static String extractMsc1Body(String html){
        if(html==null) return null;
        java.util.regex.Matcher m=java.util.regex.Pattern
                .compile("MSC1:([A-Za-z0-9+/=]{20,})").matcher(html);
        if(!m.find()) return null;
        String body="<!--MSC1:"+m.group(1)+"-->";
        return decodeChangelogBody(body)!=null?body:null;
    }

    /**
     * MSC1 body from the repo's update-info.txt fallback file:
     * first line is the release tag, then the encoded block only.
     * Returns null unless the file's tag matches {@code expectedTag}
     * exactly, so a stale file can never show another version's
     * changelog. (The rendered release page strips the HTML comment,
     * so it cannot serve as the fallback changelog source — verified
     * live 2026-12-31.)
     */
    public static String msc1FromUpdateInfo(String text,String expectedTag){
        if(text==null||expectedTag==null) return null;
        String[] lines=text.split("\n",2);
        if(lines.length<2) return null;
        if(compareVersions(lines[0].trim(),expectedTag)!=0) return null;
        return extractMsc1Body(lines[1]);
    }

    public interface Callback{ void done(boolean ok,String latestTag,String url,String error); }

    /** Raw "look automatically" toggle, ignoring Stay. */
    public static boolean autoUpdateOn(Context ctx){
        return Prefs.sp(ctx).getBoolean("auto_update",true);
    }

    /** Raw "Stay on this version" toggle. */
    public static boolean stayOn(Context ctx){
        return Prefs.sp(ctx).getBoolean("stay_current",false);
    }

    public static boolean autoCheckOn(Context ctx){
        refreshVersion(ctx);
        return autoUpdateOn(ctx) && !stayOn(ctx);
    }

    /**
     * Set the auto-check toggle (checker-side flag). Turning it OFF
     * suppresses the automatic pending-update popup and background
     * notifications (see {@link #shouldShowPendingPopup(Context)}); the
     * stored pending version is kept so a manual check can still show
     * it. Prefer this over writing "auto_update" directly.
     */
    public static void setAutoUpdate(Context ctx,boolean on){
        Prefs.sp(ctx).edit().putBoolean("auto_update",on).apply();
        scheduleBackground(ctx);
    }

    /** Set the Stay toggle; reschedules/cancels the background check. */
    public static void setStay(Context ctx,boolean on){
        Prefs.sp(ctx).edit().putBoolean("stay_current",on).apply();
        scheduleBackground(ctx);
    }

    /** Stored pending (newer) version tag, or "" if none. */
    public static String pendingVersion(Context ctx){
        String v=Prefs.sp(ctx).getString("pending_version","");
        return v==null?"":v;
    }

    /**
     * Gate for the AUTOMATIC pending-update popup (app open, background
     * check, notification-tap auto-open): show it only when auto-check
     * is ON, Stay is OFF, and a newer version is actually pending.
     * Turning auto-check OFF therefore suppresses a pending popup even
     * if the pending version was stored earlier. A manual check must
     * NOT use this gate — it reports through
     * {@link #checkManual(Context,ManualCallback)} instead, so the user
     * always gets a result message.
     */
    public static boolean shouldShowPendingPopup(Context ctx){
        if(!autoCheckOn(ctx)) return false;
        String pending=pendingVersion(ctx);
        if(pending.isEmpty()) return false;
        if(!isNewer(ctx,pending)){
            // Same/older version (e.g. just installed): never pop up
            // for it again; drop the stale pending record at once
            // instead of waiting for the next successful check.
            clearPending(ctx);
            return false;
        }
        return true;
    }

    /** Drop the stored pending update (installed / no longer newer). */
    public static void clearPending(Context ctx){
        Prefs.sp(ctx).edit()
                .remove("pending_version").remove("pending_changelog")
                .remove("pending_apk_url").remove("pending_release_url")
                .remove("pending_apk_size").remove("pending_apk_digest")
                .apply();
    }

    // ---- download / install state machine ----------------------------
    // One download at a time, identified by a generation token. Cancel
    // invalidates the token, so an immediate retry gets a fresh token
    // and the cancelled thread can no longer write progress, clear the
    // new download's connection, verify, or start an install — no
    // double-download race on the shared update.apk file.
    // MainActivity must: token=beginDownload(ctx) (0 = already busy,
    // do not start); check isDownloadCurrent(token) in the read loop
    // and before verify/install; registerDownloadConnection(token,con)
    // right after opening the connection; cancel via
    // cancelDownload(ctx,token); finally finishDownload(ctx,token).
    private static long downloadGen=0;
    private static long activeDownload=0;      // token, 0 = none
    private static HttpURLConnection activeDownloadCon=null;
    private static boolean installInProgress=false;

    /** Start a download; returns its token, or 0 if one is running. */
    public static synchronized long beginDownload(Context ctx){
        if(activeDownload!=0||installInProgress) return 0;
        activeDownload=++downloadGen;
        Prefs.sp(ctx).edit()
                .putBoolean("update_download_active",true)
                .putBoolean("update_install_in_progress",false)
                .putBoolean("update_download_cancelled",false).apply();
        return activeDownload;
    }

    /** True only while {@code token} is still the live download. */
    public static synchronized boolean isDownloadCurrent(long token){
        return token!=0 && token==activeDownload;
    }

    public static synchronized boolean downloadActive(){
        return activeDownload!=0;
    }

    public static synchronized boolean installInProgress(){
        return installInProgress;
    }

    /**
     * Attach the live connection so cancel can disconnect it. Returns
     * false (and disconnects {@code con}) if the token was already
     * cancelled/superseded — the caller must abort in that case.
     */
    public static boolean registerDownloadConnection(long token,
                                                     HttpURLConnection con){
        synchronized(UpdateChecker.class){
            if(isDownloadCurrent(token)){ activeDownloadCon=con; return true; }
        }
        try{ con.disconnect(); }catch(Exception ignored){}
        return false;
    }

    /**
     * Cancel the download with this token: invalidates it at once (an
     * immediate retry via beginDownload() gets a new token) and
     * disconnects its connection. A stale token cancels nothing, so a
     * late cancel tap can never kill the retry that replaced it.
     * Returns true if this call actually cancelled the live download.
     */
    public static boolean cancelDownload(Context ctx,long token){
        HttpURLConnection con;
        synchronized(UpdateChecker.class){
            if(!isDownloadCurrent(token)) return false;
            activeDownload=0;
            con=activeDownloadCon; activeDownloadCon=null;
        }
        if(con!=null) try{ con.disconnect(); }catch(Exception ignored){}
        Prefs.sp(ctx).edit()
                .putBoolean("update_download_active",false)
                .putBoolean("update_download_cancelled",true).apply();
        return true;
    }

    /**
     * Download thread finished (success, failure or cancelled). Only
     * the live token clears the state; a superseded thread's finally
     * block must not clear the retry's state. Returns true if cleared.
     */
    public static synchronized boolean finishDownload(Context ctx,long token){
        if(!isDownloadCurrent(token)) return false;
        activeDownload=0; activeDownloadCon=null;
        Prefs.sp(ctx).edit()
                .putBoolean("update_download_active",false).apply();
        return true;
    }

    /**
     * Hand a verified download over to the installer: ends the
     * download state and marks install in progress. Returns false if
     * the token is stale (cancelled while verifying) — do not install.
     */
    public static synchronized boolean beginInstall(Context ctx,long token){
        if(!isDownloadCurrent(token)) return false;
        activeDownload=0; activeDownloadCon=null;
        installInProgress=true;
        Prefs.sp(ctx).edit()
                .putBoolean("update_download_active",false)
                .putBoolean("update_install_in_progress",true).apply();
        return true;
    }

    /** Install confirmation screen is up (InstallReceiver pending). */
    public static synchronized void markInstallPending(Context ctx){
        installInProgress=true;
        Prefs.sp(ctx).edit()
                .putBoolean("update_install_in_progress",true).apply();
    }

    /**
     * Reset download/install state after a FINAL install result, so
     * the Update button can be used again. Crucially this includes
     * user cancellation (STATUS_FAILURE_ABORTED): the pending version
     * is kept (InstallReceiver only clears it on success), so tapping
     * Update retries the same update. Called by InstallReceiver
     * before it broadcasts, so any UI reacting to the result already
     * sees the reset state.
     */
    public static synchronized void resetAfterInstallResult(Context ctx,
                                                             int status){
        activeDownload=0; activeDownloadCon=null;
        installInProgress=false;
        downloadGen++; // invalidate any token still held by old threads
        Prefs.sp(ctx).edit()
                .putBoolean("update_download_active",false)
                .putBoolean("update_install_in_progress",false)
                .putBoolean("update_download_cancelled",false).apply();
    }

    /** True when tapping Update can start a fresh download/install. */
    public static synchronized boolean canRetryUpdate(Context ctx){
        return activeDownload==0 && !installInProgress
                && !pendingVersion(ctx).isEmpty()
                && isNewer(ctx,pendingVersion(ctx));
    }

    /** Schedule/cancel the ~15-minute background check.
     *  RTC_WAKEUP so the check still runs while the phone is asleep;
     *  inexact so Android can batch it with other wakeups. */
    public static void scheduleBackground(Context ctx){
        refreshVersion(ctx);
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return;
        Intent i=new Intent(ctx,UpdateAlarmReceiver.class);
        PendingIntent pi=PendingIntent.getBroadcast(ctx,201,i,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        if(!autoCheckOn(ctx)){ am.cancel(pi); return; }
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis()+AlarmManager.INTERVAL_FIFTEEN_MINUTES,
                AlarmManager.INTERVAL_FIFTEEN_MINUTES,pi);
    }

    /** True if this app may ask the system to install packages
     *  ("Install unknown apps" permission granted for this app). */
    public static boolean canRequestPackageInstalls(Context ctx){
        try{ return ctx.getPackageManager().canRequestPackageInstalls(); }
        catch(Exception e){ return false; }
    }

    /** Settings screen where the user grants "Install unknown apps"
     *  for this app. Start it (catch ActivityNotFoundException) when
     *  {@link #canRequestPackageInstalls(Context)} is false. */
    public static Intent installPermissionIntent(Context ctx){
        Intent i=new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:"+ctx.getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    /** True if a system notification posted now would actually be shown:
     *  POST_NOTIFICATIONS granted (Android 13+) and notifications enabled. */
    public static boolean notificationsAllowed(Context ctx){
        if(Build.VERSION.SDK_INT>=33
                &&ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        !=PackageManager.PERMISSION_GRANTED)
            return false;
        NotificationManager nm=(NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm!=null&&nm.areNotificationsEnabled();
    }

    /**
     * Manual ("Check for updates" tap) result. {@code message} is
     * always a non-empty, user-ready line in the app language —
     * including when Stay is ON or auto-check is OFF, where the
     * automatic popup is suppressed but a manual check must still
     * tell the user what it found. {@code newer} says whether
     * {@code latestTag} is newer than the installed version.
     */
    public interface ManualCallback{
        void done(boolean ok,boolean newer,String latestTag,String url,
                  String error,String message);
    }

    /**
     * Manual check: always reports a result/message through the
     * callback (exactly once, background thread), even with Stay ON
     * or auto-check OFF. Never posts a system notification and never
     * relies on the automatic popup; the caller shows {@code message}
     * (and may open the update sheet itself when {@code newer}).
     * The pending version/changelog are still stored, so the sheet
     * and a later retry work.
     */
    public static void checkManual(final Context ctx,final ManualCallback cb){
        final Context app=ctx.getApplicationContext();
        checkInternal(app,true,(ok,tag,url,err)->{
            boolean bn=Prefs.bn(app);
            boolean newer=ok&&tag!=null&&isNewer(app,tag);
            String message;
            if(!ok){
                // Fallback to the already-known pending version: the
                // sheet (with in-app download) can still be offered
                // even when this check itself could not complete.
                String pending=pendingVersion(app);
                boolean pendingNewer=!pending.isEmpty()&&isNewer(app,pending);
                if(pendingNewer){ newer=true; tag=pending; }
                boolean rateLimited=err!=null
                        &&err.startsWith(ERROR_RATE_LIMIT);
                if(rateLimited){
                    long mins=rateLimitMinutesLeft(err);
                    String wait=mins>0
                            ?(bn?" প্রায় "+bnDigits(mins)
                                    +" মিনিট পরে আবার চেষ্টা করুন।"
                                :" Try again in about "+mins+" minutes.")
                            :(bn?" কিছুক্ষণ পরে আবার চেষ্টা করুন।"
                                :" Try again in a little while.");
                    message=bn?"GitHub-এর সাময়িক সীমা (rate limit) শেষ হয়ে গেছে — Internet ঠিক আছে, Update চেকটা এখন করা যাচ্ছে না।"+wait
                            :"GitHub's temporary rate limit is used up — your internet is fine, the update check just cannot run right now."+wait;
                }else{
                    message=bn?"Update চেক করা যায়নি। Internet চালু আছে কিনা দেখে আবার চেষ্টা করুন।"
                            :"Could not check for updates. Check your internet and try again.";
                }
                if(pendingNewer)
                    message+=bn?" তবে আগের জানা নতুন version "+pending+" আছে — সেটাই দেখানো হচ্ছে।"
                            :" The already-known new version "+pending+" is shown instead.";
            }else if(newer&&stayOn(app)){
                message=bn?"নতুন version "+tag+" এসেছে, কিন্তু \"Stay\" চালু থাকায় Update-এর খবর দেখানো হচ্ছে না। চাইলে Stay বন্ধ করে Update করুন।"
                        :"Version "+tag+" is available, but Stay is ON so update alerts are off. Turn Stay off to update.";
            }else if(newer){
                message=bn?"নতুন version "+tag+" এসেছে।"
                        :"Version "+tag+" is available.";
            }else{
                message=bn?"আপনি সর্বশেষ version-এই আছেন (Version "
                                +currentVersion(app)+")।"
                        :"You are already on the latest version ("
                                +currentVersion(app)+").";
            }
            if(cb!=null) cb.done(ok,newer,tag,url,err,message);
        });
    }

    /** Minutes until the rate limit resets, from a
     *  "RATE_LIMIT:<epochSeconds>" error; 0 if unknown/past. */
    static long rateLimitMinutesLeft(String err){
        if(err==null) return 0;
        int i=err.indexOf(':');
        if(i<0) return 0;
        try{
            long resetSec=Long.parseLong(err.substring(i+1).trim());
            long leftSec=resetSec-System.currentTimeMillis()/1000L;
            return leftSec>0?(leftSec+59)/60:0;
        }catch(Exception e){ return 0; }
    }

    static String bnDigits(long n){
        String d="০১২৩৪৫৬৭৮৯", s=String.valueOf(n);
        StringBuilder sb=new StringBuilder();
        for(char c:s.toCharArray())
            sb.append(c>='0'&&c<='9'?d.charAt(c-'0'):c);
        return sb.toString();
    }

    /**
     * Check GitHub for the latest release on a background thread.
     * The callback (if any) is invoked exactly once, on that background
     * thread — post to a Handler before touching UI. Offline / any error:
     * callback gets ok=false and nothing is shown to the user here
     * (automatic checks stay silent; the next resume/background cycle
     * retries). This is the automatic/background entry point: with
     * auto-check OFF or Stay ON it posts no notification and the
     * pending popup stays suppressed
     * ({@link #shouldShowPendingPopup(Context)}).
     * For a user-tapped check use
     * {@link #checkManual(Context,ManualCallback)}.
     * Concurrent calls (app open + resume + background alarm) are
     * coalesced into ONE network check; every caller still gets its
     * own exactly-once callback. That also protects the GitHub API
     * rate limit from resume bursts.
     */
    public static void check(Context ctx,Callback cb){
        checkInternal(ctx,false,cb);
    }

    private static final class Waiter{
        final boolean manual; final Callback cb;
        Waiter(boolean m,Callback c){ manual=m; cb=c; }
    }
    private static final java.util.List<Waiter> checkWaiters=
            new java.util.ArrayList<>();
    private static boolean checkInFlight=false;

    private static void checkInternal(Context ctx,final boolean manual,
                                      Callback cb){
        final Context app=ctx.getApplicationContext();
        refreshVersion(app);
        synchronized(checkWaiters){
            checkWaiters.add(new Waiter(manual,cb));
            if(checkInFlight) return; // join the running check
            checkInFlight=true;
        }
        new Thread(()->{
            boolean ok=false; String tag=null,url=null,error=null;
            try{
                String[] r=fetchLatest(app); // {tag,url} or throws
                ok=true; tag=r[0]; url=r[1];
            }catch(CheckFailure f){
                error=f.getMessage();
            }catch(Exception e){
                // No internet etc: stay silent, retry next cycle.
                error=e.getMessage();
            }
            java.util.List<Waiter> waiters;
            synchronized(checkWaiters){
                waiters=new java.util.ArrayList<>(checkWaiters);
                checkWaiters.clear();
                checkInFlight=false;
            }
            // Notify once if any automatic waiter joined and auto-check
            // is still ON now (user may have toggled it during fetch).
            // A purely manual check never posts a system notification.
            boolean anyAuto=false;
            for(Waiter w:waiters) if(!w.manual) anyAuto=true;
            if(ok&&anyAuto&&tag!=null&&isNewer(app,tag)&&autoCheckOn(app))
                notifyOnce(app,tag);
            for(Waiter w:waiters)
                if(w.cb!=null) w.cb.done(ok,tag,url,error);
        }).start();
    }

    private static final class CheckFailure extends Exception{
        CheckFailure(String m){ super(m); }
    }

    /**
     * Fetch + store the latest release. Returns {tag, releaseUrl}.
     * Primary path: GitHub API (asset size + SHA-256 digest included).
     * On an API rate limit: non-API fallback (see
     * {@link #fetchLatestFallback}). Throws CheckFailure with
     * {@link #ERROR_RATE_LIMIT} when rate-limited and the fallback
     * also fails, so callers can say that distinctly.
     */
    private static String[] fetchLatest(Context app) throws Exception{
        HttpURLConnection con=null;
        try{
            URL u=new URL("https://api.github.com/repos/"+GITHUB_OWNER+"/"+GITHUB_REPO+"/releases/latest");
            con=(HttpURLConnection)u.openConnection();
            con.setConnectTimeout(10000); con.setReadTimeout(10000);
            con.setUseCaches(false);
            con.setRequestProperty("Cache-Control","no-cache");
            con.setRequestProperty("Accept","application/vnd.github+json");
            con.setRequestProperty("User-Agent","MyStepCounter/"+currentVersion(app));
            int code=con.getResponseCode();
            if(code!=200){
                String errBody=readLimited(con.getErrorStream(),8192);
                if(isRateLimitResponse(code,
                        con.getHeaderField("X-RateLimit-Remaining"),
                        con.getHeaderField("Retry-After"),errBody)){
                    String reset=con.getHeaderField("X-RateLimit-Reset");
                    try{
                        return fetchLatestFallback(app);
                    }catch(Exception fallbackFailed){
                        throw new CheckFailure(ERROR_RATE_LIMIT
                                +(reset!=null&&!reset.trim().isEmpty()
                                        ?":"+reset.trim():""));
                    }
                }
                throw new CheckFailure("HTTP "+code);
            }
            StringBuilder sb=new StringBuilder();
            try(BufferedReader br=new BufferedReader(
                    new InputStreamReader(con.getInputStream(),"UTF-8"))){
                String line;
                while((line=br.readLine())!=null) sb.append(line);
            }
            JSONObject o=new JSONObject(sb.toString());
            String tag=o.optString("tag_name","");
            String url=o.optString("html_url","");
            String body=o.optString("body","");
            String apkUrl=""; long apkSize=0; String apkDigest="";
            JSONArray assets=o.optJSONArray("assets");
            if(assets!=null){
                for(int i=0;i<assets.length();i++){
                    JSONObject a=assets.getJSONObject(i);
                    if(a.optString("name","").toLowerCase().endsWith(".apk")){
                        apkUrl=a.optString("browser_download_url","");
                        // Expected size + SHA-256 digest from GitHub, so a
                        // corrupted/truncated download is detected exactly
                        // instead of failing later as "invalid/corrupt".
                        apkSize=a.optLong("size",0);
                        apkDigest=a.optString("digest","");
                        break;
                    }
                }
            }
            storeLatest(app,tag,url,body,apkUrl,apkSize,apkDigest);
            return new String[]{tag,url};
        }finally{
            if(con!=null) con.disconnect();
        }
    }

    /**
     * Rate-limit fallback that does not use the GitHub API:
     * 1) tag from the github.com /releases/latest redirect;
     * 2) changelog = only the encoded MSC1 block from the repo's
     *    update-info.txt, used only when its tag matches (readable
     *    text is never stored/shown; the rendered release page strips
     *    the comment, so it cannot provide it);
     * 3) in-app download URL = the fixed asset name under that tag,
     *    HEAD-checked so a missing asset is not offered;
     * 4) size/digest: kept from the stored pending record when it is
     *    the same tag; otherwise the lone sha256 digest in the
     *    expanded-assets fragment is used when unambiguous.
     *    Download verification still enforces
     *    package + strictly newer versionCode + same signature, and
     *    the SHA-256 hash whenever one is known.
     */
    private static String[] fetchLatestFallback(Context app)
            throws Exception{
        String base="https://github.com/"+GITHUB_OWNER+"/"+GITHUB_REPO;
        HttpURLConnection con=null;
        String tag=null;
        try{
            con=openGet(app,base+"/releases/latest");
            con.setInstanceFollowRedirects(false);
            int code=con.getResponseCode();
            if(code>=300&&code<400)
                tag=tagFromReleaseLocation(con.getHeaderField("Location"));
        }finally{ if(con!=null) con.disconnect(); }
        if(tag==null||tag.isEmpty())
            throw new CheckFailure("fallback: no tag");
        String url=base+"/releases/tag/"+tag;
        String apkUrl=base+"/releases/download/"+tag+"/"+APK_ASSET_NAME;
        if(!assetExists(app,apkUrl)) apkUrl="";
        // Preserve size/digest already known for this exact tag.
        long apkSize=0; String apkDigest="";
        if(tag.equals(pendingVersion(app))){
            apkSize=Prefs.sp(app).getLong("pending_apk_size",0);
            String d=Prefs.sp(app).getString("pending_apk_digest","");
            apkDigest=d==null?"":d;
        }
        String body="";
        try{
            String info=readUrlLimited(app,
                    "https://raw.githubusercontent.com/"+GITHUB_OWNER
                            +"/"+GITHUB_REPO+"/main/update-info.txt",
                    256*1024);
            String msc1=msc1FromUpdateInfo(info,tag);
            if(msc1!=null) body=msc1;
        }catch(Exception ignored){
            // Preserved/generic changelog below still applies.
        }
        if(apkDigest.isEmpty()){
            try{
                String frag=readUrlLimited(app,base
                        +"/releases/expanded_assets/"+tag,256*1024);
                java.util.Set<String> digests=new java.util.HashSet<>();
                java.util.regex.Matcher m=java.util.regex.Pattern
                        .compile("sha256:([0-9a-fA-F]{64})").matcher(frag);
                while(m.find()) digests.add(m.group(1).toLowerCase(
                        java.util.Locale.US));
                if(digests.size()==1)
                    apkDigest="sha256:"+digests.iterator().next();
            }catch(Exception ignored){
                // Signature + version checks still enforce safety.
            }
        }
        // Never let a partial fallback erase better data already
        // stored for this same tag (changelog / download URL).
        if(tag.equals(pendingVersion(app))){
            if(body.isEmpty()){
                String old=Prefs.sp(app)
                        .getString("pending_changelog","");
                body=old==null?"":old;
            }
            if(apkUrl.isEmpty()){
                String old=Prefs.sp(app)
                        .getString("pending_apk_url","");
                apkUrl=old==null?"":old;
            }
        }
        storeLatest(app,tag,url,body,apkUrl,apkSize,apkDigest);
        return new String[]{tag,url};
    }

    private static HttpURLConnection openGet(Context app,String url)
            throws Exception{
        HttpURLConnection con=(HttpURLConnection)
                new URL(url).openConnection();
        con.setConnectTimeout(10000); con.setReadTimeout(10000);
        con.setUseCaches(false);
        con.setRequestProperty("Cache-Control","no-cache");
        con.setRequestProperty("User-Agent",
                "MyStepCounter/"+currentVersion(app));
        return con;
    }

    /** HEAD the asset URL: 200 or a redirect to the signed download
     *  means the fixed-name asset exists under this tag. */
    private static boolean assetExists(Context app,String apkUrl){
        HttpURLConnection con=null;
        try{
            con=openGet(app,apkUrl);
            con.setRequestMethod("HEAD");
            con.setInstanceFollowRedirects(false);
            int code=con.getResponseCode();
            return code==200||(code>=300&&code<400);
        }catch(Exception e){
            return false;
        }finally{ if(con!=null) con.disconnect(); }
    }

    private static String readUrlLimited(Context app,String url,int max)
            throws Exception{
        HttpURLConnection con=openGet(app,url);
        try{
            if(con.getResponseCode()!=200)
                throw new CheckFailure("HTTP "+con.getResponseCode());
            String text=readLimited(con.getInputStream(),max);
            return text==null?"":text;
        }finally{ con.disconnect(); }
    }

    private static String readLimited(java.io.InputStream in,int max){
        if(in==null) return null;
        try{
            java.io.ByteArrayOutputStream out=
                    new java.io.ByteArrayOutputStream();
            byte[] buf=new byte[8192]; int n;
            while(out.size()<max&&(n=in.read(buf,0,
                    Math.min(buf.length,max-out.size())))!=-1)
                out.write(buf,0,n);
            return out.toString("UTF-8");
        }catch(Exception e){
            return null;
        }finally{
            try{ in.close(); }catch(Exception ignored){}
        }
    }

    /** Store the latest-release result; pending only when strictly
     *  newer than the installed version (same version never pops). */
    private static void storeLatest(Context app,String tag,String url,
            String body,String apkUrl,long apkSize,String apkDigest){
        boolean newer=isNewer(app,tag);
        SharedPreferences.Editor ed=Prefs.sp(app).edit()
                .putLong("update_last_check",System.currentTimeMillis())
                .putString("update_latest",tag)
                .putString("update_url",url);
        if(newer){
            ed.putString("pending_version",tag)
              .putString("pending_changelog",body==null?"":body)
              .putString("pending_apk_url",apkUrl)
              .putLong("pending_apk_size",apkSize)
              .putString("pending_apk_digest",apkDigest)
              .putString("pending_release_url",url);
        }else{
            ed.remove("pending_version").remove("pending_changelog")
              .remove("pending_apk_url").remove("pending_release_url")
              .remove("pending_apk_size").remove("pending_apk_digest");
        }
        ed.apply();
    }

    /**
     * Exactly one system notification per version, posted immediately when
     * a newer version is first seen. "notified_version" is written ONLY
     * after nm.notify() succeeds with permission granted and the channel
     * unblocked — otherwise the next background cycle retries, so granting
     * the permission later still produces the notification.
     */
    private static void notifyOnce(Context ctx,String tag){
        if(tag==null||tag.isEmpty()) return;
        if(!autoCheckOn(ctx)) return; // auto OFF / Stay ON: no alert, not marked
        SharedPreferences sp=Prefs.sp(ctx);
        if(tag.equals(sp.getString("notified_version",""))) return;
        boolean bn=Prefs.bn(ctx);
        // In-app notification list entry: once per version, even if the
        // system notification is currently blocked (separate marker so a
        // later successful system notification does not duplicate it).
        if(!tag.equals(sp.getString("update_notif_logged_version",""))){
            try{
                Db.get(ctx).addNotif(
                        bn?"🆕 নতুন Version এসেছে: "+tag:"🆕 New version available: "+tag,
                        bn?"অ্যাপ খুললেই কী কী নতুন এসেছে দেখতে পাবেন।":"Open the app to see what's new.");
                sp.edit().putString("update_notif_logged_version",tag).apply();
            }catch(Exception ignored){}
        }
        if(!notificationsAllowed(ctx)) return; // not marked; retry next cycle
        try{
            NotificationManager nm=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm==null) return;
            // ensure channel exists even if the counting service is not running
            nm.createNotificationChannel(new NotificationChannel(
                    StepService.CH_ALERT,"Goal & Badges",
                    NotificationManager.IMPORTANCE_DEFAULT));
            NotificationChannel ch=nm.getNotificationChannel(StepService.CH_ALERT);
            if(ch!=null&&ch.getImportance()==NotificationManager.IMPORTANCE_NONE)
                return; // channel blocked by user; not marked, retry later
            Intent open=new Intent(ctx,MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                    |Intent.FLAG_ACTIVITY_SINGLE_TOP);
            open.putExtra(EXTRA_OPEN_UPDATE,true);
            PendingIntent pi=PendingIntent.getActivity(ctx,202,open,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            nm.notify(NOTIF_ID,new Notification.Builder(ctx,StepService.CH_ALERT)
                    .setSmallIcon(R.drawable.ic_stat_steps)
                    .setContentTitle(bn?"🆕 My Step Counter "+tag+" এসেছে"
                            :"🆕 My Step Counter "+tag+" is available")
                    .setContentText(bn?"অ্যাপ খুলে Update করুন।":"Open the app to update.")
                    .setContentIntent(pi).setAutoCancel(true).build());
            // Posted successfully — only now mark this version as notified.
            sp.edit().putString("notified_version",tag).apply();
        }catch(Exception ignored){
            // Not marked; the next background cycle will try again.
        }
    }

    /** True if the release tag is newer than the installed version. */
    public static boolean isNewer(Context ctx,String tag){
        return compareVersions(tag,currentVersion(ctx))>0;
    }

    /**
     * @deprecated Uses the cached manifest version; if no Context-taking
     * method has run yet the cache is empty and any valid tag looks newer.
     * Prefer {@link #isNewer(Context,String)}.
     */
    @Deprecated
    public static boolean isNewer(String tag){
        return compareVersions(tag,CURRENT_VERSION)>0;
    }

    /**
     * Compare two version strings ("v1.4", "1.4.1", "1.10" vs "1.9",
     * "1.4-beta" &lt; "1.4"). Returns &gt;0 if a is newer than b, &lt;0 if
     * older, 0 if equal. Build metadata after '+' is ignored; missing
     * numeric parts count as 0, so "1.4" equals "1.4.0".
     */
    public static int compareVersions(String a,String b){
        String[] pa=splitVersion(a), pb=splitVersion(b);
        String[] ca=pa[0].split("\\."), cb=pb[0].split("\\.");
        for(int i=0;i<Math.max(ca.length,cb.length);i++){
            long x=i<ca.length?parseLeading(ca[i]):0;
            long y=i<cb.length?parseLeading(cb[i]):0;
            if(x!=y) return x>y?1:-1;
        }
        // Same core: a plain release is newer than any pre-release of it.
        if(pa[1].isEmpty()&&pb[1].isEmpty()) return 0;
        if(pa[1].isEmpty()) return 1;
        if(pb[1].isEmpty()) return -1;
        String[] ra=pa[1].split("\\."), rb=pb[1].split("\\.");
        for(int i=0;i<Math.max(ra.length,rb.length);i++){
            if(i>=ra.length) return -1; // shorter pre-release is older
            if(i>=rb.length) return 1;
            boolean na=isNumeric(ra[i]), nb=isNumeric(rb[i]);
            if(na&&nb){
                long x=parseLeading(ra[i]), y=parseLeading(rb[i]);
                if(x!=y) return x>y?1:-1;
            }else if(na!=nb){
                return na?-1:1; // numeric identifiers rank below alphanumeric
            }else{
                int c=ra[i].compareTo(rb[i]);
                if(c!=0) return c>0?1:-1;
            }
        }
        return 0;
    }

    /** Returns {core, prerelease}; strips a leading v/V and +metadata. */
    private static String[] splitVersion(String v){
        if(v==null) return new String[]{"",""};
        String s=v.trim();
        if(s.length()>1&&(s.charAt(0)=='v'||s.charAt(0)=='V')
                &&Character.isDigit(s.charAt(1)))
            s=s.substring(1);
        int plus=s.indexOf('+');
        if(plus>=0) s=s.substring(0,plus);
        int dash=s.indexOf('-');
        if(dash>=0) return new String[]{s.substring(0,dash),s.substring(dash+1)};
        return new String[]{s,""};
    }

    /** Leading number of a segment ("4a" -> 4, "a" -> 0). */
    private static long parseLeading(String s){
        int end=0;
        while(end<s.length()&&Character.isDigit(s.charAt(end))) end++;
        if(end==0) return 0;
        try{ return Long.parseLong(s.substring(0,Math.min(end,15))); }
        catch(Exception e){ return 0; }
    }

    private static boolean isNumeric(String s){
        if(s.isEmpty()) return false;
        for(int i=0;i<s.length();i++)
            if(!Character.isDigit(s.charAt(i))) return false;
        return true;
    }
}
