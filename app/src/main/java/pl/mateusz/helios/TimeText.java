package pl.mateusz.helios;

import java.text.DateFormatSymbols;
import java.util.Locale;

/**
 * Hours and minutes in the style Android is set to (Settings -> System -> Date & time -> Use 24-hour format).
 * MainActivity reads the system setting on every clock tick; until then, and in unit tests, it is 24-hour,
 * which is how the app has always looked.
 */
final class TimeText {
    private static volatile boolean twentyFourHour=true;
    private TimeText(){}
    static void use24Hour(boolean on){twentyFourHour=on;}
    static boolean is24Hour(){return twentyFourHour;}
    static String timestamp(long millis,java.util.TimeZone zone,boolean date){
        java.text.SimpleDateFormat format=new java.text.SimpleDateFormat((date?"d.MM ":"")+(twentyFourHour?"HH:mm":"h:mm a"),I18n.locale());
        format.setTimeZone(zone);
        return format.format(new java.util.Date(millis));
    }
    /** "2:32 PM" with the AM/PM marker of the clock's language, or "2:32" without it (the clock face). */
    static String twelveHour(int hour,int minute,boolean marker,Locale language){
        int h=hour%12==0?12:hour%12;
        String text=h+":"+String.format(Locale.ROOT,"%02d",minute);
        return marker?text+" "+DateFormatSymbols.getInstance(language).getAmPmStrings()[hour<12?0:1]:text;
    }
}
