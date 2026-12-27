#include "/lib/settings.glsl"
uniform float frameTimeCounter, rainStrength, wetness, far, viewWidth, viewHeight;
// Tempest: local tornado, thunder, dust and the accessibility-aware lightning pulse.
uniform vec4 lwStorm, lwCell;
// Tempest sea: unit wind XZ, wave amplitude in blocks, phase time in seconds.
uniform vec4 lwSea;
uniform vec3 cameraPosition, sunPosition, moonPosition, shadowLightPosition, fogColor, skyColor;
uniform mat4 gbufferModelViewInverse, gbufferModelView, gbufferProjection, gbufferProjectionInverse;
uniform int isEyeInWater,frameCounter;
uniform float frameTime;
uniform ivec2 eyeBrightnessSmooth;
const float PI=3.14159265;
float sat(float x){return clamp(x,0.,1.);}
float sq(float x){return x*x;}
float pow5(float x){return sq(sq(x))*x;}
float luma(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}
vec3 lin(vec3 c){return c*c;}
vec2 pixel(){return 1./vec2(viewWidth,viewHeight);}
// Sixteen stratified sample centres. Each half of the cycle covers
// both signs on both axes. Output and history always remain full size.
vec2 jitter(){
#ifdef TEMPORAL_AA
 const ivec2 seq[16]=ivec2[16](
  ivec2(8,5),ivec2(3,13),ivec2(12,9),ivec2(5,1),
  ivec2(14,3),ivec2(1,7),ivec2(10,15),ivec2(7,11),
  ivec2(4,8),ivec2(11,0),ivec2(2,2),ivec2(15,12),
  ivec2(6,14),ivec2(9,10),ivec2(0,4),ivec2(13,6));
 return ((vec2(seq[frameCounter&15])+.5)/16.-.5)*pixel();
#else
 return vec2(0.);
#endif
}
vec3 viewAt(vec2 uv,float depth){
 uv-=jitter();
 vec4 p=gbufferProjectionInverse*vec4(vec3(uv,depth)*2.-1.,1.);
 return p.xyz/p.w;
}
vec3 playerAt(vec3 v){return mat3(gbufferModelViewInverse)*v+gbufferModelViewInverse[3].xyz;}
vec3 worldRay(vec3 v){return normalize(mat3(gbufferModelViewInverse)*v);}
vec2 uvAt(vec3 v){
 vec4 h=gbufferProjection*vec4(v,1.);
 return (h.xy/h.w)*.5+.5+jitter();
}
vec3 sunDir(){return worldRay(sunPosition);}
vec3 keyDir(){
#ifdef END
 return normalize(vec3(.45,.52,-.73));
#else
 return worldRay(shadowLightPosition);
#endif
}
float day(){return smoothstep(-.12,.18,sunDir().y);}
float rain(){
#ifdef SURFACE
 return max(rainStrength,.51*lwStorm.x+.83*lwStorm.y);
#else
 return 0.;
#endif
}
vec3 keyColor(){
#ifdef END
 return vec3(.63,.55,1.07);
#elif defined(NETHER)
 return vec3(0.);
#else
 float h=sunDir().y;
 vec3 solar=mix(vec3(4.13,1.12,.287),vec3(3.13,2.99,2.74),smoothstep(.05,.51,h));
 vec3 sun=mix(vec3(.16,.235,.42),solar,day())*smoothstep(.018,.17,abs(h))*(1.-.87*rain());
 return sun*mix(vec3(1.),vec3(.67,.44,.28),lwStorm.z);
#endif
}
float hash21(vec2 p){
 vec3 a=fract(p.xyx*vec3(.1031,.11369,.13787));
 a+=dot(a,a.yzx+19.19);
 return fract((a.x+a.y)*a.z);
}
float noise2(vec2 p){
 vec2 a=floor(p),f=fract(p);f=f*f*(3.-2.*f);
 return mix(mix(hash21(a),hash21(a+vec2(1,0)),f.x),mix(hash21(a+vec2(0,1)),hash21(a+1.),f.x),f.y);
}
float noise3(vec3 p){
 float k=floor(p.y);
 return mix(noise2(p.xz+k*vec2(37,17)),noise2(p.xz+(k+1.)*vec2(37,17)),smoothstep(0.,1.,fract(p.y)));
}
float fbm(vec2 p){
 mat2 m=mat2(1.64,1.21,-1.21,1.64);
 return .56*noise2(p)+.27*noise2(m*p+21.)+.17*noise2(m*m*p-15.);
}
vec3 warpShadow(vec3 p){
 p.xy/=.19+.81*length(p.xy);
 p.z*=.5;
 return p;
}
#ifdef END
// A fixed key for the End. Use the same light basis for casters and receivers
// instead of borrowing the overworld sun angle, which changes with the clock.
vec3 endClip(vec3 rel){
 vec3 z=keyDir(),x=normalize(cross(vec3(0.,1.,0.),z)),y=cross(z,x);
 vec3 p=rel+mod(cameraPosition,vec3(4.))-2.;
 return vec3(dot(x,p)/shadowDistance,dot(y,p)/shadowDistance,-dot(z,p)/256.);
}
#endif
float framePhase(){
#ifdef TEMPORAL_AA
 return fract(float(frameCounter%64)*.61803399);
#else
 return 0.;
#endif
}
float grain(vec2 p){return fract(52.982*fract(dot(p,vec2(.06711056,.00583715))));}
