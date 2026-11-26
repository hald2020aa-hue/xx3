import com.amali.netraqeeb.WindowMath;

public class WindowMathSmokeTest {
    static void eq(long actual,long expected,String label) {
        if (actual!=expected) throw new AssertionError(label+": "+actual+" != "+expected);
    }
    static void near(double actual,double expected,String label) {
        if (Math.abs(actual-expected)>0.00001) throw new AssertionError(label+": "+actual+" != "+expected);
    }
    public static void main(String[] args) {
        eq(WindowMath.overlap(0,30000,0,30000),30000,"full interval");
        eq(WindowMath.overlap(0,30000,10000,20000),10000,"partial interval");
        eq(WindowMath.overlap(0,30000,30000,60000),0,"outside boundary");
        eq(WindowMath.overlap(40000,30000,0,60000),0,"invalid interval");
        eq(WindowMath.overlap(0,30000,5000,5000),0,"invalid window");
        near(WindowMath.fractionalBytes(900,0,30000,10000,20000),300,"proportional usage");
        near(WindowMath.fractionalBytes(900,0,30000,30000,40000),0,"no overcount");
        eq(WindowMath.positiveDelta(300,100),200,"positive delta");
        eq(WindowMath.positiveDelta(100,300),0,"reset not negative");
        long end = 600000L, from=end-180000L;
        eq(WindowMath.overlap(end-30000L,end,from,end),30000,"3 minute window");
        eq(WindowMath.overlap(end-600000L,end-300000L,from,end),0,"discard old history");
        System.out.println("WindowMath: 11/11 passed");
    }
}
