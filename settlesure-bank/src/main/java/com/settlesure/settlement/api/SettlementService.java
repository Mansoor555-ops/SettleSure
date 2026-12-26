package com.settlesure.settlement.api;

import java.util.UUID;

public interface SettlementService {

    UUID importRailReportCsv(String csvContent, UUID supersedesBatchId);

    int importNostroCsv(String csvContent);
}
