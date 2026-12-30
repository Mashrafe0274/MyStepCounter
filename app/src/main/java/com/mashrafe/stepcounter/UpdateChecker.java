package com.mashrafe.stepcounter;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Update system via GitHub Releases (Mashrafe0274/MyStepCounter).
 * - Background check about every 15 minutes (inexact alarm, battery-friendly),
 *   only while auto-check is ON. No internet = silent, retry next cycle.
 * - New version: exactly one notification per version.
 * - Pending version + changelog + APK download URL are stored for the
 *   in-app bottom-sheet popup shown on app open.
 */
public class UpdateChecker {
    public static final String GITHUB_OWNER="Mashrafe0274";
    public static final String GITHUB_REPO="MyStepCounter";
    public static final String CURRENT_VERSION="1.1";

    public static boolean configured(){ return true; }

    public interface Callback{ void done(boolean ok,String latestTag,String url,String error); }

    public static boolean autoCheckOn(Context ctx){
        return Prefs.sp(ctx).getBoolean("auto_update",true)
                && !Prefs.sp(ctx).getBoolean("stay_current",false);
    }

    /** Schedule/cancel the ~15-minute background check. */
    public static void scheduleBackground(Context ctx){
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return;
        Intent i=new Intent(ctx,UpdateAlarmReceiver.class);
        PendingIntent pi=PendingIntent.getBroadcast(ctx,201,i,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        if(!autoCheckOn(ctx)){ am.cancel(pi); return; }
        am.setInexactRepeating(AlarmManager.RTC,
                System.currentTimeMillis()+AlarmManager.INTERVAL_FIFTEEN_MINUTES,
                AlarmManager.INTERVAL_FIFTEEN_MINUTES,pi);
    }

    public static void check(Context ctx,Callback cb){
        new Thread(()->{
            try{
                URL u=new URL("https://api.github.com/repos/"+GITHUB_OWNER+"/"+GITHUB_REPO+"/releases/latest");
                HttpURLConnection con=(HttpURLConnection)u.openConnection();
                con.setConnectTimeout(10000); con.setReadTimeout(10000);
                con.setRequestProperty("Accept","application/vnd.github+json");
                con.setRequestProperty("User-Agent","MyStepCounter/"+CURRENT_VERSION);
                int code=con.getResponseCode();
                if(code!=200){ if(cb!=null) cb.done(false,null,null,"HTTP "+code); return; }
                BufferedReader br=new BufferedReader(new InputStreamReader(con.getInputStream(),"UTF-8"));
                StringBuilder sb=new StringBuilder(); String line;
                while((line=br.readLine())!=null) sb.append(line);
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
                boolean newer=isNewer(tag);
                android.content.SharedPreferences.Editor ed=Prefs.sp(ctx).edit()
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
                      .remove("pending_apk_url");
                }
                ed.apply();
                if(newer) notifyOnce(ctx,tag);
                if(cb!=null) cb.done(true,tag,url,null);
            }catch(Exception e){
                // No internet etc: stay silent, retry next cycle.
                if(cb!=null) cb.done(false,null,null,e.getMessage());
            }
        }).start();
    }

    /** Exactly one notification per version. */
    private static void notifyOnce(Context ctx,String tag){
        if(tag.equals(Prefs.sp(ctx).getString("notified_version",""))) return;
        Prefs.sp(ctx).edit().putString("notified_version",tag).apply();
        boolean bn=Prefs.bn(ctx);
        Db.get(ctx).addNotif(
                bn?"🆕 নতুন Version এসেছে: "+tag:"🆕 New version available: "+tag,
                bn?"অ্যাপ খুললেই কী কী নতুন এসেছে দেখতে পাবেন।":"Open the app to see what's new.");
        try{
            NotificationManager nm=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm==null) return;
            // ensure channel exists even if the counting service is not running
            nm.createNotificationChannel(new android.app.NotificationChannel(
                    StepService.CH_ALERT,"Goal & Badges",
                    NotificationManager.IMPORTANCE_DEFAULT));
            Intent open=new Intent(ctx,MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi=PendingIntent.getActivity(ctx,202,open,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            nm.notify(88,new Notification.Builder(ctx,StepService.CH_ALERT)
                    .setSmallIcon(R.drawable.ic_stat_steps)
                    .setContentTitle(bn?"🆕 My Step Counter "+tag+" এসেছে"
                            :"🆕 My Step Counter "+tag+" is available")
                    .setContentText(bn?"অ্যাপ খুলে Update করুন।":"Open the app to update.")
                    .setContentIntent(pi).setAutoCancel(true).build());
        }catch(Exception ignored){}
    }

    public static boolean isNewer(String tag){
        if(tag==null||tag.isEmpty()) return false;
        String t=tag.startsWith("v")||tag.startsWith("V")?tag.substring(1):tag;
        String[] a=t.split("\\."), b=CURRENT_VERSION.split("\\.");
        for(int i=0;i<Math.max(a.length,b.length);i++){
            int x=i<a.length?parse(a[i]):0, y=i<b.length?parse(b[i]):0;
            if(x!=y) return x>y;
        }
        return false;
    }
    private static int parse(String s){
        try{ return Integer.parseInt(s.replaceAll("[^0-9]","")); }catch(Exception e){ return 0; }
    }
}
