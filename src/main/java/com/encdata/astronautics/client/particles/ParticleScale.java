package com.encdata.astronautics.client.particles;

public final class ParticleScale {
    private ParticleScale() {}

    public static double valid(double scale) {
        return Double.isFinite(scale) && scale > 0.0 ? scale : 1.0;
    }
}
