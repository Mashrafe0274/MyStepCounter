package com.mashrafe.stepcounter;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Dedicated Food List page (user request 2026-12-30): all Bangladeshi
 * foods in serial order as a compact grid of small cards (thumbnail
 * emoji tile, name, calories), category filter chips, and a special
 * search on this page only — Bangla, English or scientific name.
 * Tap a card for the full details page.
 */
public class FoodList {

    // Thumbnail emoji per food (user request 2026-12-30: picture must
    // match the food; no AI images). Category-first matching avoids
    // substring traps (চানাচুর is not tea, পানিফল is not water).
    // Where no accurate emoji exists, a category-correct neutral tile
    // is used rather than a wrong food picture.
    static boolean has(String bn,String... keys){
        for(String k:keys) if(bn.contains(k)) return true;
        return false;
    }
    static String foodEmoji(String[] f){
        String bn=f[1], cat=f[0];
        switch(cat){
        case "fish":
            if(has(bn,"চিংড়ি")) return "🦐";
            if(has(bn,"কাঁকড়া")) return "🦀";
            if(has(bn,"স্কুইড","কাটলফিশ","কালামারি")) return "🦑";
            if(has(bn,"ঝিনুক","শুক্তি")) return "🦪";
            if(has(bn,"শামুক","গুগলি")) return "🐚";
            if(has(bn,"হাঙর")) return "🦈";
            if(has(bn,"ডিম")) return "🥚";
            return "🐟";
        case "meat":
            if(has(bn,"ডিম","পোচ","অমলেট","কুসুম")) return "🥚";
            if(has(bn,"কাবাব","শিক","শাশলিক")) return "🍢";
            if(has(bn,"সসেজ")) return "🌭";
            if(has(bn,"হাঁস")) return "🦆";
            if(has(bn,"মুরগি","চিকেন","কক","লেয়ার","ফাউমি","আসিল","টার্কি",
                    "কবুতর","কোয়েল","খরগোশ","উইংস","ললিপপ","টিক্কা",
                    "তন্দুরি","রোস্ট","গ্রিল")) return "🍗";
            return "🥩";
        case "fruit":
            if(has(bn,"আমড়া","আমলকী")) return "🫒";
            if(has(bn,"আম")) return "🥭";
            if(has(bn,"কলা")) return "🍌";
            if(has(bn,"আপেল কুল","বাউ কুল","নারকেলি কুল","বরই","কুল"))
                return "🫒";
            if(has(bn,"আপেল")) return "🍎";
            if(has(bn,"কমলা","মাল্টা","মৌসুম্বি","কিন্নু","ম্যান্ডারিন",
                    "গ্রেপফ্রুট")) return "🍊";
            if(has(bn,"লেবু","সাতকরা","কুমকোয়াট")) return "🍋";
            if(has(bn,"আনারস")) return "🍍";
            if(has(bn,"তরমুজ","বাঙ্গি","হানিডিউ","ক্যান্টালুপ","শাম্মাম",
                    "ফুটি")) return "🍉";
            if(has(bn,"আঙুর","কিশমিশ","মুনাক্কা")) return "🍇";
            if(has(bn,"স্ট্রবেরি")) return "🍓";
            if(has(bn,"ব্লুবেরি")) return "🫐";
            if(has(bn,"চেরি")) return "🍒";
            if(has(bn,"পিচ","নেকটারিন","আলুবোখারা","প্লাম")) return "🍑";
            if(has(bn,"নাশপাতি","বাবুগোশা")) return "🍐";
            if(has(bn,"নারকেল","ডাব")) return "🥥";
            if(has(bn,"কিউই")) return "🥝";
            if(has(bn,"অ্যাভোকাডো")) return "🥑";
            if(has(bn,"পেঁপে")) return "🍈";
            if(has(bn,"কাঁঠাল")) return "🍈";
            if(has(bn,"খেজুর")) return "🌴";
            if(has(bn,"লিচু","রাম্বুটান","লটকন","আঁশফল")) return "🍒";
            if(has(bn,"ড্রাগন")) return "🐉";
            if(has(bn,"জলপাই","জয়তুন")) return "🫒";
            return "🍎";
        case "veg":
            if(has(bn,"ভর্তা","চাটনি","কাসুন্দি")) return "🥣";
            if(has(bn,"তরকারি","ঝোল","চচ্চড়ি","লাবড়া","শুক্তো","ডালনা"))
                return "🍲";
            if(has(bn,"শাক","পাতা","থানকুনি","হেলেঞ্চা","গিমা","বথুয়া",
                    "নটে","কলমি","পুঁই","লতি","মোচা","থোড়","শাপলা",
                    "শালুক","ঢেঁকি","ব্রাহ্মী","কুলেখাড়া","শুষনি","মালঞ্চ",
                    "আমরুল","গাঁদাল","তুলসী","পুদিনা","ধনে")) return "🥬";
            if(has(bn,"আলু","ওল","কচু","শিমুল আলু","আরারুট")) return "🥔";
            if(has(bn,"বেগুন")) return "🍆";
            if(has(bn,"টমেটো")) return "🍅";
            if(has(bn,"গাজর")) return "🥕";
            if(has(bn,"ভুট্টা","বেবি কর্ন")) return "🌽";
            if(has(bn,"ক্যাপসিকাম")) return "🫑";
            if(has(bn,"মরিচ","চুই","হলুদ","জিরা","কালোজিরা","মৌরি",
                    "মেথি দানা","সরিষা","পোস্ত","রাঁধুনি","জোয়ান",
                    "পাঁচফোড়ন","গরম মসলা","এলাচ","দারুচিনি","লবঙ্গ",
                    "জায়ফল","জয়ত্রী","গোলমরিচ","হিং","সুপারি","তেজপাতা"))
                return "🌶️";
            if(has(bn,"শসা","ক্ষীরা","ঝিঙা","চিচিঙ্গা","ধুন্দুল","পটল",
                    "কাঁকরোল","উচ্ছে","করলা","ঢেঁড়স")) return "🥒";
            if(has(bn,"ফুলকপি","বাঁধাকপি","ব্রকলি")) return "🥦";
            if(has(bn,"মাশরুম")) return "🍄";
            if(has(bn,"পেঁয়াজ")) return "🧅";
            if(has(bn,"রসুন")) return "🧄";
            if(has(bn,"আদা")) return "🫚";
            if(has(bn,"মটর","সিম","বরবটি","ছোলা","এডামামে","বিচি"))
                return "🫛";
            if(has(bn,"কুমড়া","লাউ","চালকুমড়া","স্কোয়াশ","জুকিনি"))
                return "🎃";
            if(has(bn,"সাতকরা","লেবু")) return "🍋";
            if(has(bn,"টোফু","সয়া")) return "🧈";
            if(has(bn,"ভাজি","ভাজা")) return "🍳";
            return "🥬";
        case "grain":
            if(has(bn,"নুডলস","রামেন","চাউমিন","উদোন","সোবা")) return "🍜";
            if(has(bn,"পাস্তা","স্প্যাগেটি","ম্যাকারনি","পেনে","ফুসিলি",
                    "লাজানিয়া","ফেটুচিনি")) return "🍝";
            if(has(bn,"ক্রোয়াসাঁ")) return "🥐";
            if(has(bn,"পাউরুটি","ব্রেড","বান","বাগেল","মাফিন","টোস্ট"))
                return "🍞";
            if(has(bn,"রুটি","পরোটা","লুচি","নান","বাকরখানি","পিটা",
                    "টরটিলা","শিরমাল","তাফতান")) return "🫓";
            if(has(bn,"ওটস","ওটমিল","কর্নফ্লেক্স","মিউসলি","গ্রানোলা",
                    "সুজি","ডালিয়া","সাবুদানা","সাগু","উপমা","হালুয়া"))
                return "🥣";
            if(has(bn,"ভুট্টা","সুইট কর্ন")) return "🌽";
            if(has(bn,"আটা","ময়দা","গুঁড়া")) return "🌾";
            return "🍚";
        case "dal":
            if(has(bn,"আখরোট","হ্যাজেল","পেকান","চেস্টনাট","চিলগোজা"))
                return "🌰";
            if(has(bn,"বাদাম","পেস্তা","মাখনা","বীজ","তিল","চিয়া","তিসি"))
                return "🥜";
            if(has(bn,"টোফু","সয়া")) return "🧈";
            if(has(bn,"বেসন","ছাতু","বড়ি")) return "🥣";
            return "🫘";
        case "dairy":
            if(has(bn,"আইসক্রিম","কুলফি")) return "🍦";
            if(has(bn,"পুডিং","কাস্টার্ড","রাবড়ি")) return "🍮";
            if(has(bn,"পনির","চিজ")) return "🧀";
            if(has(bn,"মাখন","বাটার","ঘি","ক্রিম","মালাই","সর"))
                return "🧈";
            if(has(bn,"দই")) return "🥣";
            return "🥛";
        case "snack":
            if(has(bn,"বার্গার")) return "🍔";
            if(has(bn,"পিৎজা")) return "🍕";
            if(has(bn,"স্যান্ডউইচ")) return "🥪";
            if(has(bn,"হট ডগ","সসেজ")) return "🌭";
            if(has(bn,"টাকোস")) return "🌮";
            if(has(bn,"বুরিটো","রোল","শর্মা","কেসাডিলা")) return "🌯";
            if(has(bn,"মোমো","ডিম সাম","ওনটন","সিঙ্গাড়া","সমুচা","পুরি",
                    "প্যাটিস")) return "🥟";
            if(has(bn,"সুশি")) return "🍣";
            if(has(bn,"ফ্রাই","ওয়েজেস","হ্যাশ","চিপস")) return "🍟";
            if(has(bn,"পপকর্ন")) return "🍿";
            if(has(bn,"কাবাব","শিক")) return "🍢";
            if(has(bn,"স্যুপ","হালিম","নেহারি")) return "🍲";
            if(has(bn,"চটপটি","ঘুগনি","ছোলা","ডাবলি","দম","ফুচকা",
                    "পানি পুরি","ভেলপুরি","সেভ পুরি","ঝালমুড়ি"))
                return "🥣";
            if(has(bn,"উইংস","স্ট্রিপস","ফ্রাইড চিকেন","পপকর্ন চিকেন"))
                return "🍗";
            if(has(bn,"স্টেক","মিটবল","কালাভুনা","মেজবানি","চুইঝাল",
                    "সাতকরা দিয়ে")) return "🥩";
            if(has(bn,"বাদাম")) return "🥜";
            if(has(bn,"চপ","কাটলেট","বড়া","পাকোড়া","বেগুনি","পেঁয়াজু",
                    "টিক্কি","ফালাফেল","বল","নিমকি","চানাচুর","পাপড়",
                    "ঝুরি","নাচোস","বিস্কুট","ক্র্যাকার","রিংস","ক্যালামারি"))
                return "🧆";
            return "🥟";
        case "sweet":
            if(has(bn,"পিঠা","পুলি","নকশি","মালপোয়া","পাকন","ঝিনুক",
                    "বিবিখানা","চুসি","চাকলি","আন্দোসা","ফুলঝুরি",
                    "পাটিসাপটা","নাড়ু","মোয়া","খাজা","ম্যারা","পোয়া",
                    "কুলি","গোকুল","সাজের","খোলাজালি","বড়া"))
                return "🍡";
            if(has(bn,"ক্রোয়াসাঁ")) return "🥐";
            if(has(bn,"প্যানকেক")) return "🥞";
            if(has(bn,"ওয়াফল")) return "🧇";
            if(has(bn,"কেক","পেস্ট্রি","চিজকেক","ড্যানিশ","রোল")) return "🍰";
            if(has(bn,"মাফিন","কাপকেক")) return "🧁";
            if(has(bn,"ডোনাট","জিলাপি")) return "🍩";
            if(has(bn,"বিস্কুট","কুকিজ")) return "🍪";
            if(has(bn,"চকলেট","ব্রাউনি")) return "🍫";
            if(has(bn,"আইসক্রিম","কুলফি")) return "🍦";
            if(has(bn,"হালুয়া","পায়েস","ফিরনি","সেমাই","পুডিং","রাবড়ি",
                    "মধুভাত")) return "🍮";
            if(has(bn,"মধু","গুড়","চিনি")) return "🍯";
            return "🍬";
        case "drink":
            if(has(bn,"চা")) return "🍵";
            if(has(bn,"কফি","এসপ্রেসো","আমেরিকানো","লাটে","ক্যাপুচিনো",
                    "মোচা","হট চকলেট")) return "☕";
            if(has(bn,"ডাবের পানি","নারকেল")) return "🥥";
            if(has(bn,"পানি")) return "💧";
            if(has(bn,"সফট","কোলা","সোডা","এনার্জি","স্পোর্টস"))
                return "🥤";
            if(has(bn,"মিল্কশেক","স্মুদি","লাচ্ছি","ঘোল","বোরহানি"))
                return "🧋";
            if(has(bn,"দুধ")) return "🥛";
            return "🧃";
        default:
            return FoodData.catEmoji(cat);
        }
    }


    static void screenFoodList(MainActivity a,LinearLayout root){
        LinearLayout c=a.card(root);
        HealthFeatures.sectionTitle(a,c,a.t("🍽️ খাবারের তালিকা","🍽️ Food List"));
        c.addView(a.tv(a.t("বাংলাদেশের সব খাবার এক জায়গায় — শাক-সবজি, ফলমূল, মাছ, মাংস, স্ন্যাকস, পানীয়, জাত-প্রজাতিসহ। খাবারে চাপ দিলে পুরো বিবরণ দেখা যাবে।",
            "All Bangladeshi foods in one place — vegetables, fruits, fish, meat, snacks, drinks, with varieties. Tap a food for full details."),
            12.5f,false,a.MUTED));
        a.gap(c,8);
        EditText search=new EditText(a);
        search.setHint(a.t("🔍 খাবার খুঁজুন — প্রথম ২-৩ অক্ষর লিখলেই মিল থাকা খাবার দেখাবে",
            "🔍 Search — type the first 2-3 letters to see matching foods"));
        search.setTextColor(a.TEXT); search.setHintTextColor(a.MUTED);
        search.setTextSize(a.ts(14.5f));
        search.setBackground(a.roundBg(a.BG,a.BORDER,12));
        search.setSingleLine(true);
        if(!a.foodListQuery.isEmpty()) search.setText(a.foodListQuery);
        a.pad(search,12,10,12,10);
        c.addView(search,a.lpW());
        a.gap(c,8);
        final String[] selectedCat={a.foodListCat};
        HorizontalScrollView hsv=new HorizontalScrollView(a);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout chips=a.row();
        hsv.addView(chips);
        c.addView(hsv,a.lpW());
        TextView countTv=a.tv("",12,true,a.MUTED);
        a.gap(c,6);
        c.addView(countTv);
        LinearLayout results=a.col();
        c.addView(results);
        final int COLS=4;
        // Performance (v1.8): render in pages of 60 cards and load more
        // as the user scrolls. Building all 1,259 cards (~6,000 views)
        // at once froze the screen for seconds on every open/keystroke.
        final int PAGE=60;
        final List<String[]> filtered=new ArrayList<>();
        final int[] shown={0};
        final String[] lastCat={null};
        final LinearLayout[] gridRow={null};
        final int[] inRow={0};
        final View[] loadMoreBtn={null};
        final Runnable[] appendChunk=new Runnable[1];
        appendChunk[0]=()->{
            if(loadMoreBtn[0]!=null){ results.removeView(loadMoreBtn[0]); loadMoreBtn[0]=null; }
            String q=search.getText().toString().trim();
            int end=Math.min(filtered.size(),shown[0]+PAGE);
            for(int idx=shown[0];idx<end;idx++){
                String[] f=filtered.get(idx);
                int serial=idx+1;
                if(selectedCat[0].isEmpty()&&q.isEmpty()&&!f[0].equals(lastCat[0])){
                    lastCat[0]=f[0];
                    gridRow[0]=null; inRow[0]=0;
                    a.gap(results,10);
                    results.addView(a.tv(FoodData.catEmoji(f[0])+" "
                        +FoodData.catName(a,f[0]),14.5f,true,a.ACCENT2));
                    a.gap(results,4);
                }
                if(gridRow[0]==null||inRow[0]>=COLS){
                    gridRow[0]=a.row();
                    gridRow[0].setGravity(Gravity.TOP);
                    LinearLayout.LayoutParams rp=a.lpW(); rp.bottomMargin=a.dp(5);
                    gridRow[0].setLayoutParams(rp);
                    results.addView(gridRow[0]);
                    inRow[0]=0;
                }
                final String[] food=f;
                LinearLayout cell=a.col();
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setBackground(a.roundBg(a.BG,a.BORDER,10));
                a.pad(cell,3,5,3,5);
                LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-2,1f);
                cp.leftMargin=a.dp(inRow[0]==0?0:2);
                cp.rightMargin=a.dp(inRow[0]==COLS-1?0:2);
                cell.setLayoutParams(cp);
                TextView serialTv=a.tv(HealthFeatures.num(a,serial),8.5f,true,a.MUTED);
                serialTv.setGravity(Gravity.CENTER);
                cell.addView(serialTv);
                TextView thumb=a.tv(foodEmoji(f),20,false,a.TEXT);
                thumb.setGravity(Gravity.CENTER);
                thumb.setIncludeFontPadding(false);
                thumb.setLayoutParams(new LinearLayout.LayoutParams(a.dp(36),a.dp(36)));
                thumb.setBackground(a.roundBg(a.iconBg(),0,10));
                cell.addView(thumb);
                a.gap(cell,3);
                TextView nm=a.tv(a.bn()?f[1]:f[2],10.5f,true,a.TEXT);
                nm.setGravity(Gravity.CENTER);
                nm.setLineSpacing(0,1.05f);
                nm.setMaxLines(2);
                cell.addView(nm);
                TextView kcal=a.tv(HealthFeatures.num(a,f[6])+" kcal",10,true,a.ACCENT2);
                kcal.setGravity(Gravity.CENTER);
                cell.addView(kcal);
                cell.setOnClickListener(v->a.go("fooddetail",food[1]));
                gridRow[0].addView(cell);
                inRow[0]++;
                boolean lastOfCat=idx==filtered.size()-1
                    ||(selectedCat[0].isEmpty()&&q.isEmpty()
                        &&!filtered.get(idx+1)[0].equals(f[0]));
                if(lastOfCat){
                    while(inRow[0]<COLS){
                        View spacer=new View(a);
                        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(0,1,1f);
                        sp.leftMargin=a.dp(inRow[0]==0?0:2);
                        sp.rightMargin=a.dp(inRow[0]==COLS-1?0:2);
                        spacer.setLayoutParams(sp);
                        gridRow[0].addView(spacer);
                        inRow[0]++;
                    }
                    gridRow[0]=null; inRow[0]=0;
                }
            }
            shown[0]=end;
            a.foodListShown=Math.max(a.foodListShown,end);
            if(shown[0]<filtered.size()){
                Button more=a.btn(a.t("আরও খাবার দেখুন (","Show more foods (")
                    +HealthFeatures.num(a,filtered.size()-shown[0])
                    +a.t("টি বাকি)"," left)"),false);
                more.setOnClickListener(v->appendChunk[0].run());
                loadMoreBtn[0]=more;
                a.gap(results,6);
                results.addView(more,a.lpW());
            }
        };
        Runnable renderResults=()->{
            a.foodListQuery=search.getText().toString().trim();
            a.foodListCat=selectedCat[0];
            results.removeAllViews();
            filtered.clear(); shown[0]=0; lastCat[0]=null;
            gridRow[0]=null; inRow[0]=0; loadMoreBtn[0]=null;
            String q=search.getText().toString().trim();
            if(q.isEmpty()){
                for(String[] f:FoodData.ITEMS){
                    if(!selectedCat[0].isEmpty()&&!f[0].equals(selectedCat[0])) continue;
                    filtered.add(f);
                }
            }else{
                FoodSearch.Prepared pq=FoodSearch.prepare(q);
                List<int[]> scored=new ArrayList<>();
                for(int i=0;i<FoodData.ITEMS.length;i++){
                    String[] f=FoodData.ITEMS[i];
                    if(!selectedCat[0].isEmpty()&&!f[0].equals(selectedCat[0])) continue;
                    int r=FoodSearch.rank(pq,f[1],f[2],f[3]);
                    if(r!=FoodSearch.NO_MATCH) scored.add(new int[]{r,i});
                }
                scored.sort((x,y)->x[0]!=y[0]?Integer.compare(x[0],y[0])
                                             :Integer.compare(x[1],y[1]));
                for(int[] sc:scored) filtered.add(FoodData.ITEMS[sc[1]]);
            }
            countTv.setText(a.t("মোট ","")+HealthFeatures.num(a,filtered.size())
                +a.t("টি খাবার"," foods"));
            if(filtered.isEmpty())
                results.addView(a.tv(a.t("কিছু পাওয়া যায়নি — অন্য নামে খুঁজুন (বাংলা, English বা Scientific নাম)।",
                    "Nothing found — try another name (Bangla, English or scientific)."),
                    13,false,a.MUTED));
            else{
                appendChunk[0].run();
                // Restore previous scroll depth after returning from detail.
                while(shown[0]<filtered.size()&&shown[0]<a.foodListShown)
                    appendChunk[0].run();
            }
        };
        // Auto-load the next page near the bottom of the screen scroll.
        results.post(()->{
            android.view.ViewParent vp=results.getParent();
            while(vp!=null&&!(vp instanceof ScrollView)) vp=vp.getParent();
            if(vp instanceof ScrollView){
                ScrollView sv=(ScrollView)vp;
                sv.setOnScrollChangeListener((v,sx,sy,osx,osy)->{
                    View child=sv.getChildAt(0);
                    if(child!=null&&shown[0]<filtered.size()
                            &&sy+sv.getHeight()>=child.getHeight()-a.dp(600))
                        appendChunk[0].run();
                });
            }
        });
        List<String[]> chipDefs=new ArrayList<>();
        chipDefs.add(new String[]{"",a.t("সব","All")});
        for(String[] cat:FoodData.CATS)
            chipDefs.add(new String[]{cat[0],cat[1]+" "+(a.bn()?cat[2]:cat[3])});
        for(String[] def:chipDefs){
            TextView chip=a.tv(def[1],12.5f,true,
                selectedCat[0].equals(def[0])?a.ONACCENT:a.TEXT);
            chip.setBackground(a.roundBg(
                selectedCat[0].equals(def[0])?a.ACCENT:a.BG,
                selectedCat[0].equals(def[0])?a.ACCENT:a.BORDER,999));
            a.pad(chip,12,7,12,7);
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-2,-2);
            cp.rightMargin=a.dp(6);
            chip.setLayoutParams(cp);
            final String key=def[0];
            chip.setOnClickListener(v->{
                selectedCat[0]=key; a.foodListShown=0;
                for(int i=0;i<chips.getChildCount();i++){
                    TextView ch=(TextView)chips.getChildAt(i);
                    boolean sel=chipDefs.get(i)[0].equals(key);
                    ch.setTextColor(sel?a.ONACCENT:a.TEXT);
                    ch.setBackground(a.roundBg(sel?a.ACCENT:a.BG,
                        sel?a.ACCENT:a.BORDER,999));
                }
                renderResults.run();
            });
            chips.addView(chip);
        }
        renderResults.run();
        final Handler searchHandler=new Handler(Looper.getMainLooper());
        final Runnable[] pendingSearch={null};
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int c2,int af){}
            public void onTextChanged(CharSequence s,int st,int b,int c2){}
            public void afterTextChanged(Editable e){
                a.foodListShown=0;
                if(pendingSearch[0]!=null) searchHandler.removeCallbacks(pendingSearch[0]);
                pendingSearch[0]=renderResults;
                searchHandler.postDelayed(renderResults,150);
            }
        });
        c.addView(a.tv(a.t("ক্যালোরি আনুমানিক — রান্না ও পরিবেশন অনুযায়ী কম-বেশি হতে পারে।",
            "Calories are approximate — cooking and serving sizes vary."),
            11.5f,false,a.MUTED));
        a.sourceLine(c,"USDA FoodData Central ও সাধারণ পুষ্টি তালিকা");
    }

    static void detailRow(MainActivity a,LinearLayout c,String label,String value){
        LinearLayout r=a.row();
        LinearLayout.LayoutParams lp=a.lpW(); lp.topMargin=a.dp(3); lp.bottomMargin=a.dp(3);
        r.setLayoutParams(lp);
        r.addView(a.tv(label,13.5f,false,a.MUTED),
            new LinearLayout.LayoutParams(0,-2,1f));
        TextView v=a.tv(value,14,true,a.TEXT);
        v.setGravity(Gravity.END);
        r.addView(v);
        c.addView(r);
    }

    static void screenFoodDetail(MainActivity a,LinearLayout root,String bnName){
        String[] f=FoodData.byBn(bnName);
        LinearLayout c=a.card(root);
        if(f==null){
            c.addView(a.tv(a.t("খাবারটি পাওয়া যায়নি।","Food not found."),15,false,a.TEXT));
            return;
        }
        LinearLayout head=a.row();
        TextView thumb=a.tv(foodEmoji(f),34,false,a.TEXT);
        thumb.setGravity(Gravity.CENTER);
        thumb.setIncludeFontPadding(false);
        thumb.setLayoutParams(new LinearLayout.LayoutParams(a.dp(68),a.dp(68)));
        thumb.setBackground(a.roundBg(a.iconBg(),a.BORDER,16));
        head.addView(thumb);
        a.gapH(head,12);
        LinearLayout names=a.col();
        names.addView(a.tv(a.bn()?f[1]:f[2],21,true,a.TEXT));
        names.addView(a.tv(a.bn()?f[2]:f[1],14,false,a.MUTED));
        if(!f[3].isEmpty()){
            TextView sci=a.tv(f[3],13,false,a.ACCENT2);
            sci.setTypeface(android.graphics.Typeface.defaultFromStyle(
                android.graphics.Typeface.ITALIC));
            names.addView(sci);
        }
        names.addView(a.tv(FoodData.catEmoji(f[0])+" "+FoodData.catName(a,f[0]),
            12,true,a.MUTED));
        head.addView(names,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(head);
        a.gap(c,10);
        LinearLayout big=a.row();
        big.addView(a.tv(HealthFeatures.num(a,f[6]),34,true,a.ACCENT2));
        a.gapH(big,6);
        big.addView(a.tv(a.t("kcal / পরিবেশন","kcal / serving"),14,false,a.MUTED));
        c.addView(big);
        a.gap(c,6);
        detailRow(a,c,a.t("বাংলা নাম","Bangla name"),f[1]);
        detailRow(a,c,a.t("English নাম","English name"),f[2]);
        detailRow(a,c,a.t("Scientific নাম","Scientific name"),
            f[3].isEmpty()?"—":f[3]);
        detailRow(a,c,a.t("পরিবেশন","Serving"),a.bn()?f[4]:f[5]);
        detailRow(a,c,a.t("ক্যালোরি (পরিবেশন)","Calories (serving)"),
            HealthFeatures.num(a,f[6])+" kcal");
        if(!f[7].isEmpty())
            detailRow(a,c,a.t("ক্যালোরি (প্রতি ১০০ গ্রাম)","Calories (per 100 g)"),
                HealthFeatures.num(a,f[7])+" kcal");
        if(!f[8].isEmpty())
            detailRow(a,c,a.t("প্রোটিন (পরিবেশন)","Protein (serving)"),
                HealthFeatures.num(a,f[8])+" g");
        if(!f[9].isEmpty())
            detailRow(a,c,a.t("কার্বোহাইড্রেট (পরিবেশন)","Carbohydrates (serving)"),
                HealthFeatures.num(a,f[9])+" g");
        if(!f[10].isEmpty())
            detailRow(a,c,a.t("ফ্যাট (পরিবেশন)","Fat (serving)"),
                HealthFeatures.num(a,f[10])+" g");
        a.gap(c,8);
        // Per-category source (user request 2026-12-30): natural foods
        // follow the Bangladesh Food Composition Table (INFS, University
        // of Dhaka) and USDA FoodData Central; prepared dishes follow
        // USDA / standard South-Asian nutrition tables.
        boolean natural=f[0].equals("veg")||f[0].equals("fruit")
            ||f[0].equals("fish")||f[0].equals("dal");
        c.addView(a.tv(a.t("মানগুলো আনুমানিক — রান্না ও পরিবেশন অনুযায়ী কম-বেশি হতে পারে।",
            "Values are approximate — cooking and serving sizes vary."),
            11.5f,false,a.MUTED));
        a.sourceLine(c,natural
            ?"Bangladesh Food Composition Table (INFS, ঢাকা বিশ্ববিদ্যালয়) ও USDA FoodData Central"
            :"USDA FoodData Central ও সাধারণ দক্ষিণ-এশীয় পুষ্টি তালিকা");
        a.gap(c,12);
        final String[] food=f;
        Button add=a.btn(a.t("➕ আজকে খেয়েছি যোগ করুন","➕ Add to Today's Food"),true);
        add.setOnClickListener(v->HealthFeatures.qtyDialog(a,
            a.bn()?food[1]:food[2],food[1],
            a.bn()?food[4]:food[5],Double.parseDouble(food[6])));
        c.addView(add,a.lpW());
        a.gap(c,8);
        Button back=a.btn(a.t("🍽️ খাবারের তালিকায় ফিরুন","🍽️ Back to Food List"),false);
        back.setOnClickListener(v->a.onBackPressed());
        c.addView(back,a.lpW());
    }
}
