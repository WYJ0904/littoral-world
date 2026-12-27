#include "/lib/math.glsl"
uniform sampler2D colortex6,colortex5,colortex7,depthtex0;
uniform float nightVision,blindness,darknessFactor,darknessLightFactor;

in vec2 uv;
/* RENDERTARGETS: 0 */
layout(location=0) out vec4 displayColor;
vec3 halo(float level){
 vec2 o=exp2(level)*pixel()*.62;
 return .25*(textureLod(colortex5,uv+o,level).rgb+textureLod(colortex5,uv-o,level).rgb+
 textureLod(colortex5,uv+vec2(o.x,-o.y),level).rgb+textureLod(colortex5,uv+vec2(-o.x,o.y),level).rgb);
}
void main(){
 vec3 c=texture(colortex6,uv).rgb;
#if defined(TEMPORAL_AA) && defined(EDGE_AA)
 vec2 p=pixel();
 vec3 north=textureLod(colortex6,uv+vec2(0.,p.y),0.).rgb;
 vec3 south=textureLod(colortex6,uv-vec2(0.,p.y),0.).rgb;
 vec3 east=textureLod(colortex6,uv+vec2(p.x,0.),0.).rgb;
 vec3 west=textureLod(colortex6,uv-vec2(p.x,0.),0.).rgb;
 vec3 avg=(north+south+east+west)*.25;
 vec2 g=abs(vec2(luma(east-west),luma(north-south)));
 float edge=max(g.x,g.y),crossing=min(g.x,g.y);
 float coherence=1.-smoothstep(.18,.58,crossing/max(edge,.001));
 float amount=coherence*smoothstep(.068,.18,edge/(.34+luma(c)));
 if(amount>.005){
  // Resolve coverage along a coherent edge, never across its normal.
  // Preserve corners and isolated single-pixel lines.
  vec2 along=g.y>g.x?vec2(p.x,0.):vec2(0.,p.y);
  vec3 pair=g.y>g.x?east+west:north+south;
  vec3 span=textureLod(colortex6,uv+along*2.,0.).rgb+textureLod(colortex6,uv-along*2.,0.).rgb;
  vec3 change=.244*(pair-2.*c)+.105*(span-2.*c);
  c+=amount*clamp(change,vec3(-edge*.23),vec3(edge*.23));
 }
 float strength=.11*(1.-smoothstep(.021,.12,edge+abs(luma(c-avg))));
 c+=clamp(strength*(c-avg),-.07*c,.07*c);
#endif
 if(BLOOM_GAIN>0.)c+=(halo(2.)*.61+halo(4.)*.81+halo(6.)*.88)*BLOOM_GAIN;
 float ev=EXPOSURE;
#ifdef ADAPT_EYE
 ev*=texelFetch(colortex7,ivec2(0),0).r;
#endif
 c=max(vec3(0.),c*ev);
 // Apply the game's status uniforms after metering. Auto exposure must
 // neither erase a darkness penalty nor cancel night vision.
 if(nightVision>.0){
  float amount=sat(nightVision)*(.85-.72*smoothstep(.02,.62,luma(c)));
  vec3 bright=c/max(.028,max(c.r,max(c.g,c.b)));
  c=mix(c,max(c,bright*.76),amount);
 }
 if(blindness>.0||darknessFactor>.0||isEyeInWater==3){
  float dist=length(viewAt(uv,textureLod(depthtex0,uv,0.).r));
  float limit=sat(blindness)*smoothstep(1.35,5.33,dist);
  float darkness=sat(darknessFactor)*smoothstep(2.,14.,dist);
  c*=1.-.87*sat(darknessLightFactor);
  c=mix(c,vec3(.0001),max(limit,darkness));
  if(isEyeInWater==3)c=mix(c,vec3(.585,.724,.917)*(.14+.86*day()),1.-exp(-2.5*dist));
 }
 // Luminance shoulder with partial channel compression to keep coloured lights bright.
 vec3 mapped=c*(1.66*c+.19)/(c*(1.61*c+.74)+.168);
 mapped=mix(mapped,c/(c+vec3(.71)),.24);
 mapped=mix(vec3(luma(mapped)),mapped,1.018);
 displayColor=vec4(pow(clamp(mapped,0.,1.),vec3(.48)),1.);
}
