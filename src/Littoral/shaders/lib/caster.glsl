#include "/lib/math.glsl"
#include "/lib/glazing.glsl"
uniform sampler2D gtexture;
flat in int glassKind;
flat in vec2 centreUV;
in vec3 normalW,rel;
in vec2 tex;
flat in int mid;
/* RENDERTARGETS: 0 */
layout(location=0) out vec4 outShadow;
void main(){
 vec4 texel=texture(gtexture,tex);
 if(mid==1){
  // Blue transmission, alpha class reserved for a moving interface.
  outShadow=vec4(.88,.961,.993,.48);
 }else if(mid==2||mid==3){
#ifdef SURFACE
  // Do not write glass depth: farther transparent interfaces must reach
  // the list. Opaque occluders retain their normal depth test.
  float cosine=dot(normalize(normalW),keyDir());
  if(cosine>.002){
   vec3 colour=textureLod(gtexture,centreUV,0.).rgb;
   vec3 tr=transmission(glassKind,colour);
   if(glassKind==77)tr=vec3(.001);
   else if(mid==3)tr=mix(vec3(.044),tr*tr,.96);
   float thickness=glassKind>=80?.58:1.;
   tr=pow(tr,vec3(thickness*min(1.75,1./cosine)));
   uint node=atomicAdd(usedNodes,1u);
   if(node<3145728u){
    int pixelIndex=int(gl_FragCoord.x)+int(gl_FragCoord.y)*shadowMapResolution;
    uint prev=atomicExchange(glaze[LIGHTHEAD+pixelIndex],node+1u);
    // Store the actual geometric depth in the same coordinates as receivers.
    uint baseAddress=LISTSTART+node*3u;
    glaze[baseAddress]=prev;
    glaze[baseAddress+1u]=floatBitsToUint(gl_FragCoord.z);
    glaze[baseAddress+2u]=packUnorm4x8(vec4(tr,1.));
   }
  }
#endif
  discard;
 }else{
  if(texel.a<.15)discard;
  outShadow=vec4(1.);
 }
}
