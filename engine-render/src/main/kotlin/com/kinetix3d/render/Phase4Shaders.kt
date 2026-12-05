package com.kinetix3d.render

object Phase4Shaders {
    const val POLYGON_SDF_FRAG = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 outColor;
uniform vec4 uColor;
void main() {
  // Minimal placeholder; full SDF CSG kernel wired in PolygonSdfKernel.
  outColor = uColor;
}
"""

    const val LOUPE_FRAG = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 outColor;
uniform sampler2D uSource;
uniform vec2 uCenterUv;
uniform float uRadiusUv;
uniform float uZoom;
void main() {
  vec2 d = vUv - uCenterUv;
  float r = length(d);
  if (r > uRadiusUv) discard;
  vec2 srcUv = uCenterUv + d / max(uZoom, 0.001);
  outColor = texture(uSource, clamp(srcUv, 0.0, 1.0));
}
"""

    const val ONION_SKIN_FRAG = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 outColor;
uniform sampler2D uFrame;
uniform float uAlpha;
uniform vec3 uTint;
void main() {
  vec4 c = texture(uFrame, vUv);
  outColor = vec4(mix(c.rgb, c.rgb * uTint, 0.35), c.a * uAlpha);
}
"""
}
