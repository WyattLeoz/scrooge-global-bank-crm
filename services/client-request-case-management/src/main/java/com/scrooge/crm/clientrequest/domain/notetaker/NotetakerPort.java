package com.scrooge.crm.clientrequest.domain.notetaker;

import java.util.List;

/**
 * The self-hosted meeting notetaker: a bot that joins a call as a named participant and transcribes it with speech to
 * text in AWS Singapore. Bots are addressed by the notetaker's own id for them, never by the meeting link.
 */
public interface NotetakerPort {

    /** False when this deployment has no notetaker; nothing else is called then. */
    boolean isEnabled();

    /**
     * Sends a bot, under the deployment's bot name, into a Google Meet call now. It waits in the lobby until someone in
     * the call lets it in.
     *
     * @return the bot's id in the notetaker
     * @throws NotetakerException.Busy when a bot is already in that call or none is free
     */
    String send(String meetUrl);

    BotStatus status(String botId);

    /** What the bot heard, earliest first; empty when it heard nothing. */
    List<Line> transcript(String botId);

    /** Takes the bot out of the call; nothing happens if it has already left. */
    void stop(String botId);

    /**
     * Deletes what the bot heard from the notetaker.
     *
     * @return false while the bot is still in the call or the transcript can still be read back, so it is tried again
     *     later; true once deleted or already gone
     */
    boolean purge(String botId);

    enum BotStatus { JOINING, WAITING, IN_CALL, ENDED, FAILED }

    /** One stretch of one speaker, in seconds from when the bot started listening. */
    record Line(String speaker, double start, double end, String text) {
    }
}
