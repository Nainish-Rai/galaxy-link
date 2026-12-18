package local.galaxylink;

import java.util.regex.Pattern;

/** Only explicit copy controls and confirmations, never arbitrary screen content. */
final class CopyEvents {
    private static final String OBJECT = "(?:image|photo|picture|screenshot)";
    private static final String TARGET = "(?: to (?:the )?clipboard)?";
    private static final Pattern IMAGE_BUTTON = Pattern.compile("(?i)copy " + OBJECT + TARGET);
    private static final Pattern IMAGE_DONE = Pattern.compile(
            "(?i)(?:" + OBJECT + " (?:has been )?copied|copied " + OBJECT + ")" + TARGET + "[.!]?");
    private static final Pattern BUTTON = Pattern.compile("(?i)copy(?: text| link| link address)?" + TARGET);
    private static final Pattern DONE = Pattern.compile("(?i)(?:text |link )?copied" + TARGET + "[.!]?");

    static int match(boolean clicked, CharSequence label) {
        if (label == null || label.length() > 64) return 0;
        String text = label.toString().trim();
        if ((clicked ? IMAGE_BUTTON : IMAGE_DONE).matcher(text).matches()) return 2;
        return (clicked ? BUTTON : DONE).matcher(text).matches() ? 1 : 0;
    }
}
