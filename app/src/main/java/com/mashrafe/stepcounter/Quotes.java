package com.mashrafe.stepcounter;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Built-in Daily Quotes (offline, no attribution). Date-seeded
 * selection: the quote changes at Bangladesh midnight
 * (Asia/Dhaka date), whatever timezone the phone is set to.
 */
public class Quotes {
    public static final String[][] QUOTES={
        {"প্রতিদিনের ছোট হাঁটাই একদিন বড় পরিবর্তন আনে।","Small daily walks bring big change one day."},
        {"সুস্থ শরীরই সবচেয়ে বড় সম্পদ।","A healthy body is the greatest wealth."},
        {"আজকের এক কদম, আগামীকালের শক্তি।","Today's one step is tomorrow's strength."},
        {"ধৈর্য ধরো, ফল আসবেই ইনশাআল্লাহ।","Be patient; results will come, InshaAllah."},
        {"শরীরের যত্ন নেওয়া নিজের প্রতি দায়িত্ব।","Caring for your body is a duty to yourself."},
        {"হাঁটতে হাঁটতেই মন হালকা হয়ে যায়।","Walking lightens the mind."},
        {"অলসতা ছাড়ো, জীবন এগিয়ে যাবে।","Leave laziness and life moves forward."},
        {"প্রতিদিনের অভ্যাসই ভবিষ্যৎ গড়ে।","Daily habits build the future."},
        {"কম হোক, কিন্তু প্রতিদিন হোক।","Let it be little, but let it be daily."},
        {"নিজের সঙ্গে প্রতিযোগিতা করো, অন্যের সঙ্গে নয়।","Compete with yourself, not with others."},
        {"সকালে হাঁটা সারাদিনের শক্তি দেয়।","A morning walk powers the whole day."},
        {"শৃঙ্খলাই সফলতার চাবিকাঠি।","Discipline is the key to success."},
        {"থেমে যাওয়া নয়, ধীরে হলেও এগিয়ে যাওয়া।","Not stopping, but moving slowly, is progress."},
        {"সুস্থ মন থাকে সুস্থ শরীরে।","A healthy mind lives in a healthy body."},
        {"আজ কষ্ট, কাল আরাম ইনশাআল্লাহ।","Hardship today, ease tomorrow, InshaAllah."},
        {"প্রতিটি কদমই আল্লাহর দেওয়া নিয়ামত।","Every step is a blessing from Allah."},
        {"কৃতজ্ঞ হৃদয় শান্তি পায়।","A grateful heart finds peace."},
        {"নিজেকে সময় দাও, শরীরকে সময় দাও।","Give time to yourself and your body."},
        {"হাঁটা সবচেয়ে সহজ ব্যায়াম, তবু সবচেয়ে উপকারী।","Walking is the simplest yet most useful exercise."},
        {"লক্ষ্য ছোট হলেও নিয়মিত হও।","Even with a small goal, be consistent."},
        {"ব্যর্থতা মানে শেষ নয়, শেখার শুরু।","Failure is not the end; it is the start of learning."},
        {"মন চাইলে পথ তৈরি হয়।","Where there is will, a path appears."},
        {"আজ শুরু করো, কাল নিজেই অবাক হবে।","Start today and surprise yourself tomorrow."},
        {"শরীর নড়লে মনও নড়ে।","When the body moves, the mind moves too."},
        {"প্রতিদিনের ঘাম, ভবিষ্যতের হাসি।","Today's sweat is tomorrow's smile."},
        {"অভ্যাস বদলালে জীবন বদলে যায়।","Change your habits and life changes."},
        {"একদিনে সব নয়, প্রতিদিন একটু।","Not everything in a day; a little every day."},
        {"নিজের যত্ন নেওয়া স্বার্থপরতা নয়।","Self-care is not selfishness."},
        {"হাঁটার সময় নিজের সঙ্গে কথা বলো।","Talk to yourself while you walk."},
        {"শক্তি আসে নিয়মিত চেষ্টায়।","Strength comes from regular effort."},
        {"আলস্য আজ, আফসোস কাল।","Laziness today, regret tomorrow."},
        {"সুস্থ থাকা ইবাদতের জন্যও জরুরি।","Good health helps in worship too."},
        {"প্রতিটি সকাল নতুন সুযোগ।","Every morning is a new chance."},
        {"কদমে কদমে আত্মবিশ্বাস বাড়ে।","Confidence grows step by step."},
        {"মন খারাপ হলে হাঁটতে বের হও।","When you feel low, go for a walk."},
        {"ধীর গতি মানেই পিছিয়ে পড়া নয়।","Slow pace does not mean falling behind."},
        {"নিয়মিত হাঁটা হৃদয়কে শক্ত রাখে।","Regular walking keeps the heart strong."},
        {"আজকের চেষ্টা কালকের গর্ব।","Today's effort is tomorrow's pride."},
        {"নিজের সীমা নিজেই বাড়াও।","Raise your own limits yourself."},
        {"ভালো অভ্যাস গড়তে সময় লাগে, ভাঙতে নয়।","Good habits take time to build; keep them."},
        {"পানি পান করো, হাঁটো, হাসো।","Drink water, walk, and smile."},
        {"শরীর তোমার আমানত, যত্নে রাখো।","Your body is a trust; take care of it."},
        {"ছোট জয়ও জয়।","A small win is still a win."},
        {"প্রতিদিন নিজেকে একটু ভালো করো।","Make yourself a little better every day."},
        {"হাঁটলে চিন্তা পরিষ্কার হয়।","Walking clears your thoughts."},
        {"কষ্টের পরেই স্বস্তি আসে।","Relief comes after hardship."},
        {"লক্ষ্য মনে রাখো, পথ সহজ হবে।","Remember the goal and the path gets easier."},
        {"অন্যের গতিতে নয়, নিজের গতিতে চলো।","Move at your own pace, not others'."},
        {"সুস্থ জীবন মানেই সুখী জীবন।","A healthy life is a happy life."},
        {"আজ না হাঁটলে কাল আফসোস হবে।","Skip today and regret tomorrow."},
        {"প্রতিটি দিনই নতুন করে শুরু করা যায়।","Every day can be a fresh start."},
        {"মনের শক্তিই আসল শক্তি।","Mental strength is real strength."},
        {"হাঁটা বিনামূল্যের ওষুধের মতো।","Walking is like free medicine."},
        {"নিয়ম মানলেই ফল মিলবে।","Follow the routine and results follow."},
        {"নিজেকে ছোট ভেবো না, তুমি পারবে।","Do not belittle yourself; you can do it."},
        {"সকালের বাতাস মনকে সতেজ করে।","Morning air refreshes the mind."},
        {"এক কদম এগোলেই ভয় কমে।","One step forward reduces fear."},
        {"ধৈর্য আর চেষ্টা একসঙ্গে চলুক।","Let patience and effort walk together."},
        {"শরীর ভালো থাকলে কাজেও মন বসে।","A healthy body helps you focus on work."},
        {"আজকের হাঁটা আগামীকালের বিনিয়োগ।","Today's walk is tomorrow's investment."},
        {"অভিযোগ কম, চেষ্টা বেশি।","Complain less, try more."},
        {"প্রকৃতির মাঝে হাঁটলে মন শান্ত হয়।","Walking in nature calms the mind."},
        {"নিজের অগ্রগতি নিজেই দেখো, খুশি হবে।","Watch your own progress and be glad."},
        {"হাল ছেড়ো না, গন্তব্য কাছেই।","Do not give up; the destination is near."},
        {"প্রতিদিনের লক্ষ্য পূরণ মানেই জয়।","Meeting the daily goal is a victory."},
        {"সুস্থ অভ্যাসই দীর্ঘ জীবনের সঙ্গী।","Healthy habits are companions for a long life."},
        {"মন দিয়ে হাঁটো, শরীর সাড়া দেবে।","Walk with heart and the body responds."},
        {"আজ একটু বেশি, কাল আরও একটু।","A little more today, a little more tomorrow."},
        {"কৃতজ্ঞতা মনকে বড় করে।","Gratitude enlarges the heart."},
        {"নিজের যত্নে কখনো দেরি হয় না।","It is never too late to care for yourself."},
        {"হাঁটার আনন্দ উপভোগ করো।","Enjoy the joy of walking."},
        {"শৃঙ্খলা মানে নিজেকে ভালোবাসা।","Discipline is a form of self-love."},
        {"প্রতিটি কদম তোমাকে লক্ষ্যের কাছে নেয়।","Every step takes you closer to the goal."},
        {"ভালো ঘুম, ভালো হাঁটা, ভালো মন।","Good sleep, good walk, good mind."},
        {"চেষ্টা থামালে ফলও থামে।","Stop trying and results stop too."},
        {"নিজের গতকালকে হার মানাও।","Beat your yesterday."},
        {"সুস্থতা কেনা যায় না, গড়তে হয়।","Health cannot be bought; it is built."},
        {"হাঁটতে হাঁটতে দোয়া করো, মন শান্ত হবে।","Make dua while walking; the heart calms."},
        {"আজকের দিনটা কাজে লাগাও।","Make today count."},
        {"ছোট শুরুই বড় সাফল্যের ভিত্তি।","A small start is the base of big success."},
        {"শরীরের কথা শোনো, বিশ্রামও দরকার।","Listen to your body; rest matters too."},
        {"প্রতিদিন হাঁটা মানেই নিজেকে জেতানো।","Walking daily means winning over yourself."},
        {"মন স্থির রাখো, পা চলতে থাকুক।","Keep the mind steady and the feet moving."},
        {"আলহামদুলিল্লাহ বলো, এগিয়ে চলো।","Say Alhamdulillah and keep moving."},
        {"ভালো কাজে তাড়াহুড়া নয়, নিয়মিত হও।","In good deeds, be regular, not hasty."},
        {"হাঁটা শেষে যে শান্তি, তা অমূল্য।","The peace after a walk is priceless."},
        {"নিজের জন্য সময় বের করো প্রতিদিন।","Make time for yourself every day."},
        {"লক্ষ্য বড় হোক, কদম হোক নিয়মিত।","Let the goal be big and steps regular."},
        {"সুস্থ শরীরে আত্মবিশ্বাস বাড়ে।","A healthy body builds confidence."},
        {"আজ হাঁটো, কাল ধন্যবাদ দেবে নিজেকে।","Walk today; tomorrow you will thank yourself."},
        {"প্রতিটি নতুন দিন আল্লাহর রহমত।","Every new day is Allah's mercy."},
        {"এগিয়ে চলাই জীবন।","Moving forward is life."},
    };
    private static final ZoneId DHAKA=ZoneId.of("Asia/Dhaka");

    /** Today's date in Bangladesh (Asia/Dhaka), not the phone zone. */
    public static LocalDate todayInDhaka(){
        try{
            return LocalDate.now(DHAKA);
        }catch(Exception e){
            // Zone data unavailable (should not happen): Bangladesh is
            // UTC+6 with no daylight saving, so shift then take the
            // UTC date.
            return LocalDate.ofEpochDay(
                    Math.floorDiv(System.currentTimeMillis()+6*3600_000L,
                            86400_000L));
        }
    }

    /** Index of today's quote; rolls over at Asia/Dhaka midnight. */
    public static int todayIndex(){
        long day=todayInDhaka().toEpochDay();
        return (int)Math.floorMod(day,QUOTES.length);
    }

    public static String[] forToday(){
        return QUOTES[todayIndex()];
    }
}
