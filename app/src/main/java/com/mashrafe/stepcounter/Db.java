package com.mashrafe.stepcounter;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class Db extends SQLiteOpenHelper {
    public static class Day {
        public String date; public int steps, walk, run, activeMin;
        public Day(String d,int s,int w,int r,int a){date=d;steps=s;walk=w;run=r;activeMin=a;}
    }
    public static class Notif {
        public long id, ts; public String title, body; public boolean seen;
    }

    private static Db inst;
    public static synchronized Db get(Context c){
        if(inst==null) inst=new Db(c.getApplicationContext());
        return inst;
    }
    private Db(Context c){ super(c,"steps.db",null,3); }

    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE days(date TEXT PRIMARY KEY, steps INTEGER, walk INTEGER, run INTEGER, active INTEGER)");
        db.execSQL("CREATE TABLE hours(date TEXT, hour INTEGER, steps INTEGER, PRIMARY KEY(date,hour))");
        db.execSQL("CREATE TABLE notifs(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, title TEXT, body TEXT, seen INTEGER)");
        db.execSQL("CREATE TABLE sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, ts INTEGER, duration_sec INTEGER, steps INTEGER, distance_m REAL, notes TEXT, effort INTEGER, photo_uri TEXT, route TEXT, gps_distance_m REAL)");
        db.execSQL("CREATE TABLE weight_log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, kg REAL)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int o,int n){
        if(o<2) db.execSQL("CREATE TABLE IF NOT EXISTS sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, ts INTEGER, duration_sec INTEGER, steps INTEGER, distance_m REAL)");
        if(o<3){
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN notes TEXT"); }catch(Exception ignored){}
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN effort INTEGER"); }catch(Exception ignored){}
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN photo_uri TEXT"); }catch(Exception ignored){}
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN route TEXT"); }catch(Exception ignored){}
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN gps_distance_m REAL"); }catch(Exception ignored){}
            db.execSQL("CREATE TABLE IF NOT EXISTS weight_log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, kg REAL)");
        }
    }

    public static String today(){ return fmt(new Date()); }
    public static String fmt(Date d){ return new SimpleDateFormat("yyyy-MM-dd",Locale.US).format(d); }
    public static String offsetDay(int off){
        Calendar c=Calendar.getInstance(); c.add(Calendar.DAY_OF_YEAR,off); return fmt(c.getTime());
    }

    public synchronized Day day(String date){
        Cursor cur=getReadableDatabase().rawQuery("SELECT steps,walk,run,active FROM days WHERE date=?",new String[]{date});
        Day d=new Day(date,0,0,0,0);
        if(cur.moveToFirst()){ d.steps=cur.getInt(0); d.walk=cur.getInt(1); d.run=cur.getInt(2); d.activeMin=cur.getInt(3); }
        cur.close(); return d;
    }

    /** Add steps; returns new total for the day. */
    public synchronized int addSteps(String date,int delta,boolean running,int hour,boolean newActiveMinute){
        Day d=day(date);
        d.steps+=delta; if(running) d.run+=delta; else d.walk+=delta;
        if(newActiveMinute) d.activeMin+=1;
        ContentValues v=new ContentValues();
        v.put("date",date); v.put("steps",d.steps); v.put("walk",d.walk); v.put("run",d.run); v.put("active",d.activeMin);
        getWritableDatabase().insertWithOnConflict("days",null,v,SQLiteDatabase.CONFLICT_REPLACE);
        // hourly
        Cursor cur=getReadableDatabase().rawQuery("SELECT steps FROM hours WHERE date=? AND hour=?",
                new String[]{date,String.valueOf(hour)});
        int h=cur.moveToFirst()?cur.getInt(0):0; cur.close();
        ContentValues hv=new ContentValues();
        hv.put("date",date); hv.put("hour",hour); hv.put("steps",h+delta);
        getWritableDatabase().insertWithOnConflict("hours",null,hv,SQLiteDatabase.CONFLICT_REPLACE);
        return d.steps;
    }

    public synchronized int[] hourly(String date){
        int[] out=new int[24];
        Cursor cur=getReadableDatabase().rawQuery("SELECT hour,steps FROM hours WHERE date=?",new String[]{date});
        while(cur.moveToNext()){ int h=cur.getInt(0); if(h>=0&&h<24) out[h]=cur.getInt(1); }
        cur.close(); return out;
    }

    public synchronized List<Day> lastDays(int n){
        List<Day> out=new ArrayList<>();
        for(int i=n-1;i>=0;i--) out.add(day(offsetDay(-i)));
        return out;
    }
    public synchronized List<Day> allDaysDesc(){
        List<Day> out=new ArrayList<>();
        Cursor cur=getReadableDatabase().rawQuery("SELECT date,steps,walk,run,active FROM days ORDER BY date DESC",null);
        while(cur.moveToNext()) out.add(new Day(cur.getString(0),cur.getInt(1),cur.getInt(2),cur.getInt(3),cur.getInt(4)));
        cur.close(); return out;
    }
    public synchronized long totalSteps(){
        Cursor cur=getReadableDatabase().rawQuery("SELECT COALESCE(SUM(steps),0) FROM days",null);
        long t=cur.moveToFirst()?cur.getLong(0):0; cur.close(); return t;
    }
    public synchronized Day bestDay(){
        Cursor cur=getReadableDatabase().rawQuery("SELECT date,steps,walk,run,active FROM days ORDER BY steps DESC LIMIT 1",null);
        Day d=null;
        if(cur.moveToFirst()) d=new Day(cur.getString(0),cur.getInt(1),cur.getInt(2),cur.getInt(3),cur.getInt(4));
        cur.close(); return d;
    }
    public synchronized int streak(int goal){
        int s=0;
        // today counts if goal met; otherwise start from yesterday
        int start = day(today()).steps>=goal ? 0 : 1;
        for(int i=start;i<3650;i++){
            if(day(offsetDay(-i)).steps>=goal) s++; else break;
        }
        return s;
    }
    public synchronized int bestStreak(int goal){
        List<Day> all=allDaysDesc(); int best=0,cur=0;
        // allDaysDesc is newest first; walk oldest->newest for runs (gaps break via date check is skipped: only recorded days)
        for(int i=all.size()-1;i>=0;i--){
            if(all.get(i).steps>=goal){ cur++; best=Math.max(best,cur);} else cur=0;
        }
        return Math.max(best,streak(goal));
    }
    public synchronized void putDay(Day d,int[] hours){
        ContentValues v=new ContentValues();
        v.put("date",d.date); v.put("steps",d.steps); v.put("walk",d.walk); v.put("run",d.run); v.put("active",d.activeMin);
        getWritableDatabase().insertWithOnConflict("days",null,v,SQLiteDatabase.CONFLICT_REPLACE);
        if(hours!=null) for(int h=0;h<24&&h<hours.length;h++){
            ContentValues hv=new ContentValues();
            hv.put("date",d.date); hv.put("hour",h); hv.put("steps",hours[h]);
            getWritableDatabase().insertWithOnConflict("hours",null,hv,SQLiteDatabase.CONFLICT_REPLACE);
        }
    }
    public static class Session{
        public long id,ts; public String kind,notes,photoUri,route; public int durationSec,steps,effort; public double distanceM,gpsDistanceM;
    }
    public synchronized long addSession(String kind,long ts,int durationSec,int steps,double distanceM){
        ContentValues v=new ContentValues();
        v.put("kind",kind); v.put("ts",ts); v.put("duration_sec",durationSec);
        v.put("steps",steps); v.put("distance_m",distanceM);
        return getWritableDatabase().insert("sessions",null,v);
    }
    public synchronized void updateSession(long id,String notes,int effort,String photoUri,String route,double gpsM){
        ContentValues v=new ContentValues();
        if(notes!=null) v.put("notes",notes);
        if(effort>0) v.put("effort",effort);
        if(photoUri!=null) v.put("photo_uri",photoUri);
        if(route!=null) v.put("route",route);
        if(gpsM>0) v.put("gps_distance_m",gpsM);
        getWritableDatabase().update("sessions",v,"id=?",new String[]{String.valueOf(id)});
    }
    public synchronized void fixSession(long id,int durationSec,double distanceM){
        ContentValues v=new ContentValues();
        v.put("duration_sec",durationSec); v.put("distance_m",distanceM);
        getWritableDatabase().update("sessions",v,"id=?",new String[]{String.valueOf(id)});
    }
    public synchronized void deleteSession(long id){
        getWritableDatabase().delete("sessions","id=?",new String[]{String.valueOf(id)});
    }
    public synchronized void addWeight(double kg){
        ContentValues v=new ContentValues();
        v.put("ts",System.currentTimeMillis()); v.put("kg",kg);
        getWritableDatabase().insert("weight_log",null,v);
    }
    public synchronized List<double[]> weightLog(){
        List<double[]> out=new ArrayList<>();
        Cursor cur=getReadableDatabase().rawQuery("SELECT ts,kg FROM weight_log ORDER BY ts ASC",null);
        while(cur.moveToNext()) out.add(new double[]{cur.getLong(0),cur.getDouble(1)});
        cur.close(); return out;
    }
    public synchronized List<Session> sessions(String kind){
        List<Session> out=new ArrayList<>();
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT id,ts,duration_sec,steps,distance_m,notes,effort,photo_uri,route,gps_distance_m FROM sessions WHERE kind=? ORDER BY ts DESC LIMIT 200",
            new String[]{kind});
        while(cur.moveToNext()){ Session ss=new Session(); ss.id=cur.getLong(0); ss.ts=cur.getLong(1);
            ss.durationSec=cur.getInt(2); ss.steps=cur.getInt(3); ss.distanceM=cur.getDouble(4);
            ss.notes=cur.getString(5); ss.effort=cur.getInt(6); ss.photoUri=cur.getString(7);
            ss.route=cur.getString(8); ss.gpsDistanceM=cur.getDouble(9);
            ss.kind=kind; out.add(ss); }
        cur.close(); return out;
    }
    public synchronized void addNotif(String title,String body){
        ContentValues v=new ContentValues();
        v.put("ts",System.currentTimeMillis()); v.put("title",title); v.put("body",body); v.put("seen",0);
        getWritableDatabase().insert("notifs",null,v);
    }
    public synchronized List<Notif> notifs(){
        List<Notif> out=new ArrayList<>();
        Cursor cur=getReadableDatabase().rawQuery("SELECT id,ts,title,body,seen FROM notifs ORDER BY ts DESC LIMIT 100",null);
        while(cur.moveToNext()){ Notif n=new Notif(); n.id=cur.getLong(0); n.ts=cur.getLong(1);
            n.title=cur.getString(2); n.body=cur.getString(3); n.seen=cur.getInt(4)==1; out.add(n); }
        cur.close(); return out;
    }
    public synchronized int unseenCount(){
        Cursor cur=getReadableDatabase().rawQuery("SELECT COUNT(*) FROM notifs WHERE seen=0",null);
        int c=cur.moveToFirst()?cur.getInt(0):0; cur.close(); return c;
    }
    public synchronized void markAllSeen(){
        getWritableDatabase().execSQL("UPDATE notifs SET seen=1");
    }
}
