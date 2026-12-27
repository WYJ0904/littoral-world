#include "/lib/math.glsl"
uniform sampler2D colortex0,colortex3,colortex6,colortex7,depthtex0;
uniform mat4 gbufferPreviousModelView,gbufferPreviousProjection;
uniform vec3 previousCameraPosition;
in vec2 uv;
/* RENDERTARGETS: 6,5 */
layout(location=0) out vec4 history;
layout(location=1) out vec4 highlights;
// Use a bounded luminance range for blending and limit colour separately.
vec3 encodeLight(vec3 c){
 c/=1.+luma(c);
 return vec3(dot(c,vec3(.25,.5,.25)),.5*(c.r-c.b),dot(c,vec3(-.25,.5,-.25)));
}
vec3 decodeLight(vec3 y){
 vec3 c=max(vec3(0.),vec3(y.x+y.y-y.z,y.x+y.z,y.x-y.y-y.z));
 return c/max(.004,1.-luma(c));
}
// Reconstruct history at subpixel motion, keeping negative lobes small.
// Bilinear centre plus four cardinal taps of a separable cubic kernel.
vec3 cubicHistory(vec2 q){
 vec2 size=vec2(viewWidth,viewHeight);
 vec2 centre=floor(q*size-.5)+.5;
 vec2 f=q*size-centre;
 vec2 a=-.42*f*(1.-f)*(1.-f),b=-.42*f*f*(1.-f);
 vec2 m=1.-a-b;
 vec2 blend=(f+a-2.*b)/m;
 vec2 t=(centre+blend)/size;
 vec2 left=(centre-1.)/size,right=(centre+2.)/size;
 vec3 sum=textureLod(colortex6,t,0.).rgb*m.x*m.y;
 sum+=textureLod(colortex6,vec2(left.x,t.y),0.).rgb*a.x*m.y;
 sum+=textureLod(colortex6,vec2(right.x,t.y),0.).rgb*b.x*m.y;
 sum+=textureLod(colortex6,vec2(t.x,left.y),0.).rgb*m.x*a.y;
 sum+=textureLod(colortex6,vec2(t.x,right.y),0.).rgb*m.x*b.y;
 return max(vec3(0.),sum/(1.-(a.x+b.x)*(a.y+b.y)));
}
void main(){
 float z=texture(depthtex0,uv).r;
 // Reproject the pixel centre, not the shifted sample. Otherwise even
 // a still camera recursively blurs the history by a fraction of a pixel.
 vec3 p=viewAt(uv+jitter(),z);
 bool sky=z>=1.;
 vec4 value=texture(colortex0,uv);
 vec3 current=value.rgb;
 bool actor=value.a>.002&&!sky;
 if(actor)p*=1.+value.a/max(.001,length(p));
 vec3 c=current;
#ifdef TEMPORAL_AA
 vec3 shift=cameraPosition-previousCameraPosition;
 vec3 last=sky?mat3(gbufferPreviousModelView)*worldRay(p):(gbufferPreviousModelView*vec4(playerAt(p)+shift,1.)).xyz;
 vec4 clip=gbufferPreviousProjection*vec4(last,1.);
 vec2 q=.5+.5*clip.xy/max(.00001,clip.w);
 vec4 meta=texelFetch(colortex7,ivec2(0),0);
 bool consecutive=abs(meta.a-float((frameCounter+1023)%1024))<.25;
 if(consecutive&&frameCounter>1&&clip.w>.001&&dot(shift,shift)<16.&&all(lessThan(abs(q-.5),vec2(.4995)))){
  vec4 prior=texture(colortex6,q);
  float disocclusion=abs((actor?-prior.a-2.:prior.a)-length(last));
  float trust=sky?float(abs(prior.a+1.)<.2):1.-smoothstep(.043,.113+.018*length(last),disocclusion);
  float motion=length((q-uv)/pixel());
  // Stable silhouettes alternate foreground and background coverage.
  // Never keep this allowance after movement or a camera cut.
  bool changed=actor!=(prior.a< -1.5);
  if(!changed)trust=max(trust,.93*(1.-smoothstep(.03,.68,motion)));
  else trust*=.11;
  if(trust>.001){
   vec3 lo=vec3(1.e3),hi=vec3(-1.e3),mu=vec3(0.),m2=vec3(0.);
   for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++){
    vec3 x=encodeLight(textureLod(colortex0,uv+pixel()*vec2(i,j),0.).rgb);
    lo=min(lo,x);hi=max(hi,x);mu+=x;m2+=x*x;
   }
   mu/=9.;
   vec3 sigma=sqrt(max(m2/9.-mu*mu,vec3(0.)));
   vec3 span=sigma*1.64+vec3(.0017,.0008,.0008);
   lo=max(lo,mu-span);hi=min(hi,mu+span);
   vec3 old=encodeLight(motion>.025?cubicHistory(q):prior.rgb),now=encodeLight(current);
   vec3 bounded=clamp(old,lo,hi);

   float confidence=.952-.123*smoothstep(.1,3.,motion)-.11*smoothstep(5.,26.,motion);
   if(actor)confidence=min(confidence,.755);
   // Thin features alternating coverage should converge. Local colour
   // changes outside this envelope cannot be explained by camera motion.
   float reaction=smoothstep(.028,.126,length(old-bounded));
   confidence*=1.-.71*reaction;

   if(texture(colortex3,uv).a>.92)confidence=min(.73,confidence);
   if(abs(meta.g-float(isEyeInWater==1))>.52)confidence*=.12;
   c=decodeLight(mix(now,bounded,trust*confidence));
  }
 }
#endif
 history=vec4(c,sky?-1.:(actor?-2.-length(p):min(3000.,length(p))));
 float lum=luma(c);
 highlights=vec4(max(vec3(0.),c-.87)*.72,log2(clamp(lum,.012,3.8)));
}
