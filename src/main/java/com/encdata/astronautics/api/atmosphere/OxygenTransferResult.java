package com.encdata.astronautics.api.atmosphere;

public record OxygenTransferResult(double transferredMoles) {
    public OxygenTransferResult {
        if (!Double.isFinite(transferredMoles) || transferredMoles < 0.0) {
            throw new IllegalArgumentException("transferred oxygen must be finite and nonnegative");
        }
    }

    public static OxygenTransferResult none() {
        return new OxygenTransferResult(0.0);
    }
}
