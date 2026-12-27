#include "/lib/math.glsl"
#include "/lib/shadow.glsl"
#include "/lib/sky.glsl"
#include "/lib/water.glsl"
#define READ_GRID
#include "/lib/grid.glsl"
#include "/lib/light.glsl"
#include "/lib/melt.glsl"
uniform sampler2D gtexture;
// Iris MOVING_BLOCK uses ProgramId.Block even with TERRAIN vertex format.
#if defined(TERRAIN) || defined(ENTITY) || defined(BLOCK_ENTITY)
#define ATLAS_PBR
uniform sampler2D normals;
uniform sampler2D specular;
#endif
#if SURFACE_PARALLAX > 0 && defined(TERRAIN) && !defined(TRANSPARENT)
flat in vec4 quadUV;
#endif
uniform vec4 entityColor;
uniform float alphaTestRef;
uniform int biome_precipitation;
in vec2 tex,lightmap;
in vec4 tint;
in vec3 rel,normalW;
flat in int mid;
#ifdef TRANSPARENT
in vec3 restNormal;
flat in int glassKind;
flat in vec2 centreUV;
bool joined(ivec3 b){
 int i=paneIndex(b);
 if(i<0)return true;
 uint tag=glaze[i];
 return tag==uint(glassKind)||(tag==0u&&any(greaterThan(abs(b),ivec3(58,28,58))));
}
float outerRim(vec3 p,vec3 n){
 vec3 q=p+fract(cameraPosition)-normalize(normalW)*.024;
 ivec3 b=ivec3(floor(q));
 vec3 f=fract(q);
 float edge=1.;
 for(int i=0;i<3;i++){
  if(abs(n[i])>.55)continue;
  ivec3 v=ivec3(0);v[i]=1;
  if(!joined(b-v))edge=min(edge,f[i]);
  if(!joined(b+v))edge=min(edge,1.-f[i]);
 }
 float width=max(.003,min(.042,length(p)*.00071));
 return 1.-smoothstep(.016-width,.026+width,edge);
}
/* RENDERTARGETS: 3,4,8,9 */
layout(location=0) out vec4 layer;
layout(location=1) out vec4 surface;
layout(location=2) out vec4 optical;
layout(location=3) out vec4 fluid;
#elif defined(FORWARD)
/* RENDERTARGETS: 0 */
layout(location=0) out vec4 color;
#else
/* RENDERTARGETS: 0,1,2 */
layout(location=0) out vec4 color;
layout(location=1) out vec4 geo;
layout(location=2) out vec4 emit;
#endif
void main(){
#ifdef BASIC
 vec4 base=tint;
#else
 vec4 base=texture(gtexture,tex)*tint;
#endif
#if defined(PARTICLE) && defined(SURFACE)
 // The vanilla suspended-water sprite writes an opaque square and depth.
 // Isolate its quantized tint in the particle pass, preserving bubbles,
 // breaking effects, status particles, and the rain layer.
 if(distance(tint.rgb,vec3(.4,.4,.7))<.009)discard;
#endif
 vec3 n=normalW;
 if(dot(n,n)<.01)n=cross(dFdx(rel),dFdy(rel));
 n=normalize(n+vec3(0.,.000001,0.));
 vec3 v=normalize(gbufferModelViewInverse[3].xyz-rel);
 if(dot(n,v)<0.)n=-n;
 float sk=lightmap.y,bl=lightmap.x;
#ifdef ATLAS_PBR
 // Use the atlas UV frame including flipped and rotated quads.
 vec4 sMap=texture(specular,tex);
 vec4 nMap=texture(normals,tex);
 // Surface stores opaque specular data. Reject missing atlases, including
 // Iris's all-zero fallback on ordinary block entities and unpainted tiles.
 bool mapped=sMap.g>.005 && sMap.a>.96 && mid!=1 && mid!=42 && mid!=47 &&
             textureSize(specular,0)==textureSize(gtexture,0) &&
             textureSize(normals,0)==textureSize(gtexture,0);
#ifdef ENTITY
 // Both falling blocks and block displays use the block atlas. Exclude skins.
 mapped=mapped && mid==53;
#endif
 vec3 faceN=n;
 float slopeFilter=0.;
 vec2 du=dFdx(tex),dv=dFdy(tex);
 vec3 px=dFdx(rel),py=dFdy(rel);
 vec3 T=px*dv.y-py*du.y,B=py*du.x-px*dv.x;
 float handed=sign(du.x*dv.y-du.y*dv.x);
 T-=faceN*dot(T,faceN);B-=faceN*dot(B,faceN);
 if(mapped && min(dot(T,T),dot(B,B))>1e-27){
  T=normalize(T)*handed;
  B=normalize(B)*handed;
  vec2 atlas=vec2(textureSize(gtexture,0));
  float footprint=length((abs(du)+abs(dv))*atlas);
  slopeFilter=smoothstep(1.5,9.,footprint);
  float range=length(rel);
#if SURFACE_PARALLAX > 0 && defined(TERRAIN) && !defined(TRANSPARENT)
  // Only opaque, rectangular block faces. Bound the entire ray inside
  // this quad, including a guard for filtered taps at the chosen mip.
  vec2 extent=quadUV.zw;
  vec2 room=(extent-abs(tex-quadUV.xy))*atlas;
  float margin=min(room.x,room.y)-2.-2.*footprint;
  float facing=dot(faceN,v);
  if((mid==0 || (mid>=20 && mid<=32)) && base.a>.995 && margin>0. &&
     all(greaterThan(extent*atlas,vec2(23.))) && footprint<2.5 && range<10. && facing>.20){
   float fadeUV=(1.-smoothstep(5.,10.,range))*(1.-smoothstep(1.,2.5,footprint))
                *smoothstep(.20,.45,facing)*smoothstep(0.,4.,margin);
   // LabPBR's full alpha range is 1/4 block. Surface uses the top 27%.
   vec2 ray=-vec2(dot(v,T),dot(v,B))*extent*(.135*fadeUV*float(SURFACE_PARALLAX)/100./facing);
   ray*=min(1.,margin/max(.001,length(ray*atlas)));
   float gap=(1.-nMap.a)/.27;
   float hit=0.;
   for(int i=1;i<=6 && gap>0.;i++){
    float u=float(i)/6.;
    float nextGap=(1.-textureGrad(normals,tex+ray*u,du,dv).a)/.27-u;
    hit=nextGap>0.?u:u+nextGap/max(.00001,gap-nextGap)/6.;
    gap=nextGap;
   }
   vec2 shifted=tex+ray*clamp(hit,0.,1.);
   vec4 albedo=textureGrad(gtexture,shifted,du,dv);
   if(albedo.a>.995){
    base.rgb=albedo.rgb*tint.rgb;
    nMap=textureGrad(normals,shifted,du,dv);
    sMap=textureGrad(specular,shifted,du,dv);
   }
  }
#endif
  vec2 slope=nMap.rg*2.-1.;
  float zN=sqrt(max(.22,1.-dot(slope,slope)));
  float fade=(1.-smoothstep(7.,31.,range))*(1.-smoothstep(2.5,11.,footprint));
  n=normalize(faceN*zN+SURFACE_NORMAL*fade*(T*slope.x+B*slope.y));
 }
#endif
 vec3 w=rel+cameraPosition;
#ifdef TRANSPARENT
 optical=vec4(0.);
 fluid=vec4(0.);
 if(mid==1){
  // Sodium supplies a shared normal for both triangles of a fluid quad.
  // Use it before wind displacement so waves cannot generate currents.
  vec3 plane=normalize(restNormal+vec3(0.,.000001,0.));
  if(plane.y<0.)plane=-plane;
  float grade=length(plane.xz);
  float current=smoothstep(.035,.21,grade)*smoothstep(.32,.68,plane.y);
  if(current>.001){
   vec2 along=plane.xz/max(.001,grade);
   vec2 across=vec2(-along.y,along.x);
   vec2 drift=along*(.65+grade*1.75);
   float run=currentNoise(w.xz*3.2,drift*3.2,frameTimeCounter)-.5;
   float curl=currentNoise(w.xz*1.7,drift*1.7,frameTimeCounter)-.5;
   float fade=1.-smoothstep(13.,47.,length(rel));
   vec2 s=along*(.18*curl)+across*(.14*run);
   // Keep the real silhouette but soften slopes in the optical normal.
   // A single back-facing facet would reflect the entire sky at grazing.
   vec3 opticalN=normalize(vec3(plane.x*.24,1.,plane.z*.24));
   if(dot(n,opticalN)<0.)n=-n;
   n=normalize(mix(n,opticalN,current*.91)+vec3(s.x,0.,s.y)*(current*fade*.69));
   if(dot(n,v)<0.)n=-n;
  }
  layer=vec4(max(tint.rgb,vec3(.04)),1.);
  // Retain water hit and skylight even when glass is drawn over it.
  fluid=vec4(length(rel-gbufferModelViewInverse[3].xyz),sk,n.y,1.);
 }else if(mid==2||mid==3){
  vec3 tr=transmission(glassKind,textureLod(gtexture,centreUV,0.).rgb);
  float rim=outerRim(rel,n);
  float scale=glassKind>=80?.67:1.;
  optical=vec4(-log(max(tr,vec3(.012)))*scale,1.);
  layer=vec4(tr,.675+.092*rim+(glassKind>=80?.116:0.));
 }else{
  if(base.a<.01)discard;
  layer=vec4(base.rgb,.01+.46*base.a);
 }
 surface=vec4(n*.5+.5,sk);
#else
 if(base.a<max(.004,alphaTestRef))discard;
#ifdef ENTITY
 base.rgb=mix(base.rgb,entityColor.rgb,entityColor.a);
#endif
 // The block atlas is RGBA8_UNORM. Decode tinted albedo once and leave
 // the normal, height, occlusion and material data in their native space.
 vec3 a=lin(base.rgb);
#ifdef ATLAS_PBR
 if(mapped){
  vec3 c=clamp(base.rgb,0.,1.);
  a=mix(c/12.92,pow((c+.055)/1.055,vec3(2.4)),step(vec3(.04045),c));
 }
#endif
#ifdef TERRAIN
 // Use derivatives of the atlas texels already sampled for this fragment.
 // Estimate the local tangent-plane slope, limiting it on silhouettes and
 // distant mip levels. Smooth block faces remain smooth.
 vec3 gx=dFdx(rel),gy=dFdy(rel);
 float tone=luma(a);
 float dx=dFdx(tone),dy=dFdy(tone);
 vec3 perturb=gx*dx/max(.00006,dot(gx,gx))+gy*dy/max(.00006,dot(gy,gy));
 perturb-=n*dot(perturb,n);
 float strength=mid==30?.014:(mid==31?.008:(mid>=20&&mid<=26?.009:.012));
 if(!mapped&&(mid==0||mid==30||mid==31||mid==32||(mid>=20&&mid<=26))&&lightmap.y+lightmap.x>.004){
  float fade=1.-smoothstep(5.,23.,length(rel));
  n=normalize(n-perturb*strength*fade/max(1.,length(perturb)*.27));
 }
#endif
#if defined(PARTICLE) && defined(SURFACE)
 // Suppress saturated blue on the small vanilla rain splashes.
 if(rain()>.1&&base.b>base.r*1.9&&base.b>base.g*1.32)
  a=mix(a,vec3(.25,.35,.46),rain()*.69);
#endif
 float rough=.84,metal=0.,reflectivity=0.,f=.037;
 bool leaf=(mid==10||mid==11||mid==12);
 if(mid==20||mid==13){rough=.29;metal=.88;reflectivity=.834;}
 if(mid==21){rough=.21;metal=.95;reflectivity=.913;}
 if(mid==22){rough=.37;metal=.79;reflectivity=.751;}
 if(mid==23){rough=.46;metal=.82;reflectivity=.28;}
 if(mid==24||mid==25){rough=mid==24?.16:.23;f=mid==24?.17:.10;reflectivity=.23;}
 if(mid==26){rough=.69;metal=.26;reflectivity=.08;}
 if(mid==30||mid==33||mid==34){rough=.91;f=.022;}
 if(mid==31){rough=.57;f=.055;reflectivity=.05;}
 if(mid==2||mid==3){rough=.12;reflectivity=.25;}
 // The atlas itself provides subtle grain variation. No external maps needed.
 float relief=luma(a);
 rough=clamp(rough*(1.13-.24*relief),.105,.97);
 if(metal>.0)reflectivity*=.896+.131*sqrt(relief);
 float puddle=0.;
#ifdef ATLAS_PBR
 if(mapped){
  // Littoral ggx() squares perceptual roughness internally.
  // Surface dielectrics use low F0. Mixed ore/oxide mip texels must not
  // become high-index mirrors as the integer conductor code is filtered.
  metal=smoothstep(.49,229.5/255.,sMap.g);
  f=sMap.g>.24?.04:clamp(sMap.g,.008,.14);
  rough=clamp(1.-sMap.r,mix(.285,.19,metal),.97);
  a*=mix(.76,1.,nMap.b);
  // Suppress subpixel glints as the normal atlas averages away relief.
  rough=max(rough,mix(.105,.32,slopeFilter));
  float distanceFade=smoothstep(12.,54.,length(rel));
  rough=max(rough,mix(.105,mix(.51,.31,metal),distanceFade));
  reflectivity=mix(smoothstep(.06,.16,f)*.092,clamp(.92-rough*.69,.14,.785),metal);
  reflectivity*=1.-distanceFade*mix(.72,.29,metal);
#ifdef TERRAIN
  // Two continuous world-space scales break up identical rock/snow tiles.
  if(mid==0||mid==32||mid==30||mid==31){
   float field=noise3(w*.10)*.66+noise3(w*.033)*.34-.5;
   a*=1.+field*.14*(1.-metal);
   rough=clamp(rough+field*.073*(1.-metal),.19,.97);
  }
#endif
 }
#endif
#if defined(SURFACE) && defined(TERRAIN)
 float film=max(wetness,.38*lwStorm.x+.91*lwStorm.y);
 if(!leaf&&mid<40&&sk>.84&&film>.005&&biome_precipitation==1){
  float wet=sat(film*WET_GAIN)*smoothstep(.84,.995,sk)*rainAccess(rel-faceN*.035);
  float retention=(mid==30||mid==33||mid==34)?.64:(mid==32?.24:1.);
  float pool=fbm(w.xz*.42)+wet*.215;
  if(mapped){
   pool+=min(.09,(1.-nMap.a)*.56);
   // Blue values above 64 describe scattering, not porosity.
   if(sMap.b<=64.5/255.)retention*=1.-.35*sat(sMap.b*255./64.);
  }
  puddle=wet*retention*smoothstep(.738,.858,pool)*smoothstep(.86,.99,faceN.y);
  a*=1.-.29*wet*(1.-metal);
  rough=mix(rough,min(.29,rough),wet*retention*.79);
  rough=mix(rough,.105,puddle);
  reflectivity=max(reflectivity,wet*.008+puddle*.49);
  if(puddle>.03){
   n=normalize(mix(n,faceN,.96*puddle));
   if(rain()>.01&&length(rel)<31.){
    vec2 wave=drops(w.xz)*(1.-smoothstep(12.,31.,length(rel)));
    n=normalize(n+vec3(wave.x,0.,wave.y)*puddle*.125);
   }
  }
 }
#endif
 vec3 l=keyDir();
 float nl=sat(dot(n,l));
 vec3 visibility=directVisibility(rel,n,sk,true);
#ifdef SURFACE
 if(sk>.025)visibility*=cloudShade(w,l);
#endif
 float diffuse=leaf?.38+.62*abs(dot(n,l)):nl;
 vec3 ambientTerm=ambient(n,sk);
#ifdef SURFACE
 ambientTerm+=vec3(.26,.44,.77)*lwStorm.w*sk*sk*(.54+.46*n.y);
#endif
 if(INDIRECT_GAIN>0.&&dot(rel,rel)<2304.){
  vec3 radiance=diffuseVolume(rel+n*.54);
  ambientTerm+=radiance*INDIRECT_GAIN*(.61-.48*max(0.,n.y));
 }
 vec3 torch=vec3(1.46,.737,.321)*bl*bl*(.46+.84*bl);
 vec3 local=vec3(0.);
 if(bl>.01||mid>=40||length(rel)<25.)local=lightVolume(rel+n*.52);
 float intensity=max(local.r,max(local.g,local.b));
 vec3 chroma=local/max(.0001,intensity);
 float colorWeight=smoothstep(.006,.114,intensity);
 torch=mix(torch,chroma*(bl*bl*1.03+intensity*1.09),colorWeight);
#ifdef END
 // Crystals have no vanilla block-light level.
 torch+=local*vec3(1.15,.69,1.22);
#endif
 vec3 f0=mix(vec3(f),mix(a,sqrt(a),.38),metal);
#ifdef ATLAS_PBR
 if(mapped && sMap.g>=229.5/255.){
  int metalID=int(sMap.g*255.+.5);
  vec3 conductor=metalID==230?vec3(.56,.57,.58):metalID==231?vec3(.97,.80,.33):metalID==234?vec3(.95,.64,.54):a;
  f0=mix(conductor,a,.34);
 }
#endif
 vec3 localSpec=vec3(0.);
 if(intensity>.021&&rough<.60)localSpec=nearGloss(rel,n,v,f0,rough,local);
 float handSign=isRightHanded?1.:-1.;
 vec3 handheld=inHand(rel,n,heldItemId,heldBlockLightValue,handSign,v,f0,rough,localSpec);
 handheld+=inHand(rel,n,heldItemId2,heldBlockLightValue2,-handSign,v,f0,rough,localSpec);
 vec3 direct=keyColor()*visibility;

 vec3 rgb=localSpec+a*(ambientTerm+torch+handheld+direct*diffuse)*mix(1.,.45,metal);
 vec3 sunGloss=ggx(n,v,l,rough,f0);
#ifdef ATLAS_PBR
 if(mapped)sunGloss/=1.+sunGloss*mix(1.2,.37,max(metal,puddle));
#endif
 rgb+=min(sunGloss,vec3(3.6))*direct;
 rgb+=f0*(.18+.32*pow5(1.-sat(dot(n,v))))*(sk+.42*bl)*(1.-rough);
#ifdef END
 rgb+=vec3(.036,.061,.134)*pow5(1.-sat(dot(n,v)))*(.43+.57*visibility);
#endif
 if(leaf)rgb+=a*direct*.24*pow5(sat(-dot(v,l)));
 vec3 source=vec3(0.);
 if(mid>=40&&mid<=48){
  float mask=smoothstep(.20,.72,max(base.r,max(base.g,base.b)));
  if(mid==42||mid==48)mask=.42+.58*mask;
  if(mid==40||mid==41)mask*=smoothstep(.26,.63,max(base.g,base.b));
  source=lamp(mid)*mask*(mid==42?1.68:1.93);
  rgb+=source*(.34+.72*a);
 }
#ifdef TERRAIN
 if(mid==42){
  rgb=molten(w,faceN,base.rgb,length(rel));
  source=rgb*.79;
 }
 if(mid==49){
  source=vec3(1.32,.24,.032)*smoothstep(.35,.79,base.r)*smoothstep(.06,.4,base.g);
  rgb=a*(ambientTerm+.26*torch+direct*diffuse)+source;
 }
#endif
#ifdef BLOCK_ENTITY
 if(mid==47){
  // Sample a distant directional field and nearer drifting layers on
  // camera-relative rays. Using true world rays keeps perspective stable.
  vec3 look=-v;
  float t=frameTimeCounter;
  vec3 direction=normalize(look+vec3(.037*cos(t*.18),.015*sin(t*.15),.0));
  vec2 plane=vec2(direction.x+.32*direction.z,direction.z+.4*direction.y);
  vec3 haze=textureLod(weatherVolume,direction*.51+vec3(.0,.007*t,.0),0.).rgb;
  float stream=abs(haze.x-.44)+.17*abs(haze.z-.58);
  float veil=exp(-stream*14.);
  rgb=vec3(.015,.009,.051)+vec3(.076,.043,.282)*haze.y;
  rgb+=mix(vec3(.22,.051,.55),vec3(.026,.53,.55),haze.z)*veil*1.65;
  rgb+=vec3(.65,1.21,2.04)*(stars(direction,83.)+.63*stars(look,167.));
  rgb+=vec3(.12,.028,.20)*sq(fbm(plane*24.+t*.028));
  source=vec3(.31,.083,.92)*(.36+veil);
 }
#endif
#ifdef GLOW
 rgb+=a*2.;source+=a*2.;
#endif
#ifdef WEATHER
 rgb=mix(a,vec3(.30,.42,.52),.47)*(.12+day()*.85);
 base.a*=.29;
#endif
#ifdef HAND
 rgb=max(rgb,a*.33);
#endif
 color=vec4(rgb,base.a);
#ifndef FORWARD
 // Reserve the top two material codes for screen-space intersections.
 // The eye-space hand is not a second copy of a world-space weapon.
#ifdef HAND
 reflectivity=1.;
#elif defined(ENTITY)
 // 246 is reserved for a reflective moving block. Normal entity code 251
 // cannot enter the reflection pass and would make Surface metals look matte.
 reflectivity=mapped&&metal>.5?246./255.:251./255.;
#elif defined(BLOCK_ENTITY)
 if(mapped&&metal>.5)reflectivity=246./255.;
#endif
 geo=vec4(n*.5+.5,reflectivity);
 emit=vec4(source,sk);
#ifdef TERRAIN
 // Negative alpha identifies actual lava, while preserving its skylight.
 if(mid==42)emit.a=-2.-sk;
#endif
#endif
#endif
}
