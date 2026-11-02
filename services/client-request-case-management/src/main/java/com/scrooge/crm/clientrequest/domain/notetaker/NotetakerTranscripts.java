package com.scrooge.crm.clientrequest.domain.notetaker;

import com.scrooge.crm.clientrequest.domain.memory.TranscriptText;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort.Line;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the notetaker heard, as a WebVTT transcript Client Memory already reads (one cue per stretch, with the speaker's
 * name from the call), and a guess at which speaker is the agent. Pure.
 */
public final class NotetakerTranscripts {

    private NotetakerTranscripts() {
    }

    /** Whole cues, earliest first, up to what Client Memory reads; later cues are left out. */
    public static String webVtt(List<Line> lines) {
        StringBuilder vtt = new StringBuilder("WEBVTT\n");
        for (Line line : lines.stream().sorted(Comparator.comparingDouble(Line::start)).toList()) {
            String text = line.text() == null ? "" : line.text().replaceAll("\\s+", " ").strip();
            if (text.isEmpty()) {
                continue;
            }
            String cue = "\n" + time(line.start()) + " --> " + time(Math.max(line.end(), line.start())) + "\n<v " + speaker(line) + ">"
                + text + "\n";
            if (vtt.length() + cue.length() > TranscriptText.MAX_CHARS) {
                break;
            }
            vtt.append(cue);
        }
        return vtt.toString();
    }

    /** The speakers in the order they first spoke. */
    public static List<String> speakers(List<Line> lines) {
        Set<String> speakers = new LinkedHashSet<>();
        lines.stream().sorted(Comparator.comparingDouble(Line::start))
            .filter(l -> l.text() != null && !l.text().isBlank())
            .forEach(l -> speakers.add(speaker(l)));
        return List.copyOf(speakers);
    }

    /**
     * The agent, when it is clear: of two speakers, the one whose name is not the client's. Null otherwise, and the agent
     * picks; a guess here is only a starting point they can change.
     */
    public static String agentSpeaker(List<String> speakers, String clientName) {
        if (speakers.size() != 2 || clientName == null) {
            return null;
        }
        List<String> client = speakers.stream().filter(s -> sameName(s, clientName)).toList();
        if (client.size() != 1) {
            return null;
        }
        return speakers.stream().filter(s -> !s.equals(client.getFirst())).findFirst().orElse(null);
    }

    /** "Amelia" and "Amelia Tan" are the same person in a call; every word of the shorter name is in the longer. */
    public static boolean sameName(String speaker, String name) {
        Set<String> a = words(speaker);
        Set<String> b = words(name);
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        return a.size() <= b.size() ? b.containsAll(a) : a.containsAll(b);
    }

    private static Set<String> words(String name) {
        return Arrays.stream(name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")).filter(w -> !w.isEmpty())
            .collect(Collectors.toSet());
    }

    /** WebVTT voice names can't hold "&lt;" or "&gt;"; an unnamed speaker is still told apart from the rest. */
    public static String speaker(Line line) {
        String name = line.speaker() == null ? "" : line.speaker().replaceAll("[<>:]", " ").replaceAll("\\s+", " ").strip();
        return name.isEmpty() ? "Unknown speaker" : name;
    }

    private static String time(double seconds) {
        long millis = Math.round(Math.max(0, seconds) * 1000);
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", millis / 3_600_000, millis / 60_000 % 60, millis / 1000 % 60, millis % 1000);
    }
}
