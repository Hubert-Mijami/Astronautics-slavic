package com.encdata.astronautics.client;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class AstronauticsClientConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.DoubleValue PLANET_MESH_DETAIL;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.push("planet_renderer");
        PLANET_MESH_DETAIL = builder
                .comment("Scales planet screen size when selecting mesh detail. Higher values use more detail.")
                .defineInRange("mesh_detail", 1.0, 0.5, 2.0);
        builder.pop();
        SPEC = builder.build();
    }

    private AstronauticsClientConfig() {}
}
