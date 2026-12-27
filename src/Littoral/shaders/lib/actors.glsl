#include "/lib/math.glsl"
#include "/lib/mirrors.glsl"
layout(triangles) in;
layout(triangle_strip,max_vertices=15) out;
in vec2 tex[],lightmap[];
in vec3 rel[],normalW[];
in vec4 tint[];
out vec2 actorUV,actorLM;
out vec3 actorNormal,actorPos;
out vec4 actorTint;
flat out int capture;
void emitActor(int v,vec4 h,int index){
 actorUV=tex[v];actorLM=lightmap[v];actorNormal=normalW[v];
 actorPos=rel[v];actorTint=tint[v];capture=index;
 gl_Position=h;
 EmitVertex();
}
void main(){
 // The untouched primitive still casts its real shadow.
 for(int j=0;j<3;j++)emitActor(j,gl_in[j].gl_Position,-1);
 EndPrimitive();
#ifdef ENTITY_REFLECTIONS
 if(dot(rel[0],rel[0])>1600.)return;
 vec2 scale=min(vec2(captureSize),vec2(shadowMapResolution))/float(shadowMapResolution);
 for(int k=0;k<4;k++){
  int code=selected[k];if(code<0||code>=3072)continue;
  int axis=code>>10;
  float h=planeDistance(code);
  if(abs(h)<.015||abs(h)>25.)continue;
  if((h-rel[0][axis])*h<0.&&(h-rel[1][axis])*h<0.&&(h-rel[2][axis])*h<0.)continue;
  for(int j=2;j>=0;j--){
   vec3 p=rel[j];p[axis]=2.*h-p[axis];
   vec4 pos=gbufferProjection*gbufferModelView*vec4(p,1.);
   pos.xy+=jitter()*2.*pos.w;
   pos.xy=(pos.xy+pos.ww)*scale-pos.ww;
   emitActor(j,pos,k);
  }
  EndPrimitive();
 }
#endif
}
