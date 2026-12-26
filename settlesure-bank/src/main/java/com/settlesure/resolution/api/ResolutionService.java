package com.settlesure.resolution.api;

import java.util.UUID;

public interface ResolutionService {
    void evaluate(UUID paymentId);
}
