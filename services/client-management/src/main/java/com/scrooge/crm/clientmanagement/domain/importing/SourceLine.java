package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;

/**
 * One data line of a bank file, in file order: a transaction that passed the field rules, or why its
 * line was rejected. The line number is the line's position in the file, the header being line 1.
 */
public sealed interface SourceLine permits SourceLine.Transaction, SourceLine.Rejected {

    int lineNumber();

    record Transaction(int lineNumber, SourceTransaction transaction) implements SourceLine {
        public Transaction {
            if (lineNumber < 1 || transaction == null) {
                throw new IllegalArgumentException("line number and transaction are required");
            }
        }
    }

    record Rejected(int lineNumber, SourceRecordRejection rejection) implements SourceLine {
        public Rejected {
            if (lineNumber < 1 || rejection == null) {
                throw new IllegalArgumentException("line number and rejection are required");
            }
        }
    }
}
