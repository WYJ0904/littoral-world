#include "/lib/math.glsl"
#include "/lib/mirrors.glsl"
uniform sampler2D gtexture;
in vec2 actorUV,actorLM;
in vec3 actorNormal,actorPos;
in vec4 actorTint;
flat in int capture;
/* RENDERTARGETS: 0 */
layout(location=0) out vec4 outShadow;
void main(){
 vec4 base=texture(gtexture,actorUV)*actorTint;
 if(base.a<.15)discard;
 if(capture<0){outShadow=vec4(1.);return;}
 ivec2 px=ivec2(gl_FragCoord.xy);
 if(any(greaterThanEqual(px,captureSize)))discard;
 int code=selected[capture],axis=code>>10;
 float h=planeDistance(code);
 float dist=abs(h-actorPos[axis]);
 if((h-actorPos[axis])*h<=0.||dist>=32.)discard;
 vec3 n=normalize(actorNormal+vec3(0.,.00001,0.));
 vec3 ambientLight=vec3(.23,.18,.28);
#ifdef SURFACE
 ambientLight=vec3(.038,.041,.054)+mix(vec3(.069,.098,.176),vec3(.70,.735,.83),day())*actorLM.y*(1.-rain()*.35);
#endif
 vec3 shading=ambientLight+.39*keyColor()*max(dot(n,keyDir()),0.)+vec3(1.,.6,.31)*actorLM.x*actorLM.x;
 vec3 c=sqrt(max(lin(base.rgb)*shading,vec3(0.)));
 uvec3 bits=uvec3(clamp(c*.77,0.,1.)*vec3(63.,127.,127.)+.5);
 uint value=(uint(dist*127.9)<<20u)|(bits.r<<14u)|(bits.g<<7u)|bits.b;
 atomicMin(reflectedTexels[capture*captureStride+px.x+px.y*captureSize.x],value);
 discard;
}
