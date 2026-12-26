package com.settlesure.ledger.api;

import java.util.UUID;

public interface LedgerService {

    UUID postJournal(PostJournalCommand command);

    long getBalanceMinor(String accountCode, String subAccountId, String currency);

    long reconstructBalanceMinor(String accountCode, String subAccountId, String currency);

    long computeTrialBalanceDiffMinor(String currency);
}
