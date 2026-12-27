#include "/lib/math.glsl"
#include "/lib/shadow.glsl"
#define READ_GRID
#include "/lib/grid.glsl"
#include "/lib/sky.glsl"
#include "/lib/water.glsl"
uniform sampler2D colortex7,depthtex0,colortex0,colortex2,colortex3;
in vec2 uv;
/* RENDERTARGETS: 0 */
layout(location=0) out vec4 scene;

void main(){
 float z=texture(depthtex0,uv).r;
 vec3 p=viewAt(uv,z);
 float d=length(p);
 vec3 ray=worldRay(p),world=playerAt(p)+cameraPosition;
 vec2 q=uv;
 float t=frameTimeCounter;
 bool submerged=isEyeInWater==1;
 vec4 lastMeter=texelFetch(colortex7,ivec2(0),0);
 float waterState=abs(lastMeter.a-float((frameCounter+1023)%1024))<.25?lastMeter.g:float(submerged);
 float transition=sat(abs(waterState-float(submerged)));
 if(transition>.02){
  q+=transition*vec2(sin(uv.y*31.+t*5.),cos(uv.x*15.-t*3.))*.0017;
 }
 if(submerged)q+=.00062*vec2(sin(24.*uv.y+1.8*t),cos(21.*uv.x+1.6*t))*smoothstep(.3,3.,d);
 float plume=0.;
#if !defined(END)
 // Major light sources below the horizon can heat nearby air. Follow the
 // view segment through the heat channel, including off-screen lava.
 float thermal=max(0.,-textureLod(colortex2,uv,4.).a)*.46;
 float localHeat=0.;
 if(!submerged){
  float traceLen=min(d,25.);
  for(int j=0;j<5;j++){
   float s=(float(j)+.46)/5.;
   vec3 samplePos=playerAt(p*(traceLen*s/max(.001,d)));
   localHeat+=sampleVolume(samplePos-vec3(0.,1.13,0.)).w;
  }
  plume=sat(localHeat*.45+thermal*.43)*smoothstep(.45,6.,d);
#ifdef HEAT_HAZE
  if(plume>.002){
   vec2 flow=vec2(noise2(uv*vec2(39,12)+vec2(.56,-2.7)*t),noise2(uv*vec2(53,14)-vec2(.43,3.4)*t))-.5;
   q+=flow*vec2(.0046,.0024)*plume;
  }
#endif
 }
#endif
 vec3 c=texture(colortex0,clamp(q,vec2(.001),vec2(.999))).rgb;
 float eye=sat(float(eyeBrightnessSmooth.y)/240.);
 float rangeFog=smoothstep(.63,1.,length((world-cameraPosition).xz)/max(24.,far));
 if(submerged){
  float shafts=.0;
  float depth=waterDepth(playerAt(vec3(0.)));
  float surfaceEye=mix(eye,1.,.51*smoothstep(.5,3.,depth));
  float sunFade=exp(-.071*depth)*surfaceEye*(1.-.81*rain());
#if AIR_STEPS > 0
  float start=.36+.28*fract(grain(gl_FragCoord.xy)+framePhase());
  for(int i=0;i<AIR_STEPS;i++){
   vec3 pos=ray*min(30.,d)*(float(i)+start)/float(AIR_STEPS);
   vec3 pt=pos+cameraPosition;
   vec2 proj=projectSun(pt);
   float beam=smoothstep(.29,.81,noise2(proj*.44+t*.107));
   shafts+=shadowPoint(pos)*beam*beam/float(AIR_STEPS);
  }
#endif
#ifdef CAUSTICS
  if(z<1.&&texture(colortex3,uv).a<.92){
   c*=1.+focus(projectSun(world))*day()*sunFade*2.4*exp(-.062*d);
  }
#endif
  float bed=waterDepth(world-cameraPosition);
  c*=mix(vec3(1.),exp(-vec3(.118,.061,.034)*min(bed,24.)),surfaceEye);
  c=waterPath(c,d*.81,surfaceEye*exp(-depth*.033),vec3(.012,.245,.39));
  c+=vec3(.13,.49,.59)*shafts*day()*sunFade*(1.-exp(-.13*d))*(.44+1.57*pow5(sat(dot(ray,keyDir()))));
 }else if(isEyeInWater==2)c=mix(c,vec3(1.32,.145,.009),1.-exp(-3.8*d));
 else{
#ifdef SURFACE
  float heightFog=exp(-max(0.,world.y-67.)*.013);
  float density=.00057+.00069*heightFog+rain()*.0043+lwStorm.z*.0048;
  if(rain()>.02&&z<1.){
   vec3 midAir=mix(cameraPosition,world,.52);
   float bank=textureLod(weatherVolume,midAir*.004+vec3(.01*t,.0,.0),0.).r;
   density*=1.+rain()*(bank-.5)*1.45;
  }
  vec3 aerial=vec3(0.);
#if AIR_STEPS > 0
  float offset=fract(grain(gl_FragCoord.xy)+framePhase());
  float distanceM=min(105.,d);
  for(int i=0;i<AIR_STEPS;i++){
   vec3 pos=ray*distanceM*(float(i)+offset)/float(AIR_STEPS);
   float vis=shadowPoint(pos)*cloudShade(pos+cameraPosition,keyDir());
   vec3 filterLight=vec3(1.);
   if(i<5&&vis>.01)filterLight=transmissionAt(pos);
   aerial+=filterLight*vis/float(AIR_STEPS);
  }
#endif
  vec3 mist=vault(vec3(ray.x,max(0.,ray.y),ray.z),false);
  float amount=1.-exp(-density*min(d,320.)*FOG_GAIN*(.19+.81*eye));
  if(z<1.){
   c=mix(c,mist,mix(amount,1.,rangeFog));
   if(max(cameraPosition.y,world.y)>168.&&eye>.02)
    c=cloudPath(c,ray,uv,d,false);
  }
  float forward=sat(dot(ray,keyDir()));
  float phase=.026+.208*pow5(forward);
  float lowSun=exp(-sq((sunDir().y-.22)*3.45));
  float shaft=(.084+.29*pow5(forward))*lowSun*(1.-.67*rain());
  float forestMist=(1.-smoothstep(.55,1.,eye))*.62+.38;
  c+=keyColor()*shaft*aerial*(1.-exp(-.036*min(44.,d)))*forestMist*FOG_GAIN;
  c+=keyColor()*aerial*phase*(1.-exp(-min(d,100.)*.008))*FOG_GAIN*(.32+.68*eye);
#elif defined(NETHER)
  float smoke=.7;
#if AIR_STEPS > 0
  for(int i=0;i<AIR_STEPS;i++){
   vec3 pos=cameraPosition+ray*min(130.,d)*(float(i)+fract(grain(gl_FragCoord.xy)+framePhase()))/float(AIR_STEPS);
   smoke+=noise3(pos*.068-vec3(.041,.126,0.)*t)*.85/float(AIR_STEPS);
  }
#endif
  float ash=1.-exp(-d*.0092*FOG_GAIN*smoke);
  vec3 hot=vec3(.47,.083,.012)*plume;
  c=mix(c,netherMist()+hot,mix(ash,1.,rangeFog));
#elif defined(END)
  if(z<1.)c=mix(c,vec3(.106,.065,.217),1.-exp(-d*.0055*FOG_GAIN));
#endif
 }
 c+=vec3(.048,.011,.002)*plume;
#ifdef SURFACE
 c=mix(c,c*vec3(.64,.89,1.)+vec3(.016,.064,.073)*(.13+.87*day()),transition*.49);
#endif
 scene=vec4(max(c,vec3(0.)),textureLod(colortex0,uv,0.).a);

}
