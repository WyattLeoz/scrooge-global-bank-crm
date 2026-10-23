package com.scrooge.crm.clientrequest.domain;

/**
 * How much a sent reply changed its draft, by words: the fewest words added, removed or replaced to turn
 * one into the other, as a share of the longer. 0 is sent as written, 100 is nothing kept. Spacing and
 * line breaks do not count.
 */
public final class ReplyChange {

    private ReplyChange() {
    }

    public static int percent(String draft, String sent) {
        String[] a = words(draft);
        String[] b = words(sent);
        int longer = Math.max(a.length, b.length);
        if (longer == 0) {
            return 0;
        }
        // Edit distance over words, one row at a time.
        int[] previous = new int[b.length + 1];
        int[] current = new int[b.length + 1];
        for (int j = 0; j <= b.length; j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length; i++) {
            current[0] = i;
            for (int j = 1; j <= b.length; j++) {
                int replace = previous[j - 1] + (a[i - 1].equals(b[j - 1]) ? 0 : 1);
                current[j] = Math.min(replace, Math.min(previous[j] + 1, current[j - 1] + 1));
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return (int) Math.round(100.0 * previous[b.length] / longer);
    }

    private static String[] words(String text) {
        String stripped = text == null ? "" : text.strip();
        return stripped.isEmpty() ? new String[0] : stripped.split("\\s+");
    }
}
