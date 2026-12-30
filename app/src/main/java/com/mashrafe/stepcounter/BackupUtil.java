package com.mashrafe.stepcounter;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Backup JSON + auto-backup writing, usable from UI and background receiver. */
public class BackupUtil {
public static String backupJson(android.content.Context ctx){
    try{
        JSONObject root=new JSONObject();
        root.put("app","MyStepCounter"); root.put("version",2);
        root.put("created_at",System.currentTimeMillis());
        JSONObject profile=new JSONObject();
        profile.put("name",Prefs.name(ctx));
        profile.put("height",Prefs.heightCm(ctx));
        profile.put("weight",Prefs.weightKg(ctx));
        profile.put("goal",Prefs.goal(ctx));
        profile.put("age",Prefs.sp(ctx).getInt("age",0));
        profile.put("sex",Prefs.sp(ctx).getString("sex",""));
        profile.put("height_set",Prefs.sp(ctx).getBoolean("height_set",false));
        profile.put("weight_set",Prefs.sp(ctx).getBoolean("weight_set",false));
        root.put("profile",profile);
        JSONObject settings=new JSONObject();
        for(java.util.Map.Entry<String,?> e:Prefs.sp(ctx).getAll().entrySet()){
            String k=e.getKey();
            if(k.startsWith("pending_")||k.startsWith("install_")
                    ||k.equals("notified_version")) continue;
            Object v=e.getValue();
            if(v instanceof String||v instanceof Boolean||v instanceof Integer
                    ||v instanceof Long||v instanceof Float) settings.put(k,v);
        }
        root.put("settings",settings);
        JSONArray days=new JSONArray();
        for(Db.Day d:Db.get(ctx).allDaysDesc()){
            JSONObject o=new JSONObject();
            o.put("date",d.date); o.put("steps",d.steps); o.put("walk",d.walk);
            o.put("run",d.run); o.put("active",d.activeMin);
                o.put("active_sec",d.activeSec); o.put("goal",d.goal); o.put("goal_met",d.goalMet);
            JSONArray hours=new JSONArray();
            for(int h:Db.get(ctx).hourly(d.date)) hours.put(h);
            o.put("hours",hours);
            days.put(o);
        }
        root.put("days",days);
        JSONArray sessions=new JSONArray();
        for(String kind:new String[]{"run","walk"}){
            for(Db.Session ss:Db.get(ctx).sessionsAll(kind)){
                JSONObject o=new JSONObject();
                o.put("kind",kind); o.put("ts",ss.ts);
                o.put("duration",ss.durationSec); o.put("steps",ss.steps);
                o.put("distance_m",ss.distanceM); o.put("gps_m",ss.gpsDistanceM);
                o.put("effort",ss.effort);
                if(ss.notes!=null) o.put("notes",ss.notes);
                if(ss.route!=null) o.put("route",ss.route);
                sessions.put(o);
            }
        }
        root.put("sessions",sessions);
        JSONArray weights=new JSONArray();
        for(double[] w:Db.get(ctx).weightLog()){
            JSONObject o=new JSONObject();
            o.put("ts",(long)w[0]); o.put("kg",w[1]);
            weights.put(o);
        }
        root.put("weights",weights);
        return root.toString(2);
    }catch(Exception e){ return "{}"; }
}

public static boolean writeAutoBackup(android.content.Context ctx){
    String folder=Prefs.sp(ctx).getString("auto_backup_folder","");
    if(folder.isEmpty()) return false;
    try{
        Uri treeUri=Uri.parse(folder);
        String docId=android.provider.DocumentsContract.getTreeDocumentId(treeUri);
        Uri parent=android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri,docId);
        String name="my-step-counter-backup-"
                +new SimpleDateFormat("yyyy-MM-dd",Locale.US).format(new Date())+".json";
        // list children: remove same-day duplicate, prune old backups
        Uri children=android.provider.DocumentsContract
                .buildChildDocumentsUriUsingTree(treeUri,docId);
        java.util.List<String[]> found=new ArrayList<>();
        try(android.database.Cursor cur=ctx.getContentResolver().query(children,
                new String[]{android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null,null,null)){
            while(cur!=null&&cur.moveToNext()){
                String dn=cur.getString(1);
                if(dn!=null&&dn.startsWith("my-step-counter-backup-"))
                    found.add(new String[]{cur.getString(0),dn});
            }
        }catch(Exception ignored){}
        for(String[] f:found){
            if(f[1].equals(name)){
                try{ android.provider.DocumentsContract.deleteDocument(
                        ctx.getContentResolver(),
                        android.provider.DocumentsContract
                            .buildDocumentUriUsingTree(treeUri,f[0]));
                }catch(Exception ignored){}
            }
        }
        java.util.Collections.sort(found,(a,b)->b[1].compareTo(a[1]));
        for(int i=10;i<found.size();i++){
            try{ android.provider.DocumentsContract.deleteDocument(
                    ctx.getContentResolver(),
                    android.provider.DocumentsContract
                        .buildDocumentUriUsingTree(treeUri,found.get(i)[0]));
            }catch(Exception ignored){}
        }
        Uri file=android.provider.DocumentsContract.createDocument(
                ctx.getContentResolver(),parent,"application/json",name);
        if(file==null) return false;
        try(OutputStream os=ctx.getContentResolver().openOutputStream(file)){
            os.write(backupJson(ctx).getBytes("UTF-8"));
        }
        Prefs.sp(ctx).edit().putLong("last_backup_at",System.currentTimeMillis())
                .putLong("last_auto_backup_at",System.currentTimeMillis()).apply();
        return true;
    }catch(Exception e){ return false; }
}

    /** Schedule next auto-backup check (daily/weekly) with a wakeup alarm. */
    public static void schedule(android.content.Context ctx){
        android.content.SharedPreferences sp=Prefs.sp(ctx);
        if(sp.getString("auto_backup_folder","").isEmpty()) return;
        long interval=sp.getString("auto_backup_freq","weekly").equals("daily")
                ?86400000L:7*86400000L;
        long last=sp.getLong("last_auto_backup_at",0);
        long when=Math.max(System.currentTimeMillis()+60000L,last+interval);
        android.app.AlarmManager am=(android.app.AlarmManager)
                ctx.getSystemService(android.content.Context.ALARM_SERVICE);
        if(am==null) return;
        android.content.Intent i=new android.content.Intent(ctx,AutoBackupReceiver.class);
        android.app.PendingIntent pi=android.app.PendingIntent.getBroadcast(ctx,4711,i,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT
                        |android.app.PendingIntent.FLAG_IMMUTABLE);
        am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP,when,pi);
    }
}
