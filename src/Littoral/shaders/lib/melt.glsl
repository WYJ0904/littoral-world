// Cooled islands follow a warped flow. Vertical faces carry the same thermal
// pattern downwards. Keep the atlas' animated luminance as a fine-scale term.
float bankCooling(vec3 rel){
 ivec3 b=voxel(rel);
 if(!insideGrid(b-1)||!insideGrid(b+1))return 0.;
 vec2 f=fract(rel.xz+fract(cameraPosition.xz));
 int i=indexOf(b);
 vec2 mask=vec2(1.);
 uint a=material(i-1),c=material(i+1),d=material(i-2048),e=material(i+2048);
 if(a!=42u&&!passable(a))mask.x=f.x;
 if(c!=42u&&!passable(c))mask.x=min(mask.x,1.-f.x);
 if(d!=42u&&!passable(d))mask.y=f.y;
 if(e!=42u&&!passable(e))mask.y=min(mask.y,1.-f.y);
 float fade=1.-smoothstep(20.,30.,max(max(abs(rel.x),abs(rel.z)),abs(rel.y)*2.));
 return fade*(1.-smoothstep(.0,.57,min(mask.x,mask.y)));
}
vec3 molten(vec3 world,vec3 n,vec3 base,float dist){
 float t=frameTimeCounter;
 // A continuous oblique projection wraps from the crest onto all sides.
 // Never select a different noise axis for each triangle of a steep quad.
 vec2 p=world.xz+vec2(.35,-.29)*(world.y+t*.16);
 float top=smoothstep(.08,.72,abs(n.y));
 float edge=top*bankCooling(world-cameraPosition-vec3(0.,.04,0.));
 vec2 curl=vec2(noise2(p*.64+.044*t),noise2(p.yx*.52-.035*t))-.5;
 vec2 q=p+curl*.97;
 float hot=fbm(q*.81-t*.016);
 if(top>0.&&dot(n.xz,n.xz)>.000625){
  float crustFlow=currentNoise(q*.81,n.xz*sign(n.y)*(1.-.86*edge)*1.35,t*.16);
  hot=mix(hot,crustFlow,.17*top*smoothstep(.025,.31,length(n.xz)));
 }
 float veins=abs(noise2(q*1.51+t*.029)-.49);
 float fine=1.-smoothstep(18.,72.,dist);
 float cracks=(1.-smoothstep(.014,.077,veins))*(.38+.62*fine);
 float v=hot+.16*cracks+.05*(base.g-.50)+.07*(noise2(q*6.8)-.5)*fine;
 v-=edge*(.09+.10*noise2(q*3.4))+.047*(1.-top);
 float core=smoothstep(.57,.9,v);
 float skin=smoothstep(.245,.55,v);
 vec3 crust=vec3(.137,.019,.009)*(.65+.7*base.g);
 vec3 glow=mix(vec3(1.16,.083,.007),vec3(2.64,.39,.019),smoothstep(.35,.7,v));
 glow+=core*vec3(1.25,.68,.105);
 return mix(crust,glow,skin)*(.88+.17*base.g);
}
