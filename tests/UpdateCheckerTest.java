import com.mashrafe.stepcounter.UpdateChecker;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/** Plain-JVM tests for the pure update logic (no Android runtime).
 *  Build the app first (./build.sh), then:
 *    javac -encoding UTF-8 -cp build/classes:tools/android-sdk/platforms/android-34/android.jar \
 *        -d /tmp/msc-tests tests/UpdateCheckerTest.java
 *    java -cp /tmp/msc-tests:build/classes:tools/android-sdk/platforms/android-34/android.jar \
 *        UpdateCheckerTest
 */
public class UpdateCheckerTest {
    static int passed=0;
    static void check(boolean cond,String name){
        if(!cond) throw new AssertionError("FAIL: "+name);
        passed++; System.out.println("ok - "+name);
    }
    public static void main(String[] args){
        // Version compare: strictly newer only (same never pops up)
        check(UpdateChecker.compareVersions("v2.11","2.10")>0,"2.11 newer than 2.10");
        check(UpdateChecker.compareVersions("v2.11","2.11")==0,"same version not newer");
        check(UpdateChecker.compareVersions("v2.9","2.10")<0,"2.9 older than 2.10");
        check(UpdateChecker.compareVersions("2.10.1","2.10")>0,"2.10.1 newer");
        check(UpdateChecker.compareVersions("v2.11-beta","2.11")<0,"beta older than release");

        // Changelog: MSC1 only, no 12-item cap, order preserved
        StringBuilder lines=new StringBuilder();
        for(int i=1;i<=25;i++) lines.append(i).append(". আইটেম ").append(i).append("\n");
        String b64=Base64.getEncoder().encodeToString(
                lines.toString().getBytes(StandardCharsets.UTF_8));
        String body="# My Step Counter Version 9.9\n\n<!--MSC1:"+b64+"-->\n";
        List<String> items=UpdateChecker.parseChangelogItems(body);
        check(items.size()==25,"changelog has all 25 items (no 12 cap)");
        check(items.get(0).equals("আইটেম 1"),"changelog first item serial order");
        check(items.get(24).equals("আইটেম 25"),"changelog last item present");
        check(UpdateChecker.parseChangelogItems(
                "# Title\n1. readable line\n2. another\n").isEmpty(),
                "plain readable body yields no popup items (MSC1 only)");
        check(UpdateChecker.parseChangelogItems(null).isEmpty(),"null body empty");
        check(UpdateChecker.parseChangelogItems(
                "<!--MSC1:not!!base64-->").isEmpty(),"corrupt MSC1 empty");

        // Rate-limit detection
        check(UpdateChecker.isRateLimitResponse(429,null,null,null),"429 is rate limit");
        check(UpdateChecker.isRateLimitResponse(403,"0",null,""),"403 remaining=0");
        check(UpdateChecker.isRateLimitResponse(403,"57",null,
                "{\"message\":\"API rate limit exceeded\"}"),"403 rate-limit body");
        check(UpdateChecker.isRateLimitResponse(403,null,"60",""),"403 Retry-After");
        check(!UpdateChecker.isRateLimitResponse(403,"57",null,"Forbidden"),
                "plain 403 is not rate limit");
        check(!UpdateChecker.isRateLimitResponse(404,null,null,"rate limit"),
                "404 is not rate limit");
        check(!UpdateChecker.isRateLimitResponse(200,"0",null,null),"200 not rate limit");

        // Fallback tag parsing from /releases/latest redirect
        check("v2.11".equals(UpdateChecker.tagFromReleaseLocation(
                "https://github.com/Mashrafe0274/MyStepCounter/releases/tag/v2.11")),
                "tag from absolute Location");
        check("v2.11".equals(UpdateChecker.tagFromReleaseLocation(
                "/Mashrafe0274/MyStepCounter/releases/tag/v2.11?x=1")),
                "tag from relative Location with query");
        check(UpdateChecker.tagFromReleaseLocation(
                "https://github.com/login")==null,"no tag in other Location");
        check(UpdateChecker.tagFromReleaseLocation(null)==null,"null Location");

        // Fallback MSC1 extraction from release-page HTML/JSON
        String html="<script>{\"body\":\"\\u003c!--MSC1:"+b64+"--\\u003e\"}</script>";
        String extracted=UpdateChecker.extractMsc1Body(html);
        check(extracted!=null&&extracted.startsWith("<!--MSC1:"),
                "MSC1 extracted from embedded JSON");
        check(UpdateChecker.parseChangelogItems(extracted).size()==25,
                "extracted MSC1 decodes to all items");
        check(UpdateChecker.extractMsc1Body("<html>no block</html>")==null,
                "no MSC1 in page -> null");
        check(UpdateChecker.extractMsc1Body(null)==null,"null html -> null");

        // update-info.txt fallback: tag must match exactly
        String info="v9.9\n<!--MSC1:"+b64+"-->\n";
        check(UpdateChecker.msc1FromUpdateInfo(info,"v9.9")!=null,
                "update-info matching tag accepted");
        check(UpdateChecker.msc1FromUpdateInfo(info,"v9.10")==null,
                "update-info stale tag rejected");
        check(UpdateChecker.msc1FromUpdateInfo("v9.9\nplain text","v9.9")==null,
                "update-info without MSC1 rejected");
        check(UpdateChecker.msc1FromUpdateInfo(null,"v9.9")==null,
                "update-info null rejected");

        System.out.println("ALL "+passed+" TESTS PASSED");
    }
}
