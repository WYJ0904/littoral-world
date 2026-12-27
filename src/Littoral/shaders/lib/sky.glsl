// Biome fog colours are supplied already blended by the client.
vec3 netherMist(){
 vec3 f=max(fogColor,vec3(.002));
 vec3 hue=f/max(.042,max(f.r,max(f.g,f.b)));
 float blue=smoothstep(.45,.79,hue.b);
 float warped=blue*smoothstep(.38,.85,hue.r)*(1.-smoothstep(.25,.68,hue.g));
 vec3 tone=mix(vec3(.245,.055,.023),hue*vec3(.24,.225,.26),.78);
 tone=mix(tone,vec3(.029,.176,.168),warped*.93);
 return tone+vec3(.006,.009,.016);
}
uniform int moonPhase;
float stars(vec3 r,float scale){
 vec3 s=r*scale;
 vec3 i=floor(s);float rnd=hash21(i.xy+19.3*i.z);
 vec3 p=fract(s)-.5;
 return smoothstep(.974,1.,rnd)*exp(-dot(p,p)*32.);
}
// Approximate optical path, wavelength-dependent extinction and forward scatter.
vec3 vault(vec3 r,bool detail){
#ifdef NETHER
 return netherMist();
#elif defined(END)
 vec3 neb=vec3(.009,.004,.025);
 if(detail){
  vec2 q=r.xz/(abs(r.y)+.43)+r.y*.36;
  float gas=fbm(q*3.+.003*frameTimeCounter);
  float band=abs(r.y+.24*r.x-.21*r.z+.24*(gas-.55));
  float veil=exp(-band*7.)*sq(gas+.1);
  neb+=mix(vec3(.19,.046,.39),vec3(.048,.23,.36),smoothstep(.32,.81,gas))*veil;
  neb+=vec3(.31,.117,.59)*exp(-band*36.)*fbm(q*13.);
  neb+=vec3(.71,.79,1.45)*(stars(r,185.)+.58*stars(r,317.));
 }
 return neb;
#else
 vec3 s=sunDir();
 float h=max(r.y,0.),mu=dot(r,s),a=day();
 float path=1./sqrt(h*h+.025);
 vec3 tr=exp(-vec3(.132,.297,.626)*path);
 vec3 ray=vec3(.205,.51,1.42)*(1.-tr)*(.76+.24*mu*mu);
 float dusk=exp(-sq((s.y-.031)*4.26));
 float toward=sat(.52+.48*mu);
 float rim=exp(-h*6.86);
 vec3 horizon=mix(vec3(.505,.752,1.04),vec3(1.61,.52,.157),dusk*(.13+.87*toward*toward));
 vec3 c=mix(ray,horizon,.87*rim)*mix(.40,1.,smoothstep(.0,.42,s.y));
 vec3 night=vec3(.003,.009,.028)+vec3(.019,.031,.065)*rim;
 c=mix(night,c,a);
 c+=vec3(1.67,.366,.044)*dusk*exp(-h*5.)*(.071+.92*pow5(toward));
 c+=vec3(.196,.032,.086)*dusk*exp(-sq((h-.179)*5.8))*(.4+.6*toward);
 float solar=smoothstep(-.15,.071,s.y);
 vec3 glare=mix(vec3(2.93,.741,.17),vec3(1.43,1.36,1.32),smoothstep(.057,.43,s.y));
 c+=solar*glare*(.024/(.026+4.8*(1.-mu))+.063*pow5(sat(mu)));
 c+=vec3(.021,.056,.15)*(.052/(.031+4.*(1.+mu)));
 if(detail){
  vec3 band=normalize(vec3(.34,.44,.83));
  float dust=exp(-abs(dot(band,r))*9.)*fbm(r.xz*4.+r.y);
  c+=(1.-a)*smoothstep(.015,.32,h)*(vec3(.82,.86,1.)*(stars(r,236.)+.47*stars(r,414.))+vec3(.036,.028,.062)*dust);
  float disc=1.-smoothstep(.022,.024,length(r-s));
  float moon=1.-smoothstep(.029,.031,length(r+s));
  float phase=float(moonPhase)*.25*PI;
  vec3 right=normalize(cross(s,vec3(0.,1.,0.)));
  float mx=dot(r,right)/.030;
  float mz=sqrt(max(0.,1.-sq(length(r+s)/.030)));
  moon*=.038+.962*smoothstep(-.024,.024,mz*cos(phase)-mx*sin(phase));
  c+=smoothstep(-.055,.005,r.y)*(disc*mix(vec3(9.,3.46,.58),vec3(13.,11.,8.3),smoothstep(.03,.38,s.y))+moon*vec3(1.28,1.65,2.31));
 }
 c=mix(c,vec3(.267,.348,.457)*(.13+.87*a)*(.92+.08*h),rain()*.91);
 c=mix(c,vec3(.68,.39,.19)*(.12+.88*a),lwStorm.z*(.43+.39*rim));
 return c+vec3(.36,.57,.93)*lwStorm.w*(.57+.43*h);
#endif
}
// Weather and density move together. Vertical taper keeps broad cloud bases
// and a broken, eroded top. The cheaper density also drives self-shadows.
vec3 advect(vec3 p){
#ifdef SURFACE
 if(dot(lwSea.xy,lwSea.xy)>.5)
  return p-vec3(lwSea.x,.0,lwSea.y)*(1.69*frameTimeCounter);
#endif
 return p+vec3(1.62,.0,.48)*frameTimeCounter;
}
uniform sampler3D weatherVolume;
float cloudCover(vec2 p){
 return .68*noise2(p*.00465)+.32*noise2(p*.0114+37.);
}
float cloudBody(vec3 q){
 float profile=smoothstep(168.,182.,q.y)*(1.-smoothstep(195.,246.,q.y));
 vec4 f=textureLod(weatherVolume,q*vec3(.00297,.00324,.00297),0.);
 float weather=cloudCover(q.xz);
 float n=.44*weather+.32*f.r+.17*f.g+.07*f.b;
 return sat((n-.435+.147*rain()-.257*(1.-profile))*6.8)*profile;
}
float cloudField(vec3 p){
 vec3 q=advect(p);
 float base=cloudBody(q);
 if(base<.003)return 0.;
 vec3 curl=vec3(.043,frameTimeCounter*.0017,.39);
 vec4 a=textureLod(weatherVolume,q*.011+curl,0.);
 vec4 b=textureLod(weatherVolume,q.zxy*.038-curl,0.);
 float erosion=dot(a,vec4(.09,.43,.19,.10))+dot(b.gb,vec2(.133,.057));
 float density=base+(.51-erosion)*.98-.167;
 return smoothstep(.012,.82,density);
}
float cloudShade(vec3 p,vec3 l){
#if CLOUD_STEPS > 0
 vec3 q=advect(p+l*max(0.,(191.-p.y)/max(.11,l.y)));
 float cover=cloudCover(q.xz);
 return 1.-.47*smoothstep(.399,.716,cover)*(1.-smoothstep(180.,220.,p.y));
#else
 return 1.;
#endif
}
vec3 cloudPath(vec3 c,vec3 r,vec2 uv,float endDistance,bool openSky){
#if defined(SURFACE) && CLOUD_STEPS > 0
 if(max(cameraPosition.y,cameraPosition.y+r.y*endDistance)<=168.||
    min(cameraPosition.y,cameraPosition.y+r.y*endDistance)>=246.)return c;
 vec3 l=keyDir();
 float lowSun=exp(-sq((sunDir().y-.038)*4.26));
 float towards=sat(dot(r,sunDir()));
 float haze=lowSun*(.19+.81*towards);
 float sunlit=smoothstep(-.146,.03,sunDir().y);
 vec3 glow=mix(vec3(.78,.91,1.24),vec3(1.57,.582,.211),haze);
 if(openSky&&r.y>.01&&cameraPosition.y<320.){
  vec2 q=(cameraPosition.xz+r.xz*(328.-cameraPosition.y)/max(.028,r.y)+frameTimeCounter*vec2(3.,.38))*.0023;
  q.x+=.54*noise2(q*1.5);
  float cirrus=fbm(q*vec2(2.6,7.8)+.51*fbm(q*4.9));
  c=mix(c,glow*(.033+.97*sunlit),.238*smoothstep(.49,.822,cirrus)*smoothstep(.02,.31,r.y)*(1.-rain()));
 }
 float planeY=(r.y<0.?-1.:1.)*max(.0001,abs(r.y));
 float t0=(168.-cameraPosition.y)/planeY,t1=(246.-cameraPosition.y)/planeY;
 float start=max(0.,min(t0,t1)),finish=min(max(t0,t1),endDistance);
 if(finish<=start)return c;
 float inside=1.-smoothstep(32.,240.,start);
 float visible=max(inside,smoothstep(.038,.237,abs(r.y)));
 if(visible<.001)return c;
 // Near the cloud, resolve the in-scattering before the first terrain hit.
 float extent=min(finish-start,mix(1770.,260.,inside));
 float stride=extent/float(CLOUD_STEPS),tr=1.;
 vec3 sum=vec3(0.);
 float mu=sat(dot(l,r));
 float phase=.264+.53*pow5(mu)+.52*pow(sat(mu),36.);
 vec3 ambientCloud=mix(vec3(.011,.019,.045),vec3(.235,.327,.506),sunlit);
 vec3 key=mix(vec3(.066,.102,.178),mix(vec3(3.81,3.48,3.11),vec3(4.22,1.39,.384),lowSun),sunlit);
 key*=1.-.8*rain();
 float j=fract(grain(floor(uv*vec2(viewWidth,viewHeight)))+framePhase())*.84+.08;
 for(int i=0;i<CLOUD_STEPS;i++){
  vec3 p=cameraPosition+r*(start+(float(i)+j)*stride);
  float d=cloudField(p);
  if(d>.002){
   vec3 q=advect(p);
   float tau=.84*cloudField(p+l*4.4)+1.31*cloudBody(q+l*12.)+1.57*cloudBody(q+l*27.)+.92*cloudBody(q+l*47.);
   float vis=exp(-tau);
   float altitude=smoothstep(170.,214.,p.y);
   vec3 scatter=ambientCloud*(.58+altitude*.88)*(1.-.34*rain());
   scatter+=key*(vis*phase*1.24+.096*exp(-tau*.32))*(1.-exp(-1.18-2.5*d));
   scatter+=vec3(.19,.038,.023)*haze*sunlit;
   float localPath=start+(float(i)+j)*stride;
   float extinction=mix(.052,.162,smoothstep(0.,68.,localPath));
   float opacity=1.-exp(-d*stride*extinction);
   sum+=tr*opacity*scatter;
   tr*=1.-opacity;
   if(tr<.017)break;
  }
 }
 c=mix(c,sum+c*tr,visible*.992);
#endif
 return c;
}

vec3 skyView(vec3 r,vec2 uv){
 return cloudPath(vault(r,true),r,uv,1770.,true);
}
