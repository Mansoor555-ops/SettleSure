package com.settlesure.approval.api;

import java.util.UUID;

public interface ApprovalService {

    UUID propose(UUID caseId, String actionType, String makerId, String justification);

    void decide(UUID approvalId, String checkerId, boolean approved);
}
