package com.encdata.astronautics.api.atmosphere;

public record OxygenTransferRequest(double requestedMoles, double transferLimitMoles) {
    public OxygenTransferRequest {
        if (!Double.isFinite(requestedMoles) || requestedMoles < 0.0
                || !Double.isFinite(transferLimitMoles) || transferLimitMoles < 0.0) {
            throw new IllegalArgumentException("oxygen transfer limits must be finite and nonnegative");
        }
    }

    public double maximumTransferMoles() {
        return Math.min(requestedMoles, transferLimitMoles);
    }
}
