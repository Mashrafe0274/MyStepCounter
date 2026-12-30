package com.mashrafe.stepcounter;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {
    public static SharedPreferences sp(Context c){
        return c.getSharedPreferences("settings",Context.MODE_PRIVATE);
    }
    public static boolean bn(Context c){ return !"en".equals(sp(c).getString("lang","bn")); }
    public static boolean dark(Context c){ return sp(c).getBoolean("dark",true); }
    public static float textScale(Context c){
        String t=sp(c).getString("textsize","normal");
        return "small".equals(t)?0.88f:("large".equals(t)?1.16f:("xlarge".equals(t)?1.30f:1.0f));
    }
    public static int goal(Context c){ return sp(c).getInt("goal",10000); }
    public static float heightCm(Context c){ return sp(c).getFloat("height",168f); }
    public static float weightKg(Context c){ return sp(c).getFloat("weight",65f); }
    public static String name(Context c){ return sp(c).getString("name","Mashrafe"); }
    public static boolean paused(Context c){ return sp(c).getBoolean("paused",false); }
    public static boolean liveNotif(Context c){ return sp(c).getBoolean("livenotif",true); }
    /** stride in metres from height (walking stride ~0.414*height) */
    public static double strideM(Context c){ return heightCm(c)/100.0*0.414; }
    public static double distanceKm(Context c,int steps){ return steps*strideM(c)/1000.0; }
    public static boolean mile(Context c){ return "mile".equals(sp(c).getString("distunit","km")); }
    public static double distanceM(Context c,long steps){ return steps*strideM(c); }
    /** User rule: Km mode -> below 1000 m show meters ("45 m","800 m"),
        at/above 1 km show km with decimals ("1.25 km").
        Mile mode -> below 0.1 mile show meters, else miles with decimals. */
    public static String formatDistanceM(Context c,double meters){
        if(mile(c)){
            double miles=meters/1609.344;
            if(miles<0.1) return Math.round(meters)+" m";
            return String.format(java.util.Locale.US,"%.2f mile",miles);
        }
        if(meters<1000) return Math.round(meters)+" m";
        return String.format(java.util.Locale.US,"%.2f km",meters/1000.0);
    }
    public static String formatDistance(Context c,long steps){
        return formatDistanceM(c,distanceM(c,steps));
    }
    /** kcal approx: 0.75 kcal per kg per km walking */
    public static double calories(Context c,int steps){ return distanceKm(c,steps)*weightKg(c)*0.75; }
}
