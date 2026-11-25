import com.amali.netraqeeb.RateMath;

public class RateMathSmokeTest {
    public static void main(String[] args) {
        check(RateMath.positiveDelta(10, 20) == 0, "counter reset");
        check(RateMath.positiveDelta(3000, 1000) == 2000, "delta");
        check(RateMath.bytesPerSecond(4096, 2000) == 2048, "speed");
        check(RateMath.bytesPerSecond(100, 0) == 0, "zero interval");
        check(RateMath.rate(1024).contains("ك.ب/ث"), "Arabic rate formatting");
        System.out.println("PASS: 5 rate math checks");
    }
    private static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
    }
}
