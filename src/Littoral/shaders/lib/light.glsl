uniform bool isRightHanded;
uniform int heldItemId,heldItemId2,heldBlockLightValue,heldBlockLightValue2;
vec3 lamp(int id){
 if(id==41)return vec3(.06,.79,1.63);
 if(id==42)return vec3(1.48,.245,.031);
 if(id==43)return vec3(1.0,.77,.37);
 if(id==44)return vec3(.52,1.,.94);
 if(id==45)return vec3(.90,.73,1.12);
 if(id==46)return vec3(1.22,.036,.012);
 if(id==47)return vec3(.84,.14,1.45);
 if(id==48)return vec3(.52,.32,1.04);
 return vec3(1.12,.474,.14);
}
vec3 ggx(vec3 n,vec3 v,vec3 l,float rough,vec3 f0){
 vec3 h=normalize(l+v);
 float nv=max(.02,dot(n,v)),nl=sat(dot(n,l)),nh=sat(dot(n,h));
 float a2=sq(sq(rough)),k=sq(rough+1.)*.125;
 float dist=a2/(PI*sq(sq(nh)*(a2-1.)+1.));
 vec3 F=f0+(1.-f0)*pow5(1.-sat(dot(h,v)));
 return F*(dist*.25*nl)/(mix(nv,1.,k)*mix(nl,1.,k));
}
vec3 inHand(vec3 p,vec3 n,int id,int level,float side,
            vec3 v,vec3 f0,float rough,inout vec3 highlights){
 if(level<1 && (id<40||id>48))return vec3(0.);
 float power=level>0?float(level):((id==41||id==46)?9.:14.);
 if(dot(p,p)>sq(.77*power+1.5))return vec3(0.);
 vec3 eye=playerAt(vec3(0.));
 vec3 source=playerAt(vec3(side*.34,-.31,-.48));
 if(handVisibility(eye,source)<.01)source=eye;
 vec3 l=source-p;
 float r=length(l);
 float f=sq(sat(1.-r/(.77*power)))/(1.+.19*r*r);
 if(f<=.0001)return vec3(0.);
 float tr=handVisibility(source,p+n*.045);
 vec3 radiance=HAND_GAIN*tr*lamp(id)*f*(power*.19);
 vec3 dir=l/max(r,.001);
 if(rough<.61){
  vec3 brdf=ggx(n,v,dir,max(.31,rough),f0);
  highlights+=radiance*(brdf/(1.+brdf*.73))*.68;
 }
 return radiance*(.22+.78*sat(dot(n,dir)));
}
// Estimate a broad area-light direction from neighbouring voxel radiance.
// Do not use this on smooth glass, where a sharp image is expected.
vec3 nearGloss(vec3 p,vec3 n,vec3 v,vec3 f0,float rough,vec3 radiance){
 ivec3 b=voxel(p+n*.52);
 if(!insideGrid(b-1)||!insideGrid(b+1))return vec3(0.);
 int i=indexOf(b);
 vec3 g=vec3(luma(fetchLight(i+1).rgb-fetchLight(i-1).rgb),
             luma(fetchLight(i+64).rgb-fetchLight(i-64).rgb),
             luma(fetchLight(i+2048).rgb-fetchLight(i-2048).rgb));
 float power=length(g);
 if(power<.009)return vec3(0.);
 vec3 dir=normalize(g/power+.21*n);
 vec3 response=ggx(n,v,dir,max(.315,rough+.091),f0);
 return radiance*(response/(1.+.59*response))*smoothstep(.01,.18,power);
}
vec3 ambient(vec3 n,float sk){
#ifdef NETHER
 return vec3(.133,.113,.132)+netherMist()*(.29+.21*n.y);
#elif defined(END)
 return mix(vec3(.108,.074,.19),vec3(.22,.205,.39),n.y*.5+.5);
#else
 vec3 skylight=mix(vec3(.065,.098,.189),vec3(.48,.657,.949),day());
 skylight*=mix(1.,.71,rain());
 skylight*=mix(vec3(1.),vec3(.78,.642,.778),exp(-sq((sunDir().y-.084)*4.7)));
 vec3 earth=mix(vec3(.039,.04,.076),vec3(.38,.304,.218),day());
 return vec3(.021,.023,.034)+mix(earth,skylight,sat(.56+.52*n.y))*sk*sk;
#endif
}
