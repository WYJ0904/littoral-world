#include "/lib/math.glsl"
uniform sampler2D colortex5,colortex7;
const bool colortex5MipmapEnabled = true;
in vec2 uv;
/* RENDERTARGETS: 7 */
layout(location=0) out vec4 meter;
void main(){
 vec4 old=texelFetch(colortex7,ivec2(0),0);
 bool reset=frameCounter<2||abs(old.a-float((frameCounter+1023)%1024))>.25||!(old.x>.1&&old.x<4.);
 float stop=0.;
 for(int x=0;x<4;x++)for(int y=0;y<4;y++){
  vec2 u=(vec2(x,y)+.5)*.25;
  stop+=textureLod(colortex5,u,7.).a/16.;
 }
 float lum=exp2(stop);
 // Bound the meter to preserve the contrast of day, night and caves.
#ifdef SURFACE
 float target=.79*pow(.37/lum,.34);
 float eye=float(eyeBrightnessSmooth.y)/240.;
 target=clamp(target,.56,mix(1.96,1.12,eye));
 if(isEyeInWater==1)target=clamp(target,.75,1.28);
#elif defined(END)
 float target=clamp(.96*pow(.19/lum,.28),.66,1.41);
#else
 float target=clamp(.82*pow(.24/lum,.29),.66,1.53);
#endif
 float dt=clamp(frameTime,.001,.125);
 float exposure=reset?target:mix(old.x,target,1.-exp(-dt*(old.x>target?3.18:1.32)));
 float wet=float(isEyeInWater==1);
 if(!reset)wet=mix(old.y,wet,1.-exp(-dt*6.7));
 meter=vec4(exposure,wet,lum,float(frameCounter%1024));
}
