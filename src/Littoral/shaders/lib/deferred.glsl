#include "/lib/math.glsl"
#include "/lib/sky.glsl"
uniform sampler2D colortex0,colortex1,colortex2,depthtex0;
const bool colortex2MipmapEnabled = true;
in vec2 uv;
/* RENDERTARGETS: 0 */
layout(location=0) out vec4 target;
void main(){
 float z=texture(depthtex0,uv).r;
 vec3 p=viewAt(uv,z);
 if(z>=1.){target=vec4(skyView(worldRay(p),uv),1.);return;}
 vec3 rgb=texture(colortex0,uv).rgb;
 vec3 n=mat3(gbufferModelView)*(texture(colortex1,uv).xyz*2.-1.);
 float g=fract(grain(gl_FragCoord.xy)+framePhase());
 vec2 d=vec2(cos(g*6.28),sin(g*6.28));
#if AO_TAPS > 0
 float ao=0.;
 for(int i=0;i<AO_TAPS;i++){
  float r=(float(i)+.48)/float(AO_TAPS);
  vec2 q=uv+d*pixel()*(1.5+r*min(48.,viewHeight*.86/(-p.z)));
  vec3 l=viewAt(q,textureLod(depthtex0,q,0.).r)-p;
  ao+=max(0.,dot(l,n)/max(.001,length(l))-.11)/(1.+2.3*dot(l,l));
  d=mat2(-.737,.676,-.676,-.737)*d;
 }
 rgb*=max(.51,1.-1.45*ao/float(AO_TAPS));
#endif
#if BOUNCE_TAPS > 0
 vec3 bounce=vec3(0.);
 for(int i=0;i<BOUNCE_TAPS;i++){
  float r=(float(i)+.63)/float(BOUNCE_TAPS);
  float rad=3.+r*r*min(viewHeight*.52,viewHeight*5./max(-p.z,.1));
  vec2 q=uv+d*pixel()*rad;
  vec3 l=viewAt(q,textureLod(depthtex0,q,0.).r)-p;
  vec3 e=textureLod(colortex2,q,max(0.,log2(rad)-.85)).rgb;
  float fall=(.12+.88*sat(dot(n,l)/max(.001,length(l))))*sq(sat(1.-length(l)*.14));
  bounce+=e*fall*step(0.,min(min(q.x,q.y),min(1.-q.x,1.-q.y)));
  d=mat2(-.737,.676,-.676,-.737)*d;
 }
 rgb+=min(bounce*(4.4/float(BOUNCE_TAPS)),vec3(2.))*sqrt(max(rgb,vec3(.018)));
#endif
 target=vec4(rgb,1.);
}
