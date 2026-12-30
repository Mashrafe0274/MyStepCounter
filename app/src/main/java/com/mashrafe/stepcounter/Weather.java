package com.mashrafe.stepcounter;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Weather via Open-Meteo (no API key). Last result is cached with its
 * time; offline shows the cached value + time, never fake data.
 * Only coordinates/city are sent to Open-Meteo for the forecast.
 *
 * Fetching is opt-in: nothing here runs on construction/class load, and
 * fetch() refuses to touch the network until the user has explicitly
 * enabled weather (the wx_enabled flag, set by setEnabled(true), by
 * choosing a city, or by tapping Location). Saved coordinates/city
 * alone NEVER enable weather. The UI must call fetch()/fetchIfStale()
 * only when the weather card/screen is opened or the user asks — never
 * from Application/Activity onCreate. setEnabled(false) is the off
 * toggle at the data layer: it cancels any in-flight fetch/location
 * request and blocks further fetching until re-enabled.
 */
public class Weather {
    public interface Callback{ void done(boolean ok,String error); }

    /** Cache is fresh enough for fetchIfStale() for this long. */
    public static final long STALE_MS=30*60_000L;
    /** Minimum gap between automatic (fetchIfStale) attempts, so a
     *  failing fetch is not retried on every screen render. */
    public static final long AUTO_RETRY_MS=5*60_000L;
    /** Coordinates farther than this from the stored city's coordinates
     *  mean the stored city name no longer describes the location. */
    private static final double CITY_MATCH_KM=10.0;

    // ---- opt-in state -------------------------------------------------
    // Generation guard: bumped whenever weather is switched OFF, so a
    // fetch/geocode/location request started before the toggle can no
    // longer write the cache or report success afterwards.
    private static long generation=0;

    /**
     * True only if the user explicitly enabled weather. Saved
     * coordinates or a saved city do NOT count: without the explicit
     * wx_enabled flag weather is off and nothing is fetched.
     */
    public static boolean isEnabled(Context ctx){
        return Prefs.sp(ctx).getBoolean("wx_enabled",false);
    }

    /**
     * Weather on/off toggle (data layer). ON: only records the flag —
     * fetching still happens only when the UI opens the weather
     * card/screen or the user asks (fetch/fetchIfStale/
     * fetchCurrentLocation). OFF: records the flag, cancels any
     * in-flight fetch and location request (their callbacks get
     * "weather_disabled" exactly once), and blocks all fetching until
     * re-enabled. Cached values/city/coordinates are kept so turning
     * it back on resumes where the user left off.
     */
    public static void setEnabled(Context ctx,boolean on){
        Prefs.sp(ctx).edit().putBoolean("wx_enabled",on).apply();
        if(on) return;
        List<Callback> cbs=new ArrayList<>();
        LocationRequest loc;
        synchronized(Weather.class){
            generation++;
            cbs.addAll(waiting); waiting.clear();
            cbs.addAll(pendingWaiting); pendingWaiting.clear();
            hasPending=false;
            loc=activeLocation; activeLocation=null;
        }
        if(loc!=null) loc.cancel("weather_disabled");
        for(Callback c:cbs) c.done(false,"weather_disabled");
    }

    private static String get(String url) throws Exception{
        HttpURLConnection con=(HttpURLConnection)new URL(url).openConnection();
        con.setConnectTimeout(10000); con.setReadTimeout(10000);
        con.setRequestProperty("User-Agent","MyStepCounter/1.0");
        try{
            if(con.getResponseCode()!=200) throw new Exception("HTTP "+con.getResponseCode());
            BufferedReader br=new BufferedReader(
                    new InputStreamReader(con.getInputStream(),"UTF-8"));
            StringBuilder sb=new StringBuilder(); String line;
            while((line=br.readLine())!=null) sb.append(line);
            br.close();
            return sb.toString();
        }finally{ con.disconnect(); }
    }

    // In-flight de-duplication: repeated fetch() calls (e.g. a screen
    // re-rendering every second) join the running request instead of
    // starting parallel ones. All joined callbacks are notified.
    private static boolean inFlight=false;
    private static long inFlightGen=-1;
    private static double inFlightLat,inFlightLon;
    private static final List<Callback> waiting=new ArrayList<>();
    // A fetch for different coordinates (user just changed city) must
    // not join the running request — it runs right after it instead,
    // so the new city's data/coords are never overwritten by the old.
    private static boolean hasPending=false;
    private static long pendingGen=-1;
    private static double pendingLat,pendingLon;
    private static String pendingPlace;
    private static final List<Callback> pendingWaiting=new ArrayList<>();
    private static long lastAutoAttemptAt=0;

    /**
     * Explicit fetch (user tapped Refresh/Location, or just chose a
     * city). No network at all if weather was never enabled.
     * Callback runs on a background thread.
     */
    public static void fetch(Context ctx,double lat,double lon,String place,Callback cb){
        final Context app=ctx.getApplicationContext();
        if(!isEnabled(app)){ if(cb!=null) cb.done(false,"weather_disabled"); return; }
        if((lat==0&&lon==0)||lat<-90||lat>90||lon<-180||lon>180){
            if(cb!=null) cb.done(false,"no_location"); return;
        }
        final long gen;
        synchronized(Weather.class){
            gen=generation;
            if(inFlight){
                // Join only a live (same-generation) request for the
                // same place; a request from before an off/on toggle
                // is stale, so queue behind it instead of joining it.
                if(inFlightGen==gen
                        &&Math.abs(lat-inFlightLat)<0.001
                        &&Math.abs(lon-inFlightLon)<0.001){
                    if(cb!=null) waiting.add(cb);
                }else{
                    hasPending=true; pendingGen=gen;
                    pendingLat=lat; pendingLon=lon;
                    pendingPlace=place;
                    if(cb!=null) pendingWaiting.add(cb);
                }
                return;
            }
            inFlight=true; inFlightGen=gen; inFlightLat=lat; inFlightLon=lon;
            if(cb!=null) waiting.add(cb);
        }
        new Thread(()->{
            boolean ok=false; String error=null;
            try{
                String url="https://api.open-meteo.com/v1/forecast?latitude="
                        +String.format(Locale.US,"%.6f",lat)
                        +"&longitude="+String.format(Locale.US,"%.6f",lon)
                        +"&current=temperature_2m,weather_code"
                        // 2 days so the current-hour match still works
                        // if location-local midnight rolls over between
                        // the request and the response.
                        +"&hourly=precipitation_probability&forecast_days=2&timezone=auto";
                JSONObject o=new JSONObject(get(url));
                JSONObject cur=o.getJSONObject("current");
                double temp=cur.getDouble("temperature_2m");
                int code=cur.getInt("weather_code");
                int rain=rainChanceNow(o,cur);
                String resolvedPlace=resolvePlace(app,lat,lon,place);
                android.content.SharedPreferences.Editor ed=Prefs.sp(app).edit()
                        .putFloat("wx_temp",(float)temp)
                        .putInt("wx_code",code)
                        .putInt("wx_rain",rain)
                        .putString("wx_place",resolvedPlace)
                        .putFloat("wx_lat",(float)lat)
                        .putFloat("wx_lon",(float)lon)
                        .putLong("wx_time",System.currentTimeMillis());
                if(o.has("utc_offset_seconds"))
                    ed.putInt("wx_utc_offset",o.optInt("utc_offset_seconds"));
                if(o.has("timezone"))
                    ed.putString("wx_timezone",o.optString("timezone",""));
                // Write only if weather was not switched off while
                // this fetch was running (setEnabled(false) already
                // notified the waiting callbacks in that case).
                synchronized(Weather.class){
                    if(gen==generation&&isEnabled(app)){
                        ed.apply(); ok=true;
                    }else{
                        error="weather_disabled";
                    }
                }
            }catch(Exception e){ error=e.getMessage(); }
            List<Callback> cbs;
            boolean runPending; double pLat=0,pLon=0; String pPlace=null;
            List<Callback> pCbs=new ArrayList<>();
            synchronized(Weather.class){
                inFlight=false; inFlightGen=-1;
                cbs=new ArrayList<>(waiting);
                waiting.clear();
                runPending=hasPending&&pendingGen==generation
                        &&isEnabled(app);
                if(hasPending&&!runPending){
                    // Queued before an off toggle: report, don't fetch.
                    pCbs.addAll(pendingWaiting); pendingWaiting.clear();
                }
                hasPending=false;
                if(runPending){
                    pLat=pendingLat; pLon=pendingLon; pPlace=pendingPlace;
                    pCbs.addAll(pendingWaiting); pendingWaiting.clear();
                }
            }
            for(Callback c:cbs) c.done(ok,error);
            if(!runPending){
                for(Callback c:pCbs) c.done(false,"weather_disabled");
            }
            if(runPending){
                final List<Callback> pc=pCbs;
                fetch(app,pLat,pLon,pPlace,(ok2,err2)->{
                    for(Callback c:pc) c.done(ok2,err2);
                });
            }
        }).start();
    }

    /**
     * Automatic fetch for when the weather card/screen is opened.
     * Starts a fetch only if weather is enabled, the cached value is
     * older than STALE_MS, and the last automatic attempt was at least
     * AUTO_RETRY_MS ago. Returns true if a fetch was started; the
     * callback is invoked only in that case (never when skipped, so
     * calling this from a render path cannot loop). Call it once when
     * the weather UI becomes visible, not on every render tick.
     */
    public static boolean fetchIfStale(Context ctx,double lat,double lon,
                                       String place,Callback cb){
        if(!isEnabled(ctx)) return false;
        if((lat==0&&lon==0)||lat<-90||lat>90||lon<-180||lon>180)
            return false; // no place chosen yet: nothing to fetch
        long now=System.currentTimeMillis();
        long cachedAt=Prefs.sp(ctx).getLong("wx_time",0);
        synchronized(Weather.class){
            if(inFlight&&inFlightGen==generation) return false;
            if(cachedAt>0&&now-cachedAt<STALE_MS) return false;
            if(now-lastAutoAttemptAt<AUTO_RETRY_MS) return false;
            lastAutoAttemptAt=now;
        }
        fetch(ctx,lat,lon,place,cb);
        return true;
    }

    /**
     * Rain probability (%) for the current hour AT THE WEATHER
     * LOCATION, not the phone's hour. With timezone=auto Open-Meteo
     * returns hourly times in the location's local time, so the entry
     * matching current.time's hour is the right one even when the
     * phone is in another timezone (or the user picked a far city).
     * Falls back to computing the location hour from utc_offset_seconds.
     * Returns -1 when unknown.
     */
    private static int rainChanceNow(JSONObject o,JSONObject cur){
        try{
            JSONObject hourly=o.getJSONObject("hourly");
            JSONArray probs=hourly.getJSONArray("precipitation_probability");
            JSONArray times=hourly.optJSONArray("time");
            String curTime=cur.optString("time","");
            if(times!=null&&curTime.length()>=13){
                String curHour=curTime.substring(0,13); // yyyy-MM-ddTHH
                for(int i=0;i<times.length()&&i<probs.length();i++){
                    String t=times.optString(i,"");
                    if(t.length()>=13&&t.substring(0,13).equals(curHour))
                        return probs.isNull(i)?-1:probs.getInt(i);
                }
            }
            if(o.has("utc_offset_seconds")){
                long localSec=System.currentTimeMillis()/1000L
                        +o.getInt("utc_offset_seconds");
                int hour=(int)((localSec/3600)%24);
                if(hour<0) hour+=24;
                // hourly[0] is location-local midnight today.
                if(hour<probs.length()&&!probs.isNull(hour))
                    return probs.getInt(hour);
            }
        }catch(Exception ignored){}
        return -1;
    }

    /**
     * The place name to show for these coordinates. The caller passes
     * the stored city, but GPS may have moved wx_lat/wx_lon far away
     * from that city since — then the stored name is stale and must
     * not be shown. In that case reverse-geocode the coordinates and
     * update the stored city to the new name; if that fails, show no
     * place rather than the wrong city.
     */
    private static String resolvePlace(Context ctx,double lat,double lon,String place){
        android.content.SharedPreferences sp=Prefs.sp(ctx);
        String storedCity=sp.getString("wx_city","");
        float cityLat=sp.getFloat("wx_city_lat",0), cityLon=sp.getFloat("wx_city_lon",0);
        boolean cityCoordsKnown=!(cityLat==0&&cityLon==0);
        boolean placeIsStoredCity=place!=null&&!place.isEmpty()
                &&place.equals(storedCity);
        if(place!=null&&!place.isEmpty()&&!placeIsStoredCity)
            return place; // caller gave an explicit label for these coords
        if(placeIsStoredCity&&cityCoordsKnown
                &&distanceKm(lat,lon,cityLat,cityLon)<=CITY_MATCH_KM)
            return place; // stored city really is where we are
        // No place, a stale stored city, or a legacy install whose
        // stored city has no coordinates to check against: look the
        // coordinates up instead of trusting the old name.
        String name=reverseGeocode(ctx,lat,lon);
        if(name!=null&&!name.isEmpty()){
            sp.edit().putString("wx_city",name)
                    .putFloat("wx_city_lat",(float)lat)
                    .putFloat("wx_city_lon",(float)lon).apply();
            return name;
        }
        if(placeIsStoredCity&&!cityCoordsKnown)
            return place; // cannot prove it stale; keep, retry next fetch
        return ""; // known-stale city and lookup failed: show nothing
    }

    private static String reverseGeocode(Context ctx,double lat,double lon){
        try{
            if(!Geocoder.isPresent()) return null;
            List<Address> list=new Geocoder(ctx,Locale.ENGLISH)
                    .getFromLocation(lat,lon,1);
            if(list==null||list.isEmpty()) return null;
            Address a=list.get(0);
            String name=a.getLocality();
            if(name==null||name.isEmpty()) name=a.getSubAdminArea();
            if(name==null||name.isEmpty()) name=a.getAdminArea();
            return name;
        }catch(Exception e){ return null; }
    }

    private static double distanceKm(double lat1,double lon1,double lat2,double lon2){
        double dLat=Math.toRadians(lat2-lat1), dLon=Math.toRadians(lon2-lon1);
        double a=Math.sin(dLat/2)*Math.sin(dLat/2)
                +Math.cos(Math.toRadians(lat1))*Math.cos(Math.toRadians(lat2))
                *Math.sin(dLon/2)*Math.sin(dLon/2);
        return 6371.0*2*Math.atan2(Math.sqrt(a),Math.sqrt(1-a));
    }

    // ---- device location ----------------------------------------------
    /** Result of {@link #obtainLocation(Context,LocationCallback)}. */
    public interface LocationCallback{
        void done(boolean ok,double lat,double lon,boolean approximate,
                  String error);
    }

    /** True if either precise or approximate location is granted. */
    public static boolean hasLocationPermission(Context ctx){
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    ==PackageManager.PERMISSION_GRANTED
                ||ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    ==PackageManager.PERMISSION_GRANTED;
    }

    /** True if only approximate (coarse) location was granted. */
    public static boolean isApproximateOnly(Context ctx){
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    !=PackageManager.PERMISSION_GRANTED
                &&ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    ==PackageManager.PERMISSION_GRANTED;
    }

    private static final long LOCATION_FRESH_MS=15*60_000L;
    private static final long LOCATION_FALLBACK_MS=6*3600_000L;
    private static final long LOCATION_TIMEOUT_MS=15_000L;
    private static LocationRequest activeLocation=null;

    /** One in-flight one-shot location request; callback exactly once. */
    private static class LocationRequest implements LocationListener{
        final Context app;
        final LocationManager lm;
        final LocationCallback cb;
        final boolean approximate;
        final Handler handler=new Handler(Looper.getMainLooper());
        final java.util.concurrent.atomic.AtomicBoolean done=
                new java.util.concurrent.atomic.AtomicBoolean(false);
        Location fallback=null; // best last-known, used on timeout

        LocationRequest(Context app,LocationManager lm,
                        LocationCallback cb,boolean approximate){
            this.app=app; this.lm=lm; this.cb=cb;
            this.approximate=approximate;
        }
        void finish(boolean ok,double lat,double lon,String error){
            if(!done.compareAndSet(false,true)) return;
            handler.removeCallbacksAndMessages(null);
            try{ lm.removeUpdates(this); }catch(Exception ignored){}
            synchronized(Weather.class){
                if(activeLocation==this) activeLocation=null;
            }
            if(cb!=null) cb.done(ok,lat,lon,approximate,error);
        }
        void cancel(String error){ finish(false,0,0,error); }
        @Override public void onLocationChanged(Location loc){
            if(loc!=null) finish(true,loc.getLatitude(),loc.getLongitude(),null);
        }
        @Override public void onStatusChanged(String p,int s,Bundle b){}
        @Override public void onProviderEnabled(String p){}
        @Override public void onProviderDisabled(String p){}
    }

    /**
     * Actually obtain the device location. Call ONLY with location
     * permission already granted (precise or approximate — both are
     * handled: approximate uses network/passive providers, never GPS,
     * which would throw with coarse-only permission). A fresh
     * last-known fix (under 15 minutes) is used at once; otherwise a
     * one-shot update is requested from every usable provider and the
     * first fix wins, with a 15-second timeout falling back to a
     * recent last-known fix. Callback exactly once: on the main
     * thread, or synchronously on the calling thread for a fresh
     * last-known fix / immediate error. Errors: "no_permission",
     * "location_off" (device
     * location switched off), "location_unavailable".
     * This only locates; it does not enable weather or fetch.
     */
    public static void obtainLocation(Context ctx,LocationCallback cb){
        final Context app=ctx.getApplicationContext();
        if(!hasLocationPermission(app)){
            if(cb!=null) cb.done(false,0,0,false,"no_permission");
            return;
        }
        boolean fine=app.checkSelfPermission(
                Manifest.permission.ACCESS_FINE_LOCATION)
                ==PackageManager.PERMISSION_GRANTED;
        LocationManager lm=(LocationManager)
                app.getSystemService(Context.LOCATION_SERVICE);
        if(lm==null){
            if(cb!=null) cb.done(false,0,0,!fine,"location_unavailable");
            return;
        }
        // GPS needs precise permission; network/passive work with
        // approximate too, which is plenty for weather.
        String[] providers=fine
                ?new String[]{LocationManager.GPS_PROVIDER,
                        LocationManager.NETWORK_PROVIDER,
                        LocationManager.PASSIVE_PROVIDER}
                :new String[]{LocationManager.NETWORK_PROVIDER,
                        LocationManager.PASSIVE_PROVIDER};
        long now=System.currentTimeMillis();
        Location best=null;
        for(String p:providers){
            try{
                Location loc=lm.getLastKnownLocation(p);
                if(loc!=null&&(best==null||loc.getTime()>best.getTime()))
                    best=loc;
            }catch(Exception ignored){} // provider absent / no access
        }
        if(best!=null&&now-best.getTime()<=LOCATION_FRESH_MS){
            if(cb!=null) cb.done(true,best.getLatitude(),
                    best.getLongitude(),!fine,null);
            return;
        }
        final LocationRequest req=new LocationRequest(app,lm,cb,!fine);
        if(best!=null&&now-best.getTime()<=LOCATION_FALLBACK_MS)
            req.fallback=best;
        boolean anyProvider=false;
        for(String p:providers){
            try{
                if(!lm.isProviderEnabled(p)) continue;
                lm.requestLocationUpdates(p,0,0,req,Looper.getMainLooper());
                anyProvider=true;
            }catch(Exception ignored){}
        }
        if(!anyProvider){
            if(req.fallback!=null){
                if(cb!=null) cb.done(true,req.fallback.getLatitude(),
                        req.fallback.getLongitude(),!fine,null);
            }else if(cb!=null){
                cb.done(false,0,0,!fine,"location_off");
            }
            return;
        }
        LocationRequest previous;
        synchronized(Weather.class){
            previous=activeLocation; activeLocation=req;
        }
        if(previous!=null) previous.cancel("superseded");
        req.handler.postDelayed(()->{
            if(req.fallback!=null)
                req.finish(true,req.fallback.getLatitude(),
                        req.fallback.getLongitude(),null);
            else
                req.finish(false,0,0,"location_unavailable");
        },LOCATION_TIMEOUT_MS);
    }

    /**
     * Location-button action: obtain the device location (permission
     * must already be granted, precise or approximate), store it, and
     * fetch weather for it. This explicit user action enables weather.
     * The stored city name is NOT trusted for the new coordinates —
     * fetch() reverse-geocodes or clears it if it no longer matches.
     * Callback exactly once; thread varies (main for permission/
     * location errors, background for the fetch) — post to a Handler
     * before touching UI. Errors as in obtainLocation, plus fetch
     * errors and "weather_disabled" if switched off mid-request.
     */
    public static void fetchCurrentLocation(Context ctx,final Callback cb){
        final Context app=ctx.getApplicationContext();
        if(!hasLocationPermission(app)){
            if(cb!=null) cb.done(false,"no_permission");
            return;
        }
        setEnabled(app,true);
        obtainLocation(app,(ok,lat,lon,approximate,error)->{
            if(!ok){ if(cb!=null) cb.done(false,error); return; }
            if(!isEnabled(app)){ // toggled off while locating
                if(cb!=null) cb.done(false,"weather_disabled");
                return;
            }
            Prefs.sp(app).edit()
                    .putFloat("wx_lat",(float)lat)
                    .putFloat("wx_lon",(float)lon)
                    .putBoolean("wx_location_approx",approximate)
                    .putLong("wx_location_time",System.currentTimeMillis())
                    .apply();
            fetch(app,lat,lon,"",cb);
        });
    }

    /** User explicitly typed a city: this enables weather. */
    public static void geocodeCity(Context ctx,String city,Callback cb){
        final Context app=ctx.getApplicationContext();
        final String query=city==null?"":city.trim();
        if(query.isEmpty()){ if(cb!=null) cb.done(false,"not_found"); return; }
        final long gen;
        synchronized(Weather.class){ gen=generation; }
        new Thread(()->{
            try{
                String url="https://geocoding-api.open-meteo.com/v1/search?name="
                        +URLEncoder.encode(query,"UTF-8")+"&count=1&language=en&format=json";
                JSONObject o=new JSONObject(get(url));
                JSONArray results=o.optJSONArray("results");
                if(results==null||results.length()==0){
                    if(cb!=null) cb.done(false,"not_found"); return;
                }
                JSONObject r=results.getJSONObject(0);
                double lat=r.getDouble("latitude"), lon=r.getDouble("longitude");
                String name=r.optString("name",query);
                synchronized(Weather.class){
                    if(gen!=generation){
                        // Switched off while looking the city up:
                        // the off toggle wins, do not re-enable.
                        if(cb!=null) cb.done(false,"weather_disabled");
                        return;
                    }
                }
                Prefs.sp(app).edit()
                        .putBoolean("wx_enabled",true)
                        .putFloat("wx_lat",(float)lat).putFloat("wx_lon",(float)lon)
                        .putFloat("wx_city_lat",(float)lat)
                        .putFloat("wx_city_lon",(float)lon)
                        .putString("wx_city",name).apply();
                fetch(app,lat,lon,name,cb);
            }catch(Exception e){ if(cb!=null) cb.done(false,e.getMessage()); }
        }).start();
    }

    // Condition text uses only long-supported single-codepoint emoji
    // (no variation selectors, no newer weather glyphs): multi-part
    // emoji sequences rendered as a broken box on some phones/fonts.
    public static String conditionBn(int code){
        if(code==0) return "☀ পরিষ্কার আকাশ";
        if(code==1||code==2) return "⛅ হালকা মেঘ";
        if(code==3) return "☁ মেঘলা";
        if(code==45||code==48) return "🌁 কুয়াশা";
        if(code>=51&&code<=57) return "💧 গুঁড়ি গুঁড়ি বৃষ্টি";
        if(code>=61&&code<=67) return "☔ বৃষ্টি";
        if(code>=71&&code<=77) return "❄ তুষার";
        if(code>=80&&code<=82) return "☔ ভারী বৃষ্টি";
        if(code==85||code==86) return "❄ তুষারঝড়";
        if(code>=95) return "⚡ বজ্রঝড়";
        return "আবহাওয়া";
    }
    public static String conditionEn(int code){
        if(code==0) return "☀ Clear sky";
        if(code==1||code==2) return "⛅ Partly cloudy";
        if(code==3) return "☁ Overcast";
        if(code==45||code==48) return "🌁 Fog";
        if(code>=51&&code<=57) return "💧 Drizzle";
        if(code>=61&&code<=67) return "☔ Rain";
        if(code>=71&&code<=77) return "❄ Snow";
        if(code>=80&&code<=82) return "☔ Heavy rain";
        if(code==85||code==86) return "❄ Snow showers";
        if(code>=95) return "⚡ Thunderstorm";
        return "Weather";
    }
}
