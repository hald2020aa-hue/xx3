import com.amali.netraqeeb.PeriodBounds;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

public class PeriodBoundsSmokeTest {
  private static void require(boolean v,String s){ if(!v) throw new AssertionError(s); }
  public static void main(String[] args) {
    Locale oldL=Locale.getDefault(); TimeZone oldT=TimeZone.getDefault();
    try {
      Locale.setDefault(Locale.US);
      TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
      Calendar c=Calendar.getInstance(); c.clear(); c.set(2026,Calendar.NOVEMBER,26,18,30,18);
      Calendar week=Calendar.getInstance(); week.setTimeInMillis(PeriodBounds.weekStart(c.getTimeInMillis()));
      require(week.get(Calendar.DAY_OF_WEEK)==Calendar.SUNDAY,"week begins on locale Sunday");
      require(week.get(Calendar.DAY_OF_MONTH)==22,"week start date");
      require(week.get(Calendar.HOUR_OF_DAY)==0,"week local midnight");
      Calendar month=Calendar.getInstance(); month.setTimeInMillis(PeriodBounds.monthStart(c.getTimeInMillis()));
      require(month.get(Calendar.DAY_OF_MONTH)==1,"month first day");
      require(month.get(Calendar.HOUR_OF_DAY)==0,"month local midnight");
      Locale.setDefault(Locale.UK);
      require(Calendar.getInstance().getFirstDayOfWeek()==Calendar.MONDAY,"UK Monday setting");
      Calendar monday=Calendar.getInstance(); monday.setTimeInMillis(PeriodBounds.weekStart(c.getTimeInMillis()));
      require(monday.get(Calendar.DAY_OF_MONTH)==23,"UK Monday start");
      System.out.println("PeriodBoundsSmokeTest passed: 7 assertions");
    } finally {Locale.setDefault(oldL);TimeZone.setDefault(oldT);}
  }
}
