// Radiance outside the screen can be approximated by the rendered block grid.
// There is no data behind unloaded chunks. Fade toward the environment there.
vec3 gridReflection(vec3 p,vec3 r,vec3 env,float sky){
#if GRID_STEPS > 0
 if(dot(p,p)>1200.)return env;
 vec3 a=p+fract(cameraPosition)+vec3(origin);
 ivec3 b=ivec3(floor(a)),s=ivec3(sign(r));
 vec3 inv=1./max(abs(r),vec3(.000001));
 vec3 next=mix(fract(a),1.-fract(a),step(vec3(0.),r))*inv;
 vec3 filterRGB=vec3(1.);
 for(int j=0;j<GRID_STEPS;j++){
  int axis=next.x<=next.y&&next.x<=next.z?0:(next.y<=next.z?1:2);
  float t=next[axis];b[axis]+=s[axis];next[axis]+=inv[axis];
  if(!insideGrid(b)||t>24.)break;
  int i=indexOf(b);
  uint k=material(i);
  if(k==0u||k==2u||k==13u)continue;
  vec3 albedo=cellColour(i);
  if(k==3u){filterRGB*=mix(vec3(1.),sqrt(albedo),.42);continue;}
  vec3 n=vec3(0.);n[axis]=-float(s[axis]);
  vec3 hit=p+t*r;
  float edge=max(max(abs(hit.x),abs(hit.z)),abs(hit.y)*2.);
  float opacity=(1.-smoothstep(22.,31.,edge))*(1.-smoothstep(14.,24.,t));
  vec3 lampRGB=fetchLight(i).rgb;
  vec3 c=albedo*(.035+1.44*lampRGB);
#ifdef SURFACE
  float ambientSky=max(sky*.37,rainAccess(hit-n*.04)*.89);
  c+=albedo*ambientSky*(.12+.51*day())*vec3(.68,.84,1.);
#else
  c+=albedo*vec3(.12,.092,.156);
#endif
  c+=albedo*keyColor()*shadowPoint(hit+n*.057)*max(0.,dot(keyDir(),n));
  if(k>=40u)c+=lampRGB*(k==42u?2.1:1.2);
  return mix(env,c*filterRGB,opacity);
 }
#endif
 return env;
}


// The floor is sampled at column centres. Interpolating both height and
// colour avoids large projected steps just below the critical angle.
vec4 bedCell(int i){
 uint h=seabed[i];
 return vec4(unpackUnorm4x8(h).rgb,h==0u?-56.:float(h>>24u)-79.);
}
vec4 bedSample(vec2 p){
 vec2 f=p+63.5;
 ivec2 b=ivec2(floor(f));
 if(any(lessThan(b,ivec2(0)))||any(greaterThan(b,ivec2(126))))return vec4(0.,0.,0.,-56.);
 int i=b.x+b.y*128;
 f=fract(f);
 return mix(mix(bedCell(i),bedCell(i+1),f.x),
            mix(bedCell(i+128),bedCell(i+129),f.x),f.y);
}
vec3 bottomReflection(vec3 p,vec3 r,float sk,vec3 tint){
 vec3 deep=waterPath(vec3(.002),39.,sk,tint);
 float beam=fbm((p.xz+r.xz*(9.+5.*r.y)+cameraPosition.xz)*.285+.046*frameTimeCounter);
 deep*=.78+.55*beam;
#if GRID_STEPS > 0
 if(r.y<-.04){
  vec3 start=p+fract(cameraPosition);
  float previous=0.,t=.77;
  for(int j=0;j<17;j++){
   vec3 candidate=start+r*t;
   if(candidate.y<bedSample(candidate.xz).a){
    for(int k=0;k<4;k++){
     float m=.5*(previous+t);
     vec3 q=start+r*m;
     if(q.y<bedSample(q.xz).a)t=m;else previous=m;
    }
    vec3 b=p+r*t;
    vec3 albedo=bedSample(b.xz+fract(cameraPosition.xz)).rgb;
    float focusLight=1.;
#ifdef CAUSTICS
    focusLight+=focus(projectSun(cameraPosition+b))*.69*exp(-.065*t);
#endif
    vec3 tr=exp(-vec3(.145,.077,.046)*max(0.,p.y-b.y));
    vec3 source=albedo*(vec3(.056,.118,.16)+keyColor()*.46*focusLight)*sk*tr;
    vec3 c=waterPath(source,t,sk,tint);
    return mix(c,deep,.18+.82*smoothstep(13.,40.,t));
   }
   previous=t;t+=.65+.214*t;
   if(t>43.)break;
  }
 }
#endif
 return deep;
}
