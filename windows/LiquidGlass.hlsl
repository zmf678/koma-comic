// Koma navigation plane. Input is a padded, locally diffused content crop.
// Geometry uses WPF logical units. Only the background is filtered.
sampler2D implicitInput : register(s0);
float4 ElementMetrics : register(c0); // size, radius, reciprocal bevel
float4 OpticalParams : register(c1);  // inset, dark polarity, press gain, rim gain
float4 LightParams : register(c2);    // light direction, touch uv
float4 TintColor : register(c3);
float4 Precomp : register(c6);        // reciprocal size, half size minus radius

float4 main_ps2(float2 uv : TEXCOORD) : COLOR
{
    float2 p = (uv - 0.5) * ElementMetrics.xy;
    float2 q = abs(p) - Precomp.zw;
    float2 corner = max(q, 0.0);
    float sd = min(max(q.x, q.y), 0.0) + length(corner) - ElementMetrics.z;
    float alpha = saturate(0.5 - sd);
    float2 dir = corner + ((q.x > q.y) ? float2(0.001, 0.0) : float2(0.0, 0.001));
    float2 normal = normalize(dir) * ((p >= 0.0) ? 1.0 : -1.0);
    float t = saturate(1.0 + sd * ElementMetrics.w);
    float curve = t * t;
    float2 lookup = uv - normal * Precomp.xy * (OpticalParams.x * curve);
    float3 scene = tex2D(implicitInput, saturate(lookup)).rgb;

    // Per-pixel protection for type, leaving color and movement visible at the bevel.
    float brightness = dot(scene, float3(0.213, 0.715, 0.072));
    float risk = lerp(1.0 - brightness, brightness, OpticalParams.y);
    float mixAmount = TintColor.a - 0.29 * (1.0 - risk) - curve * 0.32;
    float3 glass = lerp(scene, TintColor.rgb, saturate(mixAmount));
    float rim = saturate(1.2 + sd * 0.75);
    float edge = saturate(1.0 + sd * 0.33);
    float light = dot(normal, LightParams.xy);
    float shine = light * light * (light > 0 ? 0.79 : 0.40);
    glass *= 1.0 - edge * (0.19 + 0.09 * brightness);
    glass += rim * (0.12 + shine * OpticalParams.w);
    float2 contact = (uv - LightParams.zw) * ElementMetrics.xy * (1.0 / 44.0);
    glass += saturate(1.0 - dot(contact, contact)) * OpticalParams.z;
    return float4(saturate(glass) * alpha, alpha);
}
