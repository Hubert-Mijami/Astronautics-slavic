package com.encdata.astronautics.api.atmosphere;

public record GasSpeciesState(double moles, double partialPressurePa) {
    public static final GasSpeciesState ZERO = new GasSpeciesState(0.0, 0.0);

    public GasSpeciesState {
        if (!Double.isFinite(moles) || moles < 0.0
                || !Double.isFinite(partialPressurePa) || partialPressurePa < 0.0) {
            throw new IllegalArgumentException("gas state values must be finite and nonnegative");
        }
    }
}
