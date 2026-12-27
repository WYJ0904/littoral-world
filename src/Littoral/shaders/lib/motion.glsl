// A tapered displacement shared by terrain and shadow draws. Only the
// top vertices of a fluid block are displaced, never the lower seam.
uniform ivec3 cameraPositionInt;
uniform vec3 cameraPositionFract;
// Interpolate on the original lattice. An extra midpoint on a subdivided
// edge then lands on the same segment as the adjacent unsplit quad.
float latticeWave(vec2 corner,vec3 offset,vec2 k0,vec2 k1,vec2 phase,vec2 amp){
 float r=length(offset);
 float gain=smoothstep(.73,3.5,r)*(1.-smoothstep(49.,121.,r));
 return gain*dot(amp,sin(vec2(dot(corner,k0),dot(corner,k1))+phase));
}
vec3 waveVertex(vec3 rel,inout vec3 face){
 vec3 p=rel+cameraPosition;
 float t=frameTimeCounter;
 float top=smoothstep(.54,.87,fract(p.y+.002));
 float r=length(rel);
 if(top<=0. || r>=123. || WAVE_GAIN<=0.)return rel;
 vec2 pos=vec2(cameraPositionInt.xz)+(cameraPositionFract.xz+rel.xz);
 vec2 primary=vec2(.46,.149),secondary=vec2(-.28,.69);
 vec2 phase=vec2(.88,-1.22)*t;
 vec2 amp=vec2(.014,.008);
#ifdef SURFACE
 // Match the physics field in unshifted coordinates, also in shadow draws.
 // Move the shared top edge of water sides, but keep their vertical normals.
 if(dot(lwSea.xy,lwSea.xy)>.5 && p.y>=62.4 && p.y<=63.3){
  if(lwSea.z<=0.)return rel;
  primary=.36*lwSea.xy;
  secondary=.52*vec2(-lwSea.y,lwSea.x);
  phase=-vec2(1.7,1.25)*lwSea.w;
  amp=vec2(.72,.28)*lwSea.z;
 }
#endif
 amp*=top*min(WAVE_GAIN,1.43);
 vec2 cell0=floor(pos+.001);
 vec2 f=clamp(pos-cell0,0.,1.);
 vec3 q=rel-vec3(f.x,0.,f.y);
 float a=latticeWave(cell0,q,primary,secondary,phase,amp);
 if(f.x>.001)a=mix(a,latticeWave(cell0+vec2(1.,0.),q+vec3(1.,0.,0.),primary,secondary,phase,amp),f.x);
 if(f.y>.001){
  float b=latticeWave(cell0+vec2(0.,1.),q+vec3(0.,0.,1.),primary,secondary,phase,amp);
  if(f.x>.001)b=mix(b,latticeWave(cell0+1.,q+vec3(1.,0.,1.),primary,secondary,phase,amp),f.x);
  a=mix(a,b,f.y);
 }
 rel.y+=a;
 if(abs(face.y)>.5){
  float gain=smoothstep(.73,3.5,r)*(1.-smoothstep(49.,121.,r));
  vec2 slope=amp*gain*cos(vec2(dot(pos,primary),dot(pos,secondary))+phase);
  face.xz-=face.y*(primary*slope.x+secondary*slope.y);
 }
 return rel;
}
vec3 wind(vec3 p,int id,float upper){
 vec3 w=p+cameraPosition;
 if(id==10||id==11||id==12){
  float a=frameTimeCounter*1.85+dot(w.xz,vec2(.65,.33));
  float gust=sin(a)+.38*sin(2.12*a+w.z)+.32*sin(.36*a+w.x);
  float k=(id==11?.028:(id==12?.049:.089)*upper)*(1.+rain()+.89*lwStorm.x+.74*lwStorm.z)*WIND_GAIN;
  vec2 sway=vec2(gust,.61*sin(a+1.3));
#ifdef SURFACE
  if(dot(lwSea.xy,lwSea.xy)>.5){
   float pressure=clamp(lwSea.z*2.17,0.,1.);
   sway=lwSea.xy*(.33+.72*pressure+.67*gust)+vec2(-lwSea.y,lwSea.x)*(.25*sin(a+1.3));
  }
#endif
  p.xz+=k*sway;
 }
 return p;
}
