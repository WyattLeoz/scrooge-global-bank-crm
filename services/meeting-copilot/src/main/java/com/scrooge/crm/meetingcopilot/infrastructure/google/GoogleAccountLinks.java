package com.scrooge.crm.meetingcopilot.infrastructure.google;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Makes a Google link open in the account the Agent <em>connected</em>. A bare Google link opens in whichever
 * account the browser has signed in first ({@code u/0}), which is often a different person's: Gmail then shows
 * the mailbox list instead of the message, and Calendar or Docs say the item does not exist. Naming the
 * account with {@code authuser} makes the link land on the right one however many accounts the browser has.
 *
 * <p>The account is a best-effort label captured when the Agent connected. Without one the link stays exactly
 * as it was - a link that may open in the wrong account is still better than no link, so nothing here fails.
 */
final class GoogleAccountLinks {

    private GoogleAccountLinks() {
    }

    /**
     * Gmail's link to a conversation, in {@code accountEmail}'s mailbox. Gmail addresses a conversation by its
     * thread id; the message id is only used when the API gave no thread id.
     */
    static String gmailThread(String accountEmail, String threadId, String messageId) {
        if (isBlank(accountEmail)) {
            return "https://mail.google.com/mail/u/0/#all/" + messageId;
        }
        String conversation = isBlank(threadId) ? messageId : threadId;
        return "https://mail.google.com/mail/?authuser=" + encode(accountEmail) + "#all/" + encode(conversation);
    }

    /** {@code url} with {@code authuser=<accountEmail>} added; unchanged if there is no URL, no account, or it already names one. */
    static String withAccount(String url, String accountEmail) {
        if (url == null || isBlank(accountEmail) || url.contains("authuser=")) {
            return url;
        }
        int fragmentStart = url.indexOf('#');
        String base = fragmentStart < 0 ? url : url.substring(0, fragmentStart);
        String fragment = fragmentStart < 0 ? "" : url.substring(fragmentStart);
        return base + (base.contains("?") ? "&" : "?") + "authuser=" + encode(accountEmail) + fragment;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
