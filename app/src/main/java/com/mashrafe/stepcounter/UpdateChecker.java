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
 *   in-app bottom-sheet popup shown on app open.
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

    public interface Callback{ void done(boolean ok,String latestTag,String url,String error); }

    public static boolean autoCheckOn(Context ctx){
        refreshVersion(ctx);
        return Prefs.sp(ctx).getBoolean("auto_update",true)
                && !Prefs.sp(ctx).getBoolean("stay_current",false);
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
     * Check GitHub for the latest release on a background thread.
     * The callback (if any) is invoked exactly once, on that background
     * thread — post to a Handler before touching UI. Offline / any error:
     * callback gets ok=false and nothing is shown to the user here.
     */
    public static void check(Context ctx,Callback cb){
        final Context app=ctx.getApplicationContext();
        refreshVersion(app);
        new Thread(()->{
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
                if(code!=200){ if(cb!=null) cb.done(false,null,null,"HTTP "+code); return; }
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
                String apkUrl="";
                JSONArray assets=o.optJSONArray("assets");
                if(assets!=null){
                    for(int i=0;i<assets.length();i++){
                        JSONObject a=assets.getJSONObject(i);
                        if(a.optString("name","").toLowerCase().endsWith(".apk")){
                            apkUrl=a.optString("browser_download_url","");
                            break;
                        }
                    }
                }
                boolean newer=isNewer(app,tag);
                SharedPreferences.Editor ed=Prefs.sp(app).edit()
                        .putLong("update_last_check",System.currentTimeMillis())
                        .putString("update_latest",tag)
                        .putString("update_url",url);
                if(newer){
                    ed.putString("pending_version",tag)
                      .putString("pending_changelog",body)
                      .putString("pending_apk_url",apkUrl)
                      .putString("pending_release_url",url);
                }else{
                    ed.remove("pending_version").remove("pending_changelog")
                      .remove("pending_apk_url").remove("pending_release_url");
                }
                ed.apply();
                if(newer) notifyOnce(app,tag);
                if(cb!=null) cb.done(true,tag,url,null);
            }catch(Exception e){
                // No internet etc: stay silent, retry next cycle.
                if(cb!=null) cb.done(false,null,null,e.getMessage());
            }finally{
                if(con!=null) con.disconnect();
            }
        }).start();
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
