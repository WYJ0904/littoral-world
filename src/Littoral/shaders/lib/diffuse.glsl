#include "/lib/math.glsl"
#define TRANSPORT_STAGE
#include "/lib/shadow.glsl"
#include "/lib/grid.glsl"
layout(local_size_x=8,local_size_y=4,local_size_z=4) in;
const ivec3 workGroups = ivec3(8,8,16);
// Inject light reflected by the six adjacent block faces into the air.
// Subsequent sweeps spread that radiance through connected empty cells.
// This is a short-range diffuse approximation, not path tracing.
#ifdef INJECT
vec3 face(int i,vec3 n,vec3 p,vec3 lightDir,vec3 skyLight,vec3 blockLight){
 uint k=material(i);
 if(passable(k)||k>=40u)return vec3(0.);
 vec3 energy=blockLight;
 float nl=max(0.,dot(n,lightDir));
#ifndef NETHER
 if(nl>.001)energy+=skyLight*nl*shadowPoint(p-.44*n);
#endif
 return cellColour(i)*energy;
}
#else
vec3 neighbour(int i){
#ifdef FROM_B
 return unpackUnorm4x8(diffuseB[i]).rgb;
#else
 return unpackUnorm4x8(diffuseA[i]).rgb;
#endif
}
#endif
void main(){
 ivec3 b=ivec3(gl_GlobalInvocationID);
 int i=indexOf(b);
 uint k=material(i);
 vec3 result=vec3(0.);
 if(INDIRECT_GAIN>0.&&passable(k)&&insideGrid(b-1)&&insideGrid(b+1)){
#ifdef INJECT
  vec3 point=vec3(b-origin)+.5-fract(cameraPosition);
  vec3 lightDir=keyDir();
  vec3 skyLight=keyColor()*.45;
  vec3 blockLight=unpackUnorm4x8(lightA[i]).rgb*.73;
  const vec3 x=vec3(1.,0.,0.),y=vec3(0.,1.,0.),z=vec3(0.,0.,1.);
  result=face(i-1,x,point,lightDir,skyLight,blockLight)+face(i+1,-x,point,lightDir,skyLight,blockLight)
        +face(i-64,y,point,lightDir,skyLight,blockLight)+face(i+64,-y,point,lightDir,skyLight,blockLight)
        +face(i-2048,z,point,lightDir,skyLight,blockLight)+face(i+2048,-z,point,lightDir,skyLight,blockLight);
#else
  vec3 m=neighbour(i);
  vec3 a=neighbour(i+1),c=neighbour(i-1),d=neighbour(i+64),e=neighbour(i-64),f=neighbour(i+2048),g=neighbour(i-2048);
  vec3 peak=max(max(max(a,c),max(d,e)),max(f,g));
  result=max(m,.368*peak+.078*(a+c+d+e+f+g));
  if(k==3u)result*=mix(vec3(.24),sqrt(cellColour(i)),.73);
#endif
 }
#ifdef FROM_B
 diffuseA[i]=packUnorm4x8(vec4(result,0.));
#else
 diffuseB[i]=packUnorm4x8(vec4(result,0.));
#endif
}
