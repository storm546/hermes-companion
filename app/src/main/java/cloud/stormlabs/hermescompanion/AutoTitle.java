package cloud.stormlabs.hermescompanion;

final class AutoTitle {
    private AutoTitle() {}

    static boolean isPlaceholder(String title) {
        return title != null && title.matches("^(New conversation|Mobile)( \\d+)?$");
    }

    static String fromMessage(String message) {
        if (message == null || message.trim().startsWith("/")) return "";
        // No regex: \\R and (?U) passed on the JVM but hung Android's ICU engine, and plain \\s differs between them.
        int nl = message.indexOf('\n');
        StringBuilder b = new StringBuilder();
        for (char ch : (nl >= 0 ? message.substring(0, nl) : message).toCharArray()) {
            if (!Character.isWhitespace(ch) && !Character.isSpaceChar(ch)) b.append(ch);
            else if (b.length() > 0 && b.charAt(b.length() - 1) != ' ') b.append(' ');
        }
        String first = b.toString().trim();
        if (first.length() <= 48) return first;
        int end = first.lastIndexOf(' ', 47);
        if (end < 1) end = 47;
        return first.substring(0, end).trim() + "…";
    }
}
