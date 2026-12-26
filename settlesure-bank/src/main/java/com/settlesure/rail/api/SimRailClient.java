package com.settlesure.rail.api;

public interface SimRailClient {

    RailDispatchResult sendPayment(String railCorrelationKey, long amountMinor, String currency, String destinationRef);

    RailDispatchResult queryStatus(String railCorrelationKey);
}
