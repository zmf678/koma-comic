// The plate samples the content plane only. Work in DIPs, then address the crop in UV.
sampler2D implicitInput : register(s0);
float4 ElementMetrics : register(c0); // width, height, radius, inverse shoulder width
float4 OpticalParams : register(c1);  // inset, reserved, reserved, specular gain
float4 LightParams : register(c2);    // light direction
float4 TintColor : register(c3);      // neutral body
float4 Spread : register(c4);         // diagonal offsets in UV, softness, edge transmission
float4 Tone : register(c5);           // luma compensation and neutral coverage
float4 Precomp : register(c6);        // inverse size, half extents minus radius

float4 Junction : register(c7);       // seam X, half span, rounding width, 1 / (2 * width)

float4 shade(float2 uv, float sd, float2 normal, bool paired)
{
    float t = saturate(1 + sd * ElementMetrics.w);
    float arc = t * t;
    float2 focus = uv - normal * Precomp.xy * (OpticalParams.x * arc * (1.5 - .5 * t));

    // A diffused body and a narrower, more transmissive shoulder share one crop.
    float2 d = Spread.xy;
    float2 e = float2(d.x, -d.y);
    float3 around = tex2D(implicitInput, uv + d).rgb + tex2D(implicitInput, uv - d).rgb
                  + tex2D(implicitInput, uv + e).rgb + tex2D(implicitInput, uv - e).rgb;
    float3 scene = tex2D(implicitInput, focus).rgb;
    if (!paired) scene = lerp(scene, .25 * around, Spread.z * (1 - t));
    float cover = saturate(dot(scene, Tone.xyz) + Tone.w - arc * Spread.w);
    float3 body = lerp(scene, TintColor.rgb, cover);

    float incidence = dot(normal, LightParams.xy);
    float gleam = incidence * incidence;
    float rim = saturate(1.28 + sd * 1.13);
    float shadow = saturate(1 + sd * .39);
    body *= 1 - shadow * .19;
    body += rim * (.085 + gleam * gleam * OpticalParams.w);
    float alpha = saturate(.5 - sd);
    return float4(saturate(body) * alpha, alpha);
}

float4 main_ps2(float2 uv : TEXCOORD) : COLOR
{
    float2 p = (uv - .5) * ElementMetrics.xy;
    float2 q = abs(p) - Precomp.zw;
    float2 corner = max(q, 0);
    float sd = min(max(q.x, q.y), 0) + length(corner) - ElementMetrics.z;
    float2 axis = q.x > q.y ? float2(.001, 0) : float2(0, .001);
    float2 normal = normalize(corner + axis) * (p >= 0 ? 1 : -1);
    return shade(uv, sd, normal, false);
}

// One field for two co-linear capsules. Their inner caps meet at the true layout
// gap. A rounded absolute value gives the bridge a continuous horizontal slope.
float4 main_pair(float2 uv : TEXCOORD) : COLOR
{
    float2 p = (uv - .5) * ElementMetrics.xy;
    float x = p.x - Junction.x;
    float m = max(0, Junction.z - abs(x));
    float inner = Junction.y - abs(x) - m * m * Junction.w;
    float outer = abs(p.x) - Precomp.z;
    float dx = max(0, max(outer, inner));
    float sd = length(float2(dx, p.y)) - ElementMetrics.z;
    float nx = outer > inner ? (p.x < 0 ? -1 : 1) : clamp(-2 * x * Junction.w, -1, 1);
    float2 normal = normalize(float2(dx * nx, p.y + .001));
    return shade(uv, sd, normal, true);
}
