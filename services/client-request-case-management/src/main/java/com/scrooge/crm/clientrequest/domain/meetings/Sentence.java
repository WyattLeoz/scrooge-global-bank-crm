package com.scrooge.crm.clientrequest.domain.meetings;

/**
 * One line of a meeting transcript, as the model reads it and the checks look quotes up in.
 *
 * @param startSeconds when the sentence starts in the recording
 */
public record Sentence(String speaker, String text, int startSeconds) {
}
