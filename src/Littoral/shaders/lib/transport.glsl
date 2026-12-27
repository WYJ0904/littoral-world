#include "/lib/grid.glsl"
#ifdef CLEAR_GRID
#include "/lib/mirrors.glsl"
#include "/lib/glazing.glsl"
#endif
layout(local_size_x=8, local_size_y=4, local_size_z=4) in;
const ivec3 workGroups = ivec3(8,8,16);
vec4 readCell(int i){
#ifdef FROM_B
 return unpackUnorm4x8(lightB[i]);
#else
 return unpackUnorm4x8(lightA[i]);
#endif
}
vec3 lampColor(uint k){
 if(k==41u)return vec3(.025,.57,1.);
 if(k==42u)return vec3(1.,.265,.044);
 if(k==49u)return vec3(.54,.098,.012);
 if(k==43u)return vec3(1.,.706,.282);
 if(k==44u)return vec3(.31,.93,1.);
 if(k==45u)return vec3(.87,.69,1.);
 if(k==46u)return vec3(.62,.019,.012);
 if(k==47u||k==48u)return vec3(.61,.114,1.);
 return vec3(1.,.39,.071);
}
void main(){
 ivec3 b=ivec3(gl_GlobalInvocationID);
 int i=indexOf(b);
#ifdef CLEAR_GRID
 if(i==0)usedNodes=0u;
 if(i<16384){roof[i]=0u;waterTop[i]=0u;seabed[i]=0u;}
 cell[i]=0u;
 lightA[i]=0u;
 lightB[i]=0u;
#else
 uint k=material(i);
 vec4 c=vec4(0.);
 if(k>=40u)c=vec4(lampColor(k),k==42u?1.:0.);
 else if((passable(k)||k==11u||k==13u)&&insideGrid(b-1)&&insideGrid(b+1)){
  vec4 a=readCell(i-1),d=readCell(i+1),e=readCell(i-64),f=readCell(i+64),g=readCell(i-2048),h=readCell(i+2048);
  vec4 peak=max(max(max(a,d),max(e,f)),max(g,h));
  c=.633*peak+.035*(a+d+e+f+g+h);
  if(k==3u)c.rgb*=mix(vec3(.18),sqrt(cellColour(i)),.8);
  if(k==11u||k==13u)c*=.51;
 }
#ifdef FROM_B
 lightA[i]=packUnorm4x8(c);
#else
 lightB[i]=packUnorm4x8(c);
#endif
#endif
}
