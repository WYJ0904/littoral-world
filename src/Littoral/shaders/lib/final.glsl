#include "/lib/math.glsl"
uniform sampler2D colortex0;
const int RGBA16F = 34842;
const int RGBA8 = 32856;
const int colortex0Format = RGBA16F;
const int colortex1Format = RGBA8;
const int colortex2Format = RGBA16F;
const int colortex3Format = RGBA8;
const int colortex4Format = RGBA8;
const int colortex5Format = RGBA16F;
const int colortex6Format = RGBA16F;
const bool colortex6Clear = false;
const int colortex7Format = RGBA16F;
const bool colortex7Clear = false;
const int colortex9Format = RGBA16F;
const vec4 colortex9ClearColor = vec4(0.0,0.0,0.0,0.0);
const int colortex8Format = RGBA16F;
const vec4 colortex8ClearColor = vec4(0.0,0.0,0.0,0.0);
const vec4 colortex2ClearColor = vec4(0.0,0.0,0.0,0.0);
const vec4 colortex3ClearColor = vec4(0.0,0.0,0.0,0.0);
in vec2 uv;
layout(location=0) out vec4 outColor;
vec3 sampleAt(vec2 u){return textureLod(colortex0,u,0.).rgb;}
void main(){
 vec3 c=sampleAt(uv);
#ifdef EDGE_AA
#ifndef TEMPORAL_AA
 vec2 dp=pixel();
 float nw=luma(sampleAt(uv-dp)),se=luma(sampleAt(uv+dp));
 float ne=luma(sampleAt(uv+vec2(dp.x,-dp.y))),sw=luma(sampleAt(uv+vec2(-dp.x,dp.y)));
 float lo=min(min(nw,se),min(ne,sw)),hi=max(max(nw,se),max(ne,sw));
 if(hi-lo>max(.042,hi*.11)){
  vec2 dir=vec2(sw+se-nw-ne,nw+sw-ne-se);
  dir=clamp(dir/(min(abs(dir.x),abs(dir.y))+.059),-5.,5.)*dp;
  vec3 a=.5*(sampleAt(uv-dir*.16667)+sampleAt(uv+dir*.16667));
  vec3 b=.5*a+.25*(sampleAt(uv-dir*.5)+sampleAt(uv+dir*.5));
  c=mix(c,(luma(b)<lo||luma(b)>hi)?a:b,.85);
 }
#endif
#endif
 c*=1.-.15*dot(uv-.5,uv-.5);
 outColor=vec4(c+(grain(gl_FragCoord.xy)-.5)/255.,1.);
}
