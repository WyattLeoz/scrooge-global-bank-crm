package com.scrooge.crm.meetingcopilot.domain.conversation;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Which of the items a reply looked up the reply actually relied on.
 *
 * <p>Every tool result line starts with a tag, {@code [KIND ref]} (see {@link #tag}), and the model is told to
 * end each statement that rests on a result with that result's tag. This reads the tags back: the items whose
 * tag appears are the reply's sources, and every tag is removed from the text the Agent sees.
 *
 * <p><b>The model is not trusted to comply, and a missing tag must never hide grounding.</b> When something was
 * looked up but no tag matches, every item that was looked up is kept as a source and the result says so
 * ({@link Resolution#inferred()}), so the screen can call them "sources consulted" instead of claiming the
 * reply relied on each. A tag that names nothing that was looked up is removed, creates no source, and is
 * counted - an invented citation is a model fault worth noticing, never a source to show.
 *
 * <p>Pure: no Spring, no I/O, no clock; every input is a parameter.
 */
public final class CitationPolicy {

    /** Any tag of a known kind, with the horizontal space before it so removing it leaves no gap. */
    private static final Pattern ANY_TAG = Pattern.compile(
            "[ \\t]*\\[(?:" + Arrays.stream(SourceKind.values()).map(Enum::name).collect(Collectors.joining("|")) + ") [^\\]]*\\]");

    private CitationPolicy() {
    }

    /**
     * What a reply resolves to.
     *
     * @param text                 the reply with every source tag removed
     * @param cited                the items to show as this reply's sources
     * @param inferred             true when something was looked up but the reply tagged none of it, so {@code cited}
     *                             is everything looked up rather than what the reply used
     * @param inventedTagsStripped how many removed tags named nothing that was looked up (a count, never the tags)
     */
    public record Resolution(String text, List<ContextItem> cited, boolean inferred, int inventedTagsStripped) {
    }

    /** The one place the tag format lives: what the model is shown beside an item and asked to write back. */
    public static String tag(ContextItem item) {
        return "[" + item.sourceKind() + " " + item.sourceRef() + "]";
    }

    public static Resolution resolve(String reply, Collection<ContextItem> lookedUp) {
        Set<String> knownTags = lookedUp.stream().map(CitationPolicy::tag).collect(Collectors.toSet());
        List<ContextItem> tagged = lookedUp.stream().filter(item -> reply.contains(tag(item))).toList();

        int invented = 0;
        StringBuilder text = new StringBuilder();
        Matcher matcher = ANY_TAG.matcher(reply);
        while (matcher.find()) {
            if (!knownTags.contains(matcher.group().strip())) {
                invented++;
            }
            matcher.appendReplacement(text, "");
        }
        matcher.appendTail(text);

        boolean inferred = !lookedUp.isEmpty() && tagged.isEmpty();
        return new Resolution(text.toString(), inferred ? List.copyOf(lookedUp) : tagged, inferred, invented);
    }
}
