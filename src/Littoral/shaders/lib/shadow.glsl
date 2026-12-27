uniform sampler2D shadowtex0,shadowtex1,shadowcolor0;
uniform mat4 shadowProjection, shadowModelView;
vec3 shadowCoord(vec3 p){
#ifdef END
 return warpShadow(endClip(p))*.5+.5;
#else
 return warpShadow((shadowProjection*shadowModelView*vec4(p,1.)).xyz)*.5+.5;
#endif
}
float shadowPoint(vec3 p){
 vec3 c=shadowCoord(p);
 if(any(greaterThan(abs(c-.5),vec3(.499))))return 1.;
 return step(c.z-.00017,textureLod(shadowtex1,c.xy,0.).r);
}
#ifndef TRANSPORT_STAGE
#include "/lib/glazing.glsl"
vec3 filteredLayer(ivec2 p,float z){
 p=clamp(p,ivec2(0),ivec2(shadowMapResolution-1));
 uint h=glaze[LIGHTHEAD+p.x+p.y*shadowMapResolution];
 vec3 tr=vec3(1.);
 for(int j=0;j<12&&h!=0u&&h<=3145728u;j++){
  uint baseAddress=LISTSTART+(h-1u)*3u;
  h=glaze[baseAddress];
  if(uintBitsToFloat(glaze[baseAddress+1u])+.000044<z)tr*=unpackUnorm4x8(glaze[baseAddress+2u]).xyz;
 }
 return tr;
}
vec3 transmissionAt(vec3 p){
#ifdef SURFACE
 vec3 c=shadowCoord(p);
 if(any(greaterThan(abs(c-.5),vec3(.495))))return vec3(1.);
 vec3 tr=vec3(1.);
 if(usedNodes!=0u){
 vec2 s=c.xy*float(shadowMapResolution)-.5;
 ivec2 b=ivec2(floor(s));
 vec2 f=fract(s);
 vec3 a=mix(filteredLayer(b,c.z),filteredLayer(b+ivec2(1,0),c.z),f.x);
 vec3 d=mix(filteredLayer(b+ivec2(0,1),c.z),filteredLayer(b+1,c.z),f.x);
 tr=mix(a,d,f.y);
 }
 float z0=textureLod(shadowtex0,c.xy,0.).r;
 float z1=textureLod(shadowtex1,c.xy,0.).r;
 if(z0+.00007<min(c.z,z1)){
  vec4 t=textureLod(shadowcolor0,c.xy,0.);
  if(t.w>.2&&t.w<.8)tr*=mix(vec3(1.),t.rgb,smoothstep(.0002,.002,c.z-z0));
 }
 return tr;
#else
 return vec3(1.);
#endif
}
vec3 directVisibility(vec3 p,vec3 normal,float sk,bool colour){
#if defined(SURFACE) || defined(END)
#ifdef END
 sk=1.;
#else
 // Exact zero of the skylight gate below, common in caves.
 if(sk<=.025)return vec3(0.);
#endif
 float dist=length(p);
 float horizon=smoothstep(.69,.98,sk);
 float edge=smoothstep(shadowDistance*.76,shadowDistance,dist);
 if(edge>=1.)return vec3(horizon);
 float slope=1.-abs(dot(normal,keyDir()));
 vec3 c=shadowCoord(p+normal*(.014+(.024+.0012*dist)*slope)*(2048./float(shadowMapResolution)));
 if(any(greaterThan(abs(c-.5),vec3(.495))))return vec3(horizon);
 vec3 shade=vec3(0.);
 float radius=1.51;
 vec2 axis=vec2(.84,.54);
#if SHADOW_TAPS >= 9
 // Estimate blocker separation in shadow depth. Small contact kernels
 // keep fence feet attached. Wider filters soften distant leaf shadows.
 float separation=0.,count=0.;
 float turn=6.283185*fract(grain(gl_FragCoord.xy)+framePhase());
 axis=vec2(cos(turn),sin(turn));
 vec2 search=axis;
 for(int j=0;j<6;j++){
  float sampleZ=textureLod(shadowtex1,c.xy+search*(1.+float(j)*.89)/float(shadowMapResolution),0.).r;
 #ifdef SURFACE
  if(colour&&usedNodes!=0u){
   ivec2 b=clamp(ivec2(c.xy*float(shadowMapResolution)+search*(1.+float(j)*.89)),ivec2(0),ivec2(shadowMapResolution-1));
   uint h=glaze[LIGHTHEAD+b.x+b.y*shadowMapResolution];
   if(h>0u&&h<=3145728u)sampleZ=min(sampleZ,uintBitsToFloat(glaze[LISTSTART+(h-1u)*3u+1u]));
  }
#endif
  float diff=c.z-sampleZ;
  if(diff>.00042){separation+=diff;count+=1.;}
  search=mat2(-.737,.676,-.676,-.737)*search;
 }
 float softness=smoothstep(.00032,.008,separation/max(1.,count));
 radius=1.12+softness*3.48*(1.-smoothstep(12.,83.,dist));
#endif
 for(int i=0;i<SHADOW_TAPS;i++){
  vec2 q=axis*sqrt(float(i)/float(SHADOW_TAPS))*radius/float(shadowMapResolution);
  vec2 st=c.xy+q;
  float receiver=c.z-.000065-.00011*slope;
  float open=step(receiver,textureLod(shadowtex1,st,0.).r);
  vec3 filterRGB=vec3(1.);
#ifdef SURFACE
  if(colour&&open>.0&&usedNodes!=0u)
   filterRGB=filteredLayer(ivec2(st*float(shadowMapResolution)),receiver+.000044);
#endif
  shade+=filterRGB*open;
  axis=mat2(-.737,.676,-.676,-.737)*axis;
 }
 vec3 lit=mix(shade/float(SHADOW_TAPS),vec3(horizon),edge)*smoothstep(.025,.35,sk);
#ifdef SURFACE
 if(colour){
  float first=textureLod(shadowtex0,c.xy,0.).r;
  if(first+.00007<min(c.z,textureLod(shadowtex1,c.xy,0.).r)){
   vec4 t=textureLod(shadowcolor0,c.xy,0.);
   if(t.w>.2&&t.w<.8)lit*=mix(vec3(1.),t.rgb,smoothstep(.0002,.002,c.z-first));
  }
 }
#endif
 return lit;
#else
 return vec3(1.);
#endif
}
float sunlight(vec3 p,vec3 normal,float sk){
 return directVisibility(p,normal,sk,false).r;
}
#endif
