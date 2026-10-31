package com.scrooge.crm.clientrequest.domain.memory;

import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Sentence;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A transcript or a typed debrief as the agent gave it, turned into sentences. Understands WebVTT (Zoom, Teams, Meet),
 * SRT, and plain text with "Name: words" lines, with or without a time in front, or a "Name 00:12" line above the words.
 * A debrief has no speakers: every line is the agent's own. Pure; the frontend's {@code lib/clientMemory.ts} finds the same
 * speakers so the agent can say which one they are.
 */
public final class TranscriptText {

    public static final int MAX_CHARS = 200_000;
    static final int MAX_SENTENCES = 5_000;
    static final int MERGE_UP_TO_CHARS = 400;
    /** The speaker of every line of a debrief. */
    public static final String AGENT = "You";

    private static final Pattern CUE_TIME = Pattern.compile(
        "^\\s*(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})[.,]\\d{1,3}\\s*-->.*$");
    private static final Pattern VOICE = Pattern.compile("^<v(?:\\.[^\\s>]*)?\\s+([^>]+)>\\s*(.*)$");
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final String TIME = "\\[?\\(?(\\d{1,2}:\\d{2}(?::\\d{2})?)\\)?\\]?";
    private static final Pattern LABELLED = Pattern.compile("^(?:" + TIME + "\\s*[-–]?\\s*)?([^:\\[\\]()]{1,60}?)\\s*(?:" + TIME + ")?\\s*:\\s+(.+)$");
    private static final Pattern NAME_THEN_TIME = Pattern.compile("^([^:\\[\\]()]{1,60}?)\\s*[-–]?\\s*" + TIME + "$");
    private static final Pattern TIME_THEN_NAME = Pattern.compile("^" + TIME + "\\s*[-–]?\\s*([^:\\[\\]()]{1,60})$");
    private static final Pattern NAME = Pattern.compile("^\\p{L}[\\p{L} .'’-]*$");
    private static final Set<String> NOT_NAMES = Set.of("note", "notes", "summary", "action items", "action item", "re", "subject",
        "date", "time", "agenda", "attendees", "participants", "transcript", "webvtt", "next steps", "todo", "to do", "p.s", "ps");

    private TranscriptText() {
    }

    /** @param speakers who speaks, in order of first appearance; empty for a debrief or text with no names in it */
    public record Parsed(List<Sentence> sentences, List<String> speakers) {

        public Parsed {
            sentences = List.copyOf(sentences);
            speakers = List.copyOf(speakers);
        }

        public boolean hasSpeakers() {
            return !speakers.isEmpty();
        }
    }

    /** Every non-blank line of a typed debrief, as the agent's own words. */
    public static Parsed debrief(String text) {
        List<Sentence> sentences = new ArrayList<>();
        for (String line : lines(text)) {
            String words = clean(line);
            if (!words.isEmpty() && sentences.size() < MAX_SENTENCES) {
                sentences.add(new Sentence(AGENT, words, 0));
            }
        }
        return new Parsed(sentences, List.of());
    }

    public static Parsed transcript(String text) {
        List<String> lines = lines(text);
        boolean cues = lines.stream().anyMatch(l -> CUE_TIME.matcher(l).matches());
        List<Sentence> raw = cues ? cues(lines) : plain(lines);
        List<Sentence> merged = merge(raw, cues);
        Set<String> speakers = new LinkedHashSet<>();
        merged.stream().map(Sentence::speaker).filter(s -> !s.isEmpty()).forEach(speakers::add);
        if (speakers.isEmpty()) {
            // Nothing says who is speaking, so the words are read as the agent's own notes.
            return debrief(text);
        }
        return new Parsed(merged, List.copyOf(speakers));
    }

    /** The speaker as written in the transcript that matches {@code name}, ignoring case and spacing. */
    public static String speaker(Parsed parsed, String name) {
        String wanted = key(name);
        return parsed.speakers().stream().filter(s -> key(s).equals(wanted)).findFirst().orElse(null);
    }

    private static List<Sentence> cues(List<String> lines) {
        List<Sentence> out = new ArrayList<>();
        String current = "";
        for (int i = 0; i < lines.size(); i++) {
            Matcher time = CUE_TIME.matcher(lines.get(i));
            if (!time.matches()) {
                continue;
            }
            int seconds = seconds(time.group(1), time.group(2), time.group(3));
            StringBuilder text = new StringBuilder();
            while (i + 1 < lines.size() && !lines.get(i + 1).isBlank() && !CUE_TIME.matcher(lines.get(i + 1)).matches()) {
                text.append(' ').append(lines.get(++i).strip());
            }
            String cue = text.toString().strip();
            Matcher voice = VOICE.matcher(cue);
            if (voice.matches()) {
                current = name(voice.group(1).strip());
                cue = voice.group(2);
            } else {
                Matcher labelled = LABELLED.matcher(cue);
                if (labelled.matches() && isName(labelled.group(2))) {
                    current = name(labelled.group(2));
                    cue = labelled.group(4);
                }
            }
            String words = clean(TAG.matcher(cue).replaceAll(""));
            if (!words.isEmpty()) {
                out.add(new Sentence(current, words, seconds));
            }
        }
        return out;
    }

    private static List<Sentence> plain(List<String> lines) {
        List<Sentence> out = new ArrayList<>();
        String current = "";
        int at = 0;
        for (String line : lines) {
            String text = line.strip();
            if (text.isEmpty()) {
                continue;
            }
            Matcher labelled = LABELLED.matcher(text);
            if (labelled.matches() && isName(labelled.group(2))) {
                current = name(labelled.group(2));
                String time = labelled.group(1) != null ? labelled.group(1) : labelled.group(3);
                at = time != null ? seconds(time) : at;
                add(out, current, labelled.group(4), at);
                continue;
            }
            Matcher nameThenTime = NAME_THEN_TIME.matcher(text);
            if (nameThenTime.matches() && isName(nameThenTime.group(1))) {
                current = name(nameThenTime.group(1));
                at = seconds(nameThenTime.group(2));
                continue;
            }
            Matcher timeThenName = TIME_THEN_NAME.matcher(text);
            if (timeThenName.matches() && isName(timeThenName.group(2))) {
                current = name(timeThenName.group(2));
                at = seconds(timeThenName.group(1));
                continue;
            }
            add(out, current, text, at);
        }
        return out;
    }

    private static void add(List<Sentence> out, String speaker, String text, int at) {
        String words = clean(text);
        if (!words.isEmpty()) {
            out.add(new Sentence(speaker, words, at));
        }
    }

    /**
     * Joins a speaker's short subtitle cues, as Teams splits one sentence across several, so the model sees whole
     * sentences. In plain text only lines that carry on from the same named line are joined; each timed line stays its own.
     */
    private static List<Sentence> merge(List<Sentence> sentences, boolean cues) {
        List<Sentence> out = new ArrayList<>();
        for (Sentence s : sentences) {
            Sentence last = out.isEmpty() ? null : out.getLast();
            boolean join = last != null && last.speaker().equals(s.speaker()) && (cues || last.startSeconds() == s.startSeconds())
                && last.text().length() + s.text().length() < MERGE_UP_TO_CHARS;
            if (join) {
                out.set(out.size() - 1, new Sentence(last.speaker(), last.text() + " " + s.text(), last.startSeconds()));
            } else if (out.size() < MAX_SENTENCES) {
                out.add(s);
            }
        }
        return out;
    }

    static boolean isName(String candidate) {
        if (candidate == null) {
            return false;
        }
        String name = candidate.strip();
        return !name.isEmpty() && NAME.matcher(name).matches() && name.split("\\s+").length <= 5
            && !NOT_NAMES.contains(name.toLowerCase(Locale.ROOT));
    }

    private static String name(String value) {
        return value.replaceAll("\\s+", " ").strip();
    }

    private static String key(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").strip().toLowerCase(Locale.ROOT);
    }

    private static String clean(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    private static List<String> lines(String text) {
        String normal = text == null ? "" : text.replace("﻿", "").replace("\r\n", "\n").replace('\r', '\n');
        return List.of(normal.split("\n", -1));
    }

    private static int seconds(String hours, String minutes, String secs) {
        return (hours == null ? 0 : Integer.parseInt(hours)) * 3600 + Integer.parseInt(minutes) * 60 + Integer.parseInt(secs);
    }

    private static int seconds(String time) {
        String[] parts = time.split(":");
        return parts.length == 3 ? seconds(parts[0], parts[1], parts[2]) : seconds(null, parts[0], parts[1]);
    }
}
