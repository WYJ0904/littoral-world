#include "/lib/mirrors.glsl"
float reflectedDistance=0.;
vec3 includeActors(vec3 bg,vec3 pos,vec3 face,vec3 normal,vec3 ray,bool water,bool puddle,float priority){
#ifndef ENTITY_REFLECTIONS
 return bg;
#else
 vec3 a=abs(face);
 int axis=a.x>a.y?(a.x>a.z?0:2):(a.y>a.z?1:2);
 float d=pos[axis];
 if(abs(d)>24.||a[axis]<.89)return bg;
 if(water&&axis==1)d=floor(d+fract(cameraPosition.y))+.875-fract(cameraPosition.y);
 int code=planeCode(axis,d);
 // One nomination per 4x4 group. A glossy face takes precedence
 // over the weak sheen of a much larger damp or stone surface.
 if(priority<.035)return bg;
 if(((int(gl_FragCoord.x)|int(gl_FragCoord.y))&3)==0)
  atomicAdd(votes[code],uint(1.+6.*clamp(priority,0.,1.)));
 int slot=-1;
 for(int i=0;i<4;i++)if(selected[i]==code)slot=i;
 if(slot<0)return bg;
 vec2 u=uv;
 if(water||puddle){
  vec3 virtualRay=reflect(ray,normal);
  virtualRay[axis]*=-1.;
  vec2 bend=uvAt(mat3(gbufferModelView)*virtualRay)-uv;
  u+=clamp(bend,vec2(-.17),vec2(.17))*(water?.445:.29);
 }
 ivec2 size=min(captureSize,ivec2(shadowMapResolution));
 ivec2 px=ivec2(floor(u*vec2(size)));
 if(any(lessThan(px,ivec2(0)))||any(greaterThanEqual(px,size)))return bg;
 uint value=reflectedTexels[slot*captureStride+px.x+px.y*captureSize.x];
 if(value==0xffffffffu)return bg;
 float gap=float(value>>20u)/127.9;
 vec3 dir=worldRay(viewAt(u,.5));dir[axis]*=-1.;
 float path=gap/max(.02,abs(dir[axis]));
 vec3 bias=vec3(0.);bias[axis]=-sign(d)*.052;
 if(path>.16&&handVisibility(pos+bias,pos+dir*max(.055,path-.09))<.01)return bg;
 vec3 c=vec3((value>>14u)&63u,(value>>7u)&127u,value&127u)/vec3(63.,127.,127.);
 reflectedDistance=path;
 return lin(c/.77);
#endif
}
