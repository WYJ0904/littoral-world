// Camera-snapped lattice, x-major, 64 x 32 x 64. Rebuilt each frame.
layout(std430, binding = 0) buffer LittoralCells {
 uint cell[131072];
 uint lightA[131072];
 uint lightB[131072];
 // Highest rendered, rain-blocking cell in a 128-square column map.
 uint roof[16384];
 uint waterTop[16384];
 uint diffuseA[131072];
 uint diffuseB[131072];
 // Top opaque face below a submerged eye, relative height and albedo.
 uint seabed[16384];
};
const ivec3 origin=ivec3(32,16,32);
bool insideGrid(ivec3 p){return all(greaterThanEqual(p,ivec3(0)))&&all(lessThan(p,2*origin));}
int indexOf(ivec3 p){return p.x+p.y*64+p.z*2048;}
// High byte = material, remaining bytes = representative linear RGB.
uint material(int i){return cell[i] >> 24u;}
vec3 cellColour(int i){return unpackUnorm4x8(cell[i]).rgb;}
bool passable(uint k){return k==0u||k==2u||k==3u||k==10u||k==40u||k==41u||k==45u||k==46u||k==47u||k==48u;}
#ifdef READ_GRID
ivec3 voxel(vec3 p){return ivec3(floor(p+fract(cameraPosition)))+origin;}
float waterDepth(vec3 p){
 vec3 q=p+fract(cameraPosition);
 ivec2 b=ivec2(floor(q.xz))+64;
 if(any(lessThan(b,ivec2(0)))||any(greaterThanEqual(b,ivec2(128))))return 0.;
 return max(0.,float(waterTop[b.x+128*b.y])-511.12-q.y);
}
float rainAccess(vec3 p){
 vec3 block=floor(p+fract(cameraPosition));
 ivec2 b=ivec2(block.xz)+64;
 if(any(lessThan(b,ivec2(0)))||any(greaterThanEqual(b,ivec2(128))))return 1.;
 return float(int(roof[b.x+128*b.y])-512<=int(block.y));
}
// Walk every crossed cell, starting at the eye-side emitter. The first
// segment prevents the hand offset from spawning light beyond a wall.
float handVisibility(vec3 src,vec3 dst){
 vec3 delta=dst-src;
 vec3 a=src+fract(cameraPosition)+vec3(origin);
 ivec3 p=ivec3(floor(a)),endCell=voxel(dst),stepDir=ivec3(sign(delta));
 vec3 inv=1./max(abs(delta),vec3(.000001));
 vec3 next=mix(fract(a),1.-fract(a),step(vec3(0.),delta))*inv;
 float tr=1.,entry=0.;
 for(int j=0;j<25;j++){
  if(!insideGrid(p))break;
  uint k=material(indexOf(p));
  if(k>=33u&&k<=36u){
   // Clip the ray segment inside this voxel against the occupied half.
   float leave=min(1.,min(next.x,min(next.y,next.z)));
   vec2 y=a.y+vec2(entry,leave)*delta.y-(float(p.y)+.5);
   bool bottom=k==33u||k==35u;
   if(bottom?min(y.x,y.y)<-.0001:max(y.x,y.y)>.0001)return 0.;
  }else if(!passable(k)){
   if(k==11u||k==13u)tr*=.52;else return 0.;
  }
  if(k==3u)tr*=.64;
  if(all(equal(p,endCell)))break;
  int axis=next.x<=next.y&&next.x<=next.z?0:(next.y<=next.z?1:2);
  entry=next[axis];
  p[axis]+=stepDir[axis];next[axis]+=inv[axis];
 }
 return tr;
}
vec4 fetchLight(int i){return unpackUnorm4x8(lightA[i]);}
vec4 sampleCell(int i,bool indirect){
 if(indirect)return unpackUnorm4x8(diffuseA[i]);
 return fetchLight(i);
}
vec4 sampleField(vec3 p,bool indirect){
 vec3 f=p+fract(cameraPosition)+vec3(origin)-.5;
 ivec3 b=ivec3(floor(f));
 if(!insideGrid(b)||!insideGrid(b+1))return vec4(0.);
 int i=indexOf(b);
 vec3 a=fract(f);
 vec4 front=mix(mix(sampleCell(i,indirect),sampleCell(i+1,indirect),a.x),mix(sampleCell(i+64,indirect),sampleCell(i+65,indirect),a.x),a.y);
 i+=2048;
 vec4 back=mix(mix(sampleCell(i,indirect),sampleCell(i+1,indirect),a.x),mix(sampleCell(i+64,indirect),sampleCell(i+65,indirect),a.x),a.y);
 vec3 edge=abs((f-vec3(origin))/vec3(origin));
 return mix(front,back,a.z)*(1.-smoothstep(.70,.98,max(edge.x,max(edge.y,edge.z))));
}
vec4 sampleVolume(vec3 p){return sampleField(p,false);}
vec3 lightVolume(vec3 p){return sampleVolume(p).xyz;}
vec3 diffuseVolume(vec3 p){return sampleField(p,true).rgb;}
#endif
