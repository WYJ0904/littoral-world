#include "/lib/math.glsl"
#include "/lib/sky.glsl"
#include "/lib/water.glsl"
#include "/lib/shadow.glsl"
#define READ_GRID
#include "/lib/grid.glsl"
#include "/lib/trace.glsl"
uniform sampler2D colortex9,colortex8,colortex0,colortex1,colortex2,colortex3,colortex4,depthtex0,depthtex1;
in vec2 uv;
#include "/lib/actor_read.glsl"
/* RENDERTARGETS: 0 */
layout(location=0) out vec4 scene;
float border(vec2 u){vec2 q=min(u,1.-u);return smoothstep(0.,.059,min(q.x,q.y));}
vec3 reflection(vec3 p,vec3 r,vec3 fallback,float sk){
 vec3 hitColour=vec3(0.);
 float confidence=0.;
#if SSR_STEPS > 0
 vec3 dir=mat3(gbufferModelView)*r;
 float inc=max(.091,-p.z*.009);
 float t=inc;
 for(int i=0;i<SSR_STEPS;i++){
  vec3 v=p+dir*t;
  if(v.z>-.08)break;
  vec2 u=uvAt(v);
  if(any(greaterThan(abs(u-.5),vec2(.5))))break;
  float z=textureLod(depthtex1,u,0.).r;
  float dz=viewAt(u,z).z-v.z;
  if(dz>0.&&dz<.23+1.65*inc&&z<1.){
   float low=max(0.,t-inc),high=t;
   for(int j=0;j<4;j++){
    float mid=(low+high)*.5;
    vec3 q=p+dir*mid;
    vec2 b=uvAt(q);
    if(viewAt(b,textureLod(depthtex1,b,0.).r).z>q.z)high=mid;else low=mid;
   }
   u=uvAt(p+dir*high);
   float e=abs(viewAt(u,textureLod(depthtex1,u,0.).r).z-(p+dir*high).z);
   float k=border(u)*(1.-smoothstep(.12,.92+inc*.11,e))*smoothstep(.08,.44,t);
   // Store confidence first. Never enter a second volume walk
   // inside an active traversal of the screen depth buffer.
   vec4 ids=textureGather(colortex1,u,3);
   float code=max(max(ids.x,ids.y),max(ids.z,ids.w));
   float limit=.992;
#ifdef ENTITY_REFLECTIONS
   if(dot(p,p)<576.)limit=.957;
#endif
   confidence=code>limit?0.:k;
   hitColour=textureLod(colortex0,u,0.).rgb;
   break;
  }
  inc*=1.+6.3/float(SSR_STEPS);t+=inc;
 }
#endif
 if(confidence>.98)return hitColour;
 vec3 environment=gridReflection(playerAt(p),r,fallback,sk);
 return mix(environment,hitColour,confidence);
}
void main(){
 vec3 c=texture(colortex0,uv).rgb;
 vec4 a=texture(colortex3,uv);
 float z=texture(depthtex0,uv).r;
 vec3 p=viewAt(uv,z);
 vec3 rel=playerAt(p),world=rel+cameraPosition;
 vec3 ray=worldRay(p);
 vec4 data=texture(colortex1,uv);
 bool layer=a.a>.004;
 if(layer)data=texture(colortex4,uv);
 float sk=layer?data.w:texture(colortex2,uv).a;
 if(sk<0.)sk=-2.-sk;
 vec3 n=normalize(data.xyz*2.-1.);
 if(dot(n,ray)>0.)n=-n;
 float d=length(p);
 bool water=a.a>.93;
 bool movingMetal=!layer&&data.a>.957&&data.a<.972;
 if(layer|| (z<1.&&data.a>.01&&data.a<.972)){
  vec3 coarse=n;
  bool curtain=water&&abs(coarse.y)<.5;
  float spray=0.;
  if(curtain){
   // Columns flow down the vertical tangent, not along the ocean's horizontal swell.
   vec3 across=normalize(cross(coarse,vec3(0.,1.,0.)));
   // Fixed projections keep both streak fields continuous at corners.
   float flowY=world.y+frameTimeCounter*5.6;
   float stream=noise2(vec2((world.x+world.z)*1.75,flowY*.21));
   float silk=noise2(vec2((world.x-world.z)*3.22+stream,flowY*.34+1.6*frameTimeCounter));
   float fine=1.-smoothstep(48.,153.,d);
   n=normalize(n+across*(stream-.5)*.24+vec3(0.,(silk-.5)*.15*fine,0.));
   spray=smoothstep(.36,.83,mix(stream,silk,.42*fine))*(.52+.48*fine);
  }
  if(water&&abs(n.y)>.5){
   vec2 s=seaSlope(world.xz,d);
   float strength=mix(.36,1.,smoothstep(.01,.155,abs(ray.y)))*mix(.29,1.,smoothstep(.68,.987,abs(coarse.y)));
   if(isEyeInWater==1)strength*=-mix(.49,.86,smoothstep(.09,2.6,d));
   n=normalize(n+vec3(s.x,0.,s.y)*strength);
  }
  vec3 r=reflect(ray,n);
  if(water&&coarse.y>.8&&isEyeInWater==0)r=normalize(vec3(r.x,max(.014,r.y),r.z));
  vec3 env=vault(r,false)*(.025+.975*sk*sk);
#ifdef SURFACE
  if(r.y>.012){
   float cl=cloudField(world+r*max(0.,(197.-world.y)/r.y));
   env=mix(env,vec3(.89,.90,.95)*(.035+.94*day())*sk*sk,.58*cl*smoothstep(.012,.19,r.y));
  }
#endif
  env*=mix(.23,1.,smoothstep(-.24,.025,r.y));
  bool interior=water&&isEyeInWater==1;
  if(interior)env=bottomReflection(rel,r,sk,lin(a.rgb));
  vec3 reflected=interior&&d<.94?env:reflection(p+(mat3(gbufferModelView)*coarse)*.055,r,env,sk);
  if(interior)reflected=mix(env,reflected,.54*smoothstep(.94,4.,d));
  if(water)reflected=mix(reflected,env,smoothstep(44.,137.,d));
#ifdef SURFACE
  // A soft reflected silhouette, intersected along the water reflection ray.
  // This is a bounded approximation to Tempest's volumetric funnel.
  if(water&&!curtain&&!interior&&lwStorm.x>.002&&r.y>0.){
   vec3 delta=world-lwCell.xyz;
   float path=clamp(-dot(delta.xz,r.xz)/max(.002,dot(r.xz,r.xz)),0.,172.);
   vec3 q=delta+r*path;
   float h=sat((q.y+3.)/79.);
   vec2 axis=vec2(8.*h*h+3.3*sin(h*5.+lwCell.w*.43)*h,5.*sin(h*3.-lwCell.w*.36)*h);
   float width=4.2+5.*h+22.*sq(sq(h))+2.*sin(h*PI);
   float shadow=(1.-smoothstep(.54,1.54,length(q.xz-axis)/width))*smoothstep(1.,6.,path)*(1.-smoothstep(66.,89.,q.y));
   reflected=mix(reflected,vec3(.035,.054,.076)*(.33+.67*day()),lwStorm.x*shadow*.82);
  }
#endif
  if(!movingMetal)
   reflected=includeActors(reflected,rel,coarse,n,ray,water,!layer&&data.a>.08&&data.a<.64&&wetness>.015&&coarse.y>.89,layer?(water?.54:.72):data.a);
  float grazing=pow5(1.-sat(-dot(n,ray)));
  if(layer){
   float zb=texture(depthtex1,uv).r;
   float thick=max(0.,length(viewAt(uv,zb))-d);
   vec2 off=(mat3(gbufferModelView)*(n-(water?.85:0.)*coarse)).xy;
   vec2 q=uv+off*(a.a>.78?.0045:.009)*min(thick*.38,1.)*border(uv)/max(1.,d*.076);
   if(water){
    // Refract in world space. Limit the excursion where there is no
    // off-screen background to sample and reject silhouettes in front.
    vec3 refr=refract(ray,n,isEyeInWater==1?1.333:.7502);
    float travel=min(thick,4.+d*.16);
    vec3 projected=p+mat3(gbufferModelView)*refr*travel;
    vec2 delta=uvAt(projected)-uv;
    float strength=isEyeInWater==1?.44:.48;
    q=uv+delta*(strength*border(uv)/max(1.,length(delta)*6.));
    q=clamp(q,pixel(),1.-pixel());
   }
   float back=texture(depthtex1,q).r;
   if(back<=z||(water&&texture(colortex3,q).a<.92&&length(q-uv)>.003)){q=uv;back=zb;}
   vec3 bottom=viewAt(q,back);
   thick=max(0.,length(bottom)-d);
   vec3 through=texture(colortex0,q).rgb;
   float fresnel=mix(water?.027:.065,1.,grazing);
   if(water&&coarse.y>.8)fresnel=max(fresnel,.92*(1.-smoothstep(.008,.119,abs(ray.y))));
   if(water){
    // Near a shallow bed, bound isolated reflected sky patches from
    // steep facets. Leave the horizon, underwater view and falls intact.
    float shallow=0.;
    if(!curtain&&isEyeInWater==0){
     shallow=(1.-smoothstep(.28,1.6,thick))*smoothstep(.09,.26,-ray.y)*(1.-smoothstep(12.,28.,d));
     fresnel=mix(fresnel,min(fresnel,.21),shallow);
    }
    vec4 glassBehind=textureLod(colortex8,q,0.);
    if(glassBehind.a>.5)through*=exp(-.67*glassBehind.rgb);
    if(isEyeInWater!=1){
#ifdef CAUSTICS
     vec3 b=playerAt(bottom)+cameraPosition;
     float caustic=focus(projectSun(b))*sk*day()*(1.-rain());
     through*=1.+caustic*1.94*exp(-.106*thick)*(1.-smoothstep(22.,65.,d));
#endif
     float depth=max(0.,world.y-(playerAt(bottom)+cameraPosition).y);
     through*=mix(vec3(1.),exp(-vec3(.084,.042,.025)*depth),sk);
     through=waterPath(through,thick,sk,lin(a.rgb));
    }else{
     // Broaden the water-to-air critical angle near the eye, where a
     // small angular error would otherwise stretch an entire shoreline.
     float blur=mix(.067,.025,smoothstep(.1,3.,d));
     fresnel=max(fresnel,1.-smoothstep(.661-blur,.661+blur,-dot(n,ray)));
    }
    float glint=sat(dot(r,keyDir()));
    float vis=sunlight(rel,coarse,sk);
    if(isEyeInWater==0)reflected+=keyColor()*vis*(15.*pow(glint,560.)+.88*pow(glint,48.))*(1.-.81*shallow);
    else reflected=waterPath(reflected,min(3.,thick*.28),sk,lin(a.rgb));
    // When a wave crosses the near plane, fade its reflected component
    // over a short vertical interval. Retain the grazing band at the rim.
    float boundary=(curtain?0.:1.)*(1.-smoothstep(.01,.34,d*abs(ray.y)));
    float lens=boundary*smoothstep(.054,.34,abs(ray.y));
    if(isEyeInWater==1)fresnel*=1.-.83*lens;
    else fresnel*=1.-.61*lens;
    c=mix(through,reflected,fresnel);
    if(curtain && isEyeInWater==0){
     vec3 foam=mix(vec3(.045,.185,.236),vec3(.52,.78,.84),spray)*(.072+sk*(.11+.84*day()));
     float contact=(1.-smoothstep(.025,.36,thick))*(1.-smoothstep(12.,42.,d));
     c=mix(c,foam,.19+.20*spray+.14*contact);
    }
#ifdef SURFACE
    // At lens height, a single horizon pixel can straddle multiple
    // displaced crests. Converge open water to its grazing sky radiance.
    if(isEyeInWater==0&&coarse.y>.8&&abs(ray.y)<.012){
     float openWater=smoothstep(.81,.99,float(eyeBrightnessSmooth.y)/240.);
     float horizon=1.-smoothstep(.0016,.012,abs(ray.y));
     vec3 farRay=normalize(vec3(ray.x,.021,ray.z));
     c=mix(c,vault(farRay,false),horizon*openWater*.93);
    }
#endif
   }else if(a.a>.58){
    vec4 layers=texture(colortex8,uv);
    vec3 filterRGB=layers.a>.5?exp(-layers.rgb*.79):mix(a.rgb,vec3(1.),.21);
    if(isEyeInWater==0&&thick>.08){
     vec4 fluid=textureLod(colortex9,uv,0.);
     float path=0.,skyPath=sk,entry=d;
     if(fluid.a>.5&&fluid.x+.025>=d){
      entry=fluid.x;
      path=max(0.,d+thick-entry);
      skyPath=fluid.y;
     }else if(d<28.){
      // A water face against a full block may be culled by the game.
      // Check both sides of the boundary against local water columns.
      float enter=1.13/max(.18,-dot(n,ray));
      vec3 samplePos=rel+ray*enter;
      float h=waterDepth(samplePos);
      if(h>.01&&h<22.&&waterDepth(rel-ray*.09)<.01){
       entry=d+enter;
       path=max(0.,thick-enter);
       if(ray.y>.01)path=min(path,h/ray.y);
      }
     }
     if(path>.01){
      path=min(path,22.);
      // Trace the length actually inside water. A sky depth behind a
      // small tank must not imply an ocean-sized optical thickness.
      if(entry<29.){
       float stepLen=path/16.;
       float liquid=0.;
       for(int j=0;j<16;j++){
        vec3 pos=rel+ray*(entry-d+(float(j)+.5)*stepLen);
        if(waterDepth(pos)>.0)liquid+=stepLen;
       }
       path=liquid;
      }
      through=waterPath(through,path,skyPath,vec3(.01,.22,.41));
     }
    }
#ifdef SURFACE
    // A foreground pane must not discard the aerial distance to an
    // opaque background. Keep a small tank clear but fade distant coasts.
    if(thick>26.){
     float actualFar=max(32.,far);
     float horizontal=length((mat3(gbufferModelViewInverse)*bottom).xz);
     float haze=smoothstep(.39,1.08,horizontal/actualFar)*smoothstep(26.,87.,thick);
     vec3 horizon=vault(normalize(vec3(ray.x,max(0.,ray.y),ray.z)+vec3(.0001)),false);
     through=mix(through,horizon,.88*haze);
    }
#endif
    through*=filterRGB;
    bool thin=a.a>.78;
    float rim=sat((a.a-(thin?.791:.675))/.092);
    bool blackout=max(a.r,max(a.g,a.b))<.12;
    fresnel=mix(blackout?.22:(thin?.103:.142),.91,grazing)+.013*clamp(layers.a-1.,0.,3.);
    float glint=sat(dot(r,keyDir()));
    reflected+=keyColor()*sunlight(rel,coarse,sk)*4.1*pow(glint,460.);
    reflected*=1.14;
    through=mix(through,mix(a.rgb,vec3(.82,.91,.97),.39)*(.14+.48*sk),.38*rim);
    c=mix(through,reflected,fresnel);
   }else c=mix(c,lin(a.rgb)*(.23+sk),sat((a.a-.01)/.46));
  }else{
   float k=movingMetal?.645:data.a;
   vec3 tint=mix(vec3(1.),sqrt(c/(luma(c)+.02)),smoothstep(.25,.44,k));
   float weight=k*(.44+.54*grazing);
   if(k>.64)weight=k*(.66+.24*grazing);
   c=mix(c,reflected*tint,weight);
  }
 }
 scene=vec4(c,reflectedDistance);
}
