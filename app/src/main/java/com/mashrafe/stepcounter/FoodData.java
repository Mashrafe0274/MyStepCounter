package com.mashrafe.stepcounter;

/**
 * Bangladeshi food database for the dedicated Food List page
 * (user request 2026-12-30): vegetables, fruits, fish, meat, dal,
 * rice/roti, snacks, sweets and drinks people in Bangladesh eat.
 * Row: {category, nameBn, nameEn, scientificName, servingBn, servingEn,
 *       kcalPerServing, kcalPer100g, proteinG, carbsG, fatG}
 * Macros are per serving. Empty string = not reliably known, shown as —.
 * Values are typical/approximate from standard nutrition references
 * (Bangladesh Food Composition Table, INFS University of Dhaka, for
 * natural foods; USDA FoodData Central and common South-Asian food
 * tables otherwise); home cooking varies, and the details page shows
 * that source at the bottom. Nothing invented: unknown values empty.
 * Scientific name is the species for natural foods; for prepared
 * dishes it is the main ingredient's species, or empty.
 */
public class FoodData {
    // {key, emoji, nameBn, nameEn}
    static final String[][] CATS={
        {"grain","🍚","ভাত-রুটি ও শস্য","Rice, Roti & Grains"},
        {"dal","🫘","ডাল ও বাদাম","Dal, Lentils & Nuts"},
        {"veg","🥬","শাক-সবজি","Vegetables & Greens"},
        {"fruit","🥭","ফলমূল","Fruits"},
        {"fish","🐟","মাছ ও সামুদ্রিক","Fish & Seafood"},
        {"meat","🍗","মাংস ও ডিম","Meat & Eggs"},
        {"dairy","🥛","দুধ ও দুগ্ধজাত","Milk & Dairy"},
        {"snack","🥟","স্ন্যাকস ও ভাজাপোড়া","Snacks & Fried Food"},
        {"sweet","🍬","মিষ্টি ও বেকারি","Sweets & Bakery"},
        {"drink","🥤","পানীয়","Drinks"},
    };
    static String catEmoji(String key){
        for(String[] c:CATS) if(c[0].equals(key)) return c[1];
        return "🍽️";
    }
    static String catName(MainActivity a,String key){
        for(String[] c:CATS) if(c[0].equals(key)) return a.bn()?c[2]:c[3];
        return key;
    }

    static final String[][] ITEMS=join(FoodRows1.ROWS,FoodRows2.ROWS,FoodRows3.ROWS,FoodRows4.ROWS,FoodRows5.ROWS,FoodRows6.ROWS,FoodRows7.ROWS);
    private static String[][] join(String[][]... parts){
        int n=0; for(String[][] a:parts) n+=a.length;
        String[][] r=new String[n][]; int i=0;
        for(String[][] a:parts) for(String[] row:a) r[i++]=row;
        return r;
    }

    static String[] byBn(String bn){
        for(String[] f:ITEMS) if(f[1].equals(bn)) return f;
        return null;
    }
}
