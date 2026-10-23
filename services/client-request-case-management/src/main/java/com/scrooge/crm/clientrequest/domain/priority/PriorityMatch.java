package com.scrooge.crm.clientrequest.domain.priority;

import java.util.List;

/**
 * A case's priority: the number of the first of the agent's rules it matches (1 is most urgent), the
 * rule's name, and why it matches.
 */
public record PriorityMatch(int rank, String rule, List<String> because) {
}
