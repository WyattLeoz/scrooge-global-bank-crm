package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

import com.scrooge.crm.clientmanagement.domain.importing.SourceLine;
import java.util.List;

/**
 * A bank file that passed every whole-file check: its data lines in file order, each a transaction or
 * a rejected line, and the record count its trailer declared.
 */
public record ParsedBankFile(List<SourceLine> lines, int expectedRecordCount, BankFileFormat format) {

    public ParsedBankFile {
        lines = List.copyOf(lines);
    }
}
