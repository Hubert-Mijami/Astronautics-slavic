package com.encdata.astronautics.api.atmosphere;

public record OxygenRoomState(
        double oxygenMoles,
        double oxygenPartialPressurePa,
        double freeVolumeM3,
        double targetOxygenMoles,
        boolean sealed,
        boolean leaking
) {
    public OxygenRoomState {
        if (!Double.isFinite(oxygenMoles) || oxygenMoles < 0.0
                || !Double.isFinite(oxygenPartialPressurePa) || oxygenPartialPressurePa < 0.0
                || !Double.isFinite(freeVolumeM3) || freeVolumeM3 < 0.0
                || !Double.isFinite(targetOxygenMoles) || targetOxygenMoles < 0.0) {
            throw new IllegalArgumentException("oxygen room values must be finite and nonnegative");
        }
    }
}
