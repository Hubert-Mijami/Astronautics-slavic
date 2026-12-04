#version 410 core

uniform vec3 Right;
uniform vec3 Up;
uniform vec3 Forward;
uniform float BallRadius;
uniform float RimPixelSize;

in vec2 ScreenUV;
out vec4 fragColor;

float lineCoverage(float distanceFromLine, float halfWidth) {
    float aa = max(fwidth(distanceFromLine), 0.001);
    return 1.0 - smoothstep(halfWidth - aa, halfWidth + aa, distanceFromLine);
}

void main() {
    vec2 p = vec2(ScreenUV.x * 2.0 - 1.0, 1.0 - ScreenUV.y * 2.0);
    float radius = length(p);
    float outerAa = max(fwidth(radius), 0.001);
    float coverage = 1.0 - smoothstep(1.0 - outerAa, 1.0 + outerAa, radius);
    if (coverage <= 0.0) {
        fragColor = vec4(0.0);
        return;
    }

    vec3 housing = vec3(0.0);
    vec2 rimCell = (floor((p + 1.0) / RimPixelSize) + 0.5) * RimPixelSize - 1.0;
    float rimRadius = length(rimCell);
    float housingT = clamp((rimRadius - BallRadius) / (1.0 - BallRadius), 0.0, 1.0);
    float angle = atan(rimCell.y, rimCell.x);
    float lighting = 0.55 + 0.35 * cos(angle - 2.2) * (housingT < 0.5 ? 1.0 : -0.6);
    float bevel = housingT < 0.12 || housingT > 0.88 ? 0.45 : 1.0;
    float housingValue = clamp(lighting * bevel, 0.0, 1.0) * 150.0 + 25.0;
    housing = clamp(vec3(housingValue, housingValue + 4.0, housingValue + 12.0) / 255.0,
            0.0, 1.0);

    vec2 spherePoint = p / BallRadius;
    float sphereRadiusSquared = dot(spherePoint, spherePoint);
    float sphereZ = sqrt(max(0.0, 1.0 - sphereRadiusSquared));
    vec3 direction = normalize(Right * spherePoint.x + Up * spherePoint.y + Forward * sphereZ);
    float latitude = degrees(asin(clamp(direction.y, -1.0, 1.0)));
    float longitude = degrees(atan(direction.x, -direction.z));
    float absLatitude = abs(latitude);
    float latitudeAmount = absLatitude / 90.0;

    vec3 sphereColor;
    if (latitude >= 0.0) {
        sphereColor = vec3(36.0 + 22.0 * latitudeAmount,
                110.0 + 45.0 * latitudeAmount,
                205.0 + 25.0 * latitudeAmount);
    } else {
        sphereColor = vec3(128.0 - 52.0 * latitudeAmount,
                78.0 - 28.0 * latitudeAmount,
                40.0 - 14.0 * latitudeAmount);
    }

    float latitudeGrid = abs(mod(latitude + 5.0, 10.0) - 5.0);
    float longitudeGrid = abs(mod(longitude + 15.0, 30.0) - 15.0)
            * max(0.12, cos(radians(latitude)));
    float grid = max(lineCoverage(latitudeGrid, 0.45), lineCoverage(longitudeGrid, 0.45)) * 0.42;
    grid = max(grid, lineCoverage(absLatitude, 0.9));
    grid = max(grid, max(lineCoverage(abs(latitude - 45.0), 0.5),
            lineCoverage(abs(latitude + 45.0), 0.5)) * 0.6);

    float frontLight = clamp(sphereZ * 2.2, 0.0, 1.0);
    float gridLighting = grid * (0.35 + 0.65 * frontLight);
    sphereColor += (vec3(255.0) - sphereColor) * gridLighting;
    float shade = 0.50 + 0.50 * pow(sphereZ, 0.6);
    float specular = pow(clamp(0.8 * dot(vec2(-0.45, 0.55), spherePoint)
            + 0.6 * sphereZ - 0.55, 0.0, 1.0), 3.0) * 40.0;
    sphereColor = clamp((sphereColor * shade + specular) / 255.0, 0.0, 1.0);

    float sphereAa = max(fwidth(radius), 0.001);
    float sphereCoverage = 1.0 - smoothstep(BallRadius - sphereAa, BallRadius + sphereAa, radius);
    vec3 color = mix(housing, sphereColor, sphereCoverage);
    fragColor = vec4(color, coverage);
}
