import com.amali.netraqeeb.ActivityVisibility;

public class ActivityVisibilitySmokeTest {
 private static int count=0;
 private static void check(boolean got,boolean expected,String what) {
    count++;if(got!=expected) throw new AssertionError(what);
 }
 public static void main(String[] a) {
   ActivityVisibility v=new ActivityVisibility(600000);
   check(v.shouldShow(101,10000,false),false,"idle first sample hidden");
   check(v.shouldShow(101,11000,true),true,"activity displayed");
   check(v.shouldShow(101,12000,false),true,"do not blink after zero reading");
   check(v.shouldShow(101,19000,false),true,"keep after multiple zero samples");
   check(v.shouldShow(102,19000,true),true,"different app visible");
   check(v.shouldShow(101,610999,false),true,"still inside 10 minute window");
   check(v.shouldShow(101,611001,false),false,"hide after idle timeout");
   check(v.shouldShow(102,19001,false),true,"other app unaffected");
   check(v.shouldShow(102,10000,false),false,"monotonic clock reset guard");
   v.clear();
   check(v.shouldShow(102,20000,false),false,"explicit filter clears tracker");
   System.out.println("ActivityVisibilitySmokeTest passed: " + count + " assertions");
 }
}
